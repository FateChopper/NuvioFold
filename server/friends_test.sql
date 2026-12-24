-- SPDX-License-Identifier: GPL-3.0-only
-- Checks friends.sql as the API's own role. Run by check.sh on a throwaway database.
\set ON_ERROR_STOP on
create temp table started ();
create function pg_temp.token(n text) returns text language sql as $$ select encode(sha256(convert_to(n, 'UTF8')), 'hex') $$;
create function pg_temp.want(ok boolean, what text) returns void language plpgsql as $$
begin if ok is not true then raise exception 'FAILED: %', what; end if; raise notice 'ok: %', what; end $$;
do $$ begin execute format('grant usage on schema %I to anon', pg_my_temp_schema()::regnamespace); end $$;
set role anon;

do $$
declare
    ana text := pg_temp.token('ana'); ben text := pg_temp.token('ben'); cat text := pg_temp.token('cat');
    film jsonb := '{"type":"movie","id":"tt0133093","title":"The Matrix","poster":"https://image.tmdb.org/t/p/w342/a.jpg"}';
    a jsonb; b jsonb; c jsonb; r jsonb; ben_id uuid; ana_id uuid; cat_id uuid; code text;
begin
    a := friends_start(ana, '  Ana  ', 'https://x.test/a.png', '#112233');
    b := friends_start(ben, 'Ben'); c := friends_start(cat, 'Cat');
    ana_id := a #>> '{me,id}'; ben_id := b #>> '{me,id}'; cat_id := c #>> '{me,id}';
    perform pg_temp.want(a #>> '{me,name}' = 'Ana' and a #>> '{me,code}' ~ '^[A-HJ-NP-Z2-9]{8}$', 'profile with a code');
    perform pg_temp.want((a #>> '{me,sharing}') = 'false', 'sharing starts off');
    perform pg_temp.want(friends_start('short', 'X') ->> 'error' = 'invalid', 'weak token refused');
    perform pg_temp.want(friends_sync(pg_temp.token('nobody')) ->> 'error' = 'unknown', 'unknown token refused');
    perform pg_temp.want(friends_sync(null) ->> 'error' = 'unknown', 'missing token refused');

    -- Requests
    perform pg_temp.want(friends_request(ana, 'ZZZZZZZZ') ->> 'error' = 'not_found', 'unknown code');
    perform pg_temp.want(friends_request(ana, a #>> '{me,code}') ->> 'error' = 'own_code', 'own code');
    r := friends_request(ana, lower(b #>> '{me,code}'));
    perform pg_temp.want(jsonb_array_length(r -> 'sent') = 1 and jsonb_array_length(r -> 'friends') = 0, 'request waits for an answer');
    perform pg_temp.want(friends_sync(ben) #>> '{received,0,name}' = 'Ana', 'request arrives');
    perform pg_temp.want(jsonb_array_length(friends_answer(ana, ben_id, true) -> 'friends') = 0, 'sender cannot accept own request');
    perform pg_temp.want(jsonb_array_length(friends_answer(cat, ana_id, true) -> 'friends') = 0, 'nobody accepts without a request');
    perform pg_temp.want(friends_answer(ben, ana_id, true) #>> '{friends,0,name}' = 'Ana', 'accepted');
    perform pg_temp.want(friends_sync(ana) #>> '{friends,0,name}' = 'Ben', 'friends on both sides');
    perform pg_temp.want(friends_request(ana, b #>> '{me,code}') ->> 'error' = 'already_friends', 'already friends');

    -- Sharing
    perform pg_temp.want((friends_watching(ben, film, false) ->> 'ok') = 'false', 'nothing stored while sharing is off');
    r := friends_sync(ana);
    perform pg_temp.want(r #> '{friends,0,activity}' = '[]' and r #>> '{friends,0,seen_ago}' is null, 'no activity or last seen while off');
    perform friends_set_sharing(ben, true);
    perform pg_temp.want((friends_watching(ben, film, false) ->> 'ok') = 'true', 'stored once on');
    perform pg_temp.want(friends_sync(ana) #>> '{friends,0,activity,0,title}' = 'The Matrix', 'friend sees it');
    perform pg_temp.want(friends_sync(cat)::text not like '%Matrix%', 'a stranger does not');
    perform pg_temp.want(friends_watching(ben, '{"type":"movie","id":"file:///x","title":"Home video"}', false) ->> 'error' = 'invalid', 'private ids refused');
    perform pg_temp.want(friends_watching(ben, '{"type":"movie","title":"x"}', false) ->> 'error' = 'invalid', 'missing id refused');
    perform pg_temp.want(friends_watching(ben, null, false) ->> 'error' = 'invalid', 'missing media refused');
    perform friends_watching(ben, film || '{"poster":"https://x.test/p.jpg?key=secret"}', true);
    r := friends_sync(ana) #> '{friends,0,activity,0}';
    perform pg_temp.want(r ->> 'poster' is null and (r ->> 'finished') = 'true', 'a poster link with a key is dropped');
    for i in 1..25 loop
        perform friends_watching(ben, jsonb_build_object('type', 'series', 'id', 'tmdb:' || i, 'title', 'S' || i, 'season', 1, 'episode', i), false);
    end loop;
    perform pg_temp.want(jsonb_array_length(friends_shared(ben) -> 'activity') = 20, 'only the latest 20 are kept');
    r := friends_shared(ben) #> '{activity,0}';
    perform friends_unshare(ben, r ->> 'type', r ->> 'id');
    perform pg_temp.want(jsonb_array_length(friends_shared(ben) -> 'activity') = 19, 'one title taken back');
    perform friends_set_sharing(ben, false);
    perform friends_set_sharing(ben, true);
    perform pg_temp.want(friends_sync(ana) #> '{friends,0,activity}' = '[]', 'turning sharing off deletes the history');

    -- Invites
    r := friends_invite(ana, array[ben_id, cat_id], 'ABC234', film);
    perform pg_temp.want(r -> 'invited' = jsonb_build_array(ben_id), 'only friends are invited');
    perform pg_temp.want(friends_invite(ana, array[ben_id], 'bad', film) ->> 'error' = 'invalid', 'bad party code refused');
    perform pg_temp.want(friends_invite(ana, '{}', 'ABC234', film) ->> 'error' = 'invalid', 'empty invite refused');
    r := friends_sync(ben) -> 'invites';
    perform pg_temp.want(jsonb_array_length(r) = 1 and r #>> '{0,party_code}' = 'ABC234' and r #>> '{0,from,name}' = 'Ana', 'invite arrives');
    perform friends_invite_answer(cat, (r #>> '{0,id}')::uuid, true);
    perform pg_temp.want(jsonb_array_length(friends_sync(ben) -> 'invites') = 1, 'a stranger cannot use the invite');
    r := friends_invite_answer(ben, (r #>> '{0,id}')::uuid, true);
    perform pg_temp.want(r -> 'invites' = '[]' and (r #>> '{friends,0,parties}') = '1', 'accepting uses it up and counts');

    -- Codes
    code := a #>> '{me,code}';
    perform friends_new_code(ana);
    perform pg_temp.want(friends_request(cat, code) ->> 'error' = 'not_found', 'the old code stops working');

    -- Two people asking each other
    perform friends_request(cat, b #>> '{me,code}');
    perform pg_temp.want(jsonb_array_length(friends_request(ben, c #>> '{me,code}') -> 'friends') = 2, 'crossed requests become a friendship');

    -- Blocking
    perform friends_invite(ana, array[ben_id], 'ABC235', film);
    r := friends_block(ben, ana_id, true);
    perform pg_temp.want(r #>> '{blocked,0,name}' = 'Ana' and jsonb_array_length(r -> 'friends') = 1 and r -> 'invites' = '[]', 'blocking ends it');
    perform pg_temp.want(friends_sync(ana) -> 'friends' = '[]', 'on both sides');
    perform pg_temp.want(friends_request(ana, b #>> '{me,code}') ->> 'error' = 'not_found', 'a blocked person is not told');
    perform friends_block(cat, ana_id, true);
    perform pg_temp.want(friends_sync(cat) -> 'blocked' = '[]', 'cannot block someone never met');
    perform friends_block(ben, ana_id, false);
    perform pg_temp.want(jsonb_array_length(friends_request(ana, b #>> '{me,code}') -> 'sent') = 1, 'unblocked');
    perform pg_temp.want(friends_remove(ana, ben_id) -> 'sent' = '[]' and friends_sync(ben) -> 'received' = '[]', 'request taken back');

    -- Leaving
    perform friends_delete(cat);
    perform pg_temp.want(friends_sync(cat) ->> 'error' = 'unknown' and friends_sync(ben) -> 'friends' = '[]', 'deleting removes everything');

    -- Limits
    for i in 1..40 loop r := friends_request(ana, 'ZZZZZZZZ'); end loop;
    perform pg_temp.want(r ->> 'error' = 'rate_limited', 'guessing codes is limited');
    for i in 1..25 loop r := friends_start(pg_temp.token('bulk' || i), 'Bulk'); end loop;
    perform pg_temp.want(r ->> 'error' = 'rate_limited', 'making profiles is limited');
end $$;

-- The API role reaches nothing but the calls.
do $$ begin perform * from friends.people; raise exception 'FAILED: tables are readable'; exception when insufficient_privilege then raise notice 'ok: tables are closed'; end $$;
do $$ begin perform friends.snapshot(gen_random_uuid()); raise exception 'FAILED: helpers are callable'; exception when insufficient_privilege then raise notice 'ok: helpers are closed'; end $$;
