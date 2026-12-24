-- SPDX-License-Identifier: GPL-3.0-only
-- The friends service: profiles, friend requests, shared activity and watch party invites.
--
-- The app only ever holds the project's publishable key. Tables live in a schema the API does not serve and nobody is
-- granted, so the friends_* functions below are the whole surface. Each caller proves who they are with a random
-- 256-bit token made on their device, and only its hash is stored.
-- Running this file again is safe: it keeps the data and replaces the functions.

begin;

create schema if not exists friends;
revoke all on schema friends from public;

create table if not exists friends.people (
    id uuid primary key default gen_random_uuid(),
    token_hash bytea not null unique,
    code text not null unique,
    name text not null,
    avatar_url text,
    avatar_color text,
    -- Off until the person turns it on. While off, friends see neither activity nor when this person was last here.
    sharing boolean not null default false,
    seen_at timestamptz not null default now(),
    created_at timestamptz not null default now()
);

-- One row for each direction, so every lookup starts from the caller.
create table if not exists friends.links (
    person uuid not null references friends.people on delete cascade,
    friend uuid not null references friends.people on delete cascade,
    parties integer not null default 0,
    since timestamptz not null default now(),
    primary key (person, friend),
    check (person <> friend)
);
create index if not exists links_friend on friends.links (friend);

create table if not exists friends.requests (
    sender uuid not null references friends.people on delete cascade,
    receiver uuid not null references friends.people on delete cascade,
    sent_at timestamptz not null default now(),
    primary key (sender, receiver),
    check (sender <> receiver)
);
create index if not exists requests_receiver on friends.requests (receiver);

create table if not exists friends.blocks (
    person uuid not null references friends.people on delete cascade,
    blocked uuid not null references friends.people on delete cascade,
    primary key (person, blocked)
);
create index if not exists blocks_blocked on friends.blocks (blocked);

create table if not exists friends.activity (
    person uuid not null references friends.people on delete cascade,
    media_type text not null,
    media_id text not null,
    title text not null,
    poster text,
    season integer,
    episode integer,
    finished boolean not null default false,
    updated_at timestamptz not null default now(),
    primary key (person, media_type, media_id)
);

create table if not exists friends.invites (
    id uuid primary key default gen_random_uuid(),
    sender uuid not null references friends.people on delete cascade,
    receiver uuid not null references friends.people on delete cascade,
    party_code text not null,
    media_type text not null,
    media_id text not null,
    title text not null,
    poster text,
    season integer,
    episode integer,
    sent_at timestamptz not null default now(),
    unique (sender, receiver, party_code)
);
create index if not exists invites_receiver on friends.invites (receiver, sent_at);

-- Attempts counted for rate limits. The subject is a person id or a hashed network address, kept for a day at most.
create table if not exists friends.attempts (
    subject text not null,
    action text not null,
    at timestamptz not null default now()
);
create index if not exists attempts_lookup on friends.attempts (subject, action, at);
create index if not exists attempts_at on friends.attempts (at);

-- Row level security with no policies: a second lock if the schema is ever exposed by mistake.
alter table friends.people enable row level security;
alter table friends.links enable row level security;
alter table friends.requests enable row level security;
alter table friends.blocks enable row level security;
alter table friends.activity enable row level security;
alter table friends.invites enable row level security;
alter table friends.attempts enable row level security;

-- Helpers -------------------------------------------------------------------------------------------------------------

create or replace function friends.caller(p_token text) returns uuid
language sql stable set search_path = '' as $$
    select id from friends.people where token_hash = sha256(convert_to(p_token, 'UTF8'))
$$;

/** Counts an attempt and says whether it is still within the limit. */
create or replace function friends.allow(p_subject text, p_action text, p_limit integer, p_window interval) returns boolean
language plpgsql set search_path = '' as $$
declare
    used integer;
begin
    perform pg_advisory_xact_lock(hashtextextended(p_subject || ':' || p_action, 0));
    delete from friends.attempts where at < now() - interval '1 day';
    select count(*) into used from friends.attempts
        where subject = p_subject and action = p_action and at > now() - p_window;
    if used >= p_limit then return false; end if;
    insert into friends.attempts (subject, action) values (p_subject, p_action);
    return true;
end $$;

/** Cloudflare sets this header in front of Supabase, and a caller can't forge it there. */
create or replace function friends.network() returns text
language sql stable set search_path = '' as $$
    select encode(sha256(convert_to(coalesce(
        nullif(current_setting('request.headers', true), '')::json ->> 'cf-connecting-ip', 'unknown'), 'UTF8')), 'hex')
$$;

create or replace function friends.new_code() returns text
language plpgsql set search_path = '' as $$
declare
    alphabet constant text := 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
    bytes bytea;
    result text;
begin
    loop
        -- The first 8 bytes of a v4 UUID hold two fixed groups of bits, so the code is read from a hash of it.
        bytes := sha256(uuid_send(gen_random_uuid()));
        select string_agg(substr(alphabet, 1 + get_byte(bytes, i) % 32, 1), '' order by i) into result
            from generate_series(0, 7) as i;
        exit when not exists (select 1 from friends.people where code = result);
    end loop;
    return result;
end $$;

create or replace function friends.clean(p_text text, p_max integer) returns text
language sql immutable set search_path = '' as $$
    select nullif(left(btrim(regexp_replace(coalesce(p_text, ''), '[[:cntrl:]]', '', 'g')), p_max), '')
$$;

/** Only public catalogue ids. Playlist entries, home server items and files have ids of their own and stay private. */
create or replace function friends.valid_media(p_media jsonb) returns boolean
language sql immutable set search_path = '' as $$
    select coalesce(
        jsonb_typeof(p_media) = 'object'
        and p_media ->> 'type' in ('movie', 'series')
        and p_media ->> 'id' ~ '^(tt[0-9]{5,12}|(tmdb|tvdb|kitsu|mal|anilist):[0-9]{1,12})$'
        and friends.clean(p_media ->> 'title', 200) is not null
        and coalesce(p_media ->> 'season', '0') ~ '^[0-9]{1,5}$'
        and coalesce(p_media ->> 'episode', '0') ~ '^[0-9]{1,5}$', false)
$$;

create or replace function friends.clean_url(p_url text) returns text
language sql immutable set search_path = '' as $$
    select case when p_url ~ '^https://[^\s?#]+$' and length(p_url) <= 512 then p_url end
$$;

create or replace function friends.card(p friends.people) returns jsonb
language sql stable set search_path = '' as $$
    select jsonb_build_object('id', p.id, 'name', p.name, 'avatar_url', p.avatar_url, 'avatar_color', p.avatar_color)
$$;

create or replace function friends.befriend(p_one uuid, p_other uuid) returns void
language sql set search_path = '' as $$
    delete from friends.requests where (sender, receiver) in ((p_one, p_other), (p_other, p_one));
    insert into friends.links (person, friend) values (p_one, p_other), (p_other, p_one) on conflict do nothing;
$$;

/** Everything the friends page shows, for one person. */
create or replace function friends.snapshot(p_me uuid) returns jsonb
language sql stable set search_path = '' as $$
    select jsonb_build_object(
        'me', (select friends.card(p) || jsonb_build_object('code', p.code, 'sharing', p.sharing)
            from friends.people p where p.id = p_me),
        'friends', coalesce((select jsonb_agg(friends.card(p) || jsonb_build_object(
                'sharing', p.sharing,
                'parties', l.parties,
                'seen_ago', case when p.sharing then extract(epoch from now() - p.seen_at)::bigint end,
                'activity', case when p.sharing then coalesce((
                    select jsonb_agg(jsonb_build_object('type', a.media_type, 'id', a.media_id, 'title', a.title,
                        'poster', a.poster, 'season', a.season, 'episode', a.episode, 'finished', a.finished,
                        'ago', extract(epoch from now() - a.updated_at)::bigint) order by a.updated_at desc)
                    from friends.activity a
                    where a.person = p.id and a.updated_at > now() - interval '30 days'), '[]') else '[]' end
            ) order by lower(p.name), p.id)
            from friends.links l join friends.people p on p.id = l.friend where l.person = p_me), '[]'),
        'received', coalesce((select jsonb_agg(friends.card(p) order by r.sent_at desc)
            from friends.requests r join friends.people p on p.id = r.sender
            where r.receiver = p_me
              and not exists (select 1 from friends.blocks b where b.person = p_me and b.blocked = r.sender)), '[]'),
        -- Only codes this person already typed in lead here, so a name is no news to them.
        'sent', coalesce((select jsonb_agg(friends.card(p) order by r.sent_at desc)
            from friends.requests r join friends.people p on p.id = r.receiver where r.sender = p_me), '[]'),
        'blocked', coalesce((select jsonb_agg(friends.card(p) order by lower(p.name), p.id)
            from friends.blocks b join friends.people p on p.id = b.blocked where b.person = p_me), '[]'),
        'invites', coalesce((select jsonb_agg(jsonb_build_object('id', i.id, 'from', friends.card(p),
                'party_code', i.party_code, 'type', i.media_type, 'media_id', i.media_id, 'title', i.title,
                'poster', i.poster, 'season', i.season, 'episode', i.episode,
                'ago', extract(epoch from now() - i.sent_at)::bigint) order by i.sent_at desc)
            from friends.invites i
            join friends.people p on p.id = i.sender
            join friends.links l on l.person = p_me and l.friend = i.sender
            where i.receiver = p_me and i.sent_at > now() - interval '3 hours'), '[]'))
$$;

-- What the app can call ------------------------------------------------------------------------------------------------

/** Makes the caller's profile, or updates its name and picture. */
create or replace function public.friends_start(
    p_token text, p_name text, p_avatar_url text default null, p_avatar_color text default null
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
    new_name text := friends.clean(p_name, 40);
    new_color text := case when p_avatar_color ~ '^#[0-9A-Fa-f]{6}$' then p_avatar_color end;
begin
    if p_token is null or p_token !~ '^[0-9a-f]{64}$' or new_name is null then
        return jsonb_build_object('error', 'invalid');
    end if;
    if me is null then
        if not friends.allow(friends.network(), 'start', 20, interval '1 hour') then
            return jsonb_build_object('error', 'rate_limited');
        end if;
        insert into friends.people (token_hash, code, name, avatar_url, avatar_color)
            values (sha256(convert_to(p_token, 'UTF8')), friends.new_code(), new_name, friends.clean_url(p_avatar_url), new_color)
            on conflict (token_hash) do nothing;
        me := friends.caller(p_token);
    else
        update friends.people
            set name = new_name, avatar_url = friends.clean_url(p_avatar_url), avatar_color = new_color, seen_at = now()
            where id = me;
    end if;
    return friends.snapshot(me);
end $$;

create or replace function public.friends_sync(p_token text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    update friends.people set seen_at = now() where id = me;
    return friends.snapshot(me);
end $$;

/** Asks the owner of a friend code. If they had already asked the caller, the two become friends at once. */
create or replace function public.friends_request(p_token text, p_code text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
    other uuid;
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    if not friends.allow(me::text, 'request', 30, interval '1 hour') then
        return jsonb_build_object('error', 'rate_limited');
    end if;
    select id into other from friends.people where code = upper(p_code);
    -- A block answers like a code that doesn't exist, so nobody learns from this that they were blocked.
    if other is null or exists (select 1 from friends.blocks where person = other and blocked = me) then
        return jsonb_build_object('error', 'not_found');
    end if;
    if other = me then return jsonb_build_object('error', 'own_code'); end if;
    if exists (select 1 from friends.links where person = me and friend = other) then
        return jsonb_build_object('error', 'already_friends');
    end if;
    if (select count(*) from friends.links where person = me) >= 200
        or (select count(*) from friends.links where person = other) >= 200 then
        return jsonb_build_object('error', 'full');
    end if;
    delete from friends.blocks where person = me and blocked = other;
    if exists (select 1 from friends.requests where sender = other and receiver = me) then
        perform friends.befriend(me, other);
    else
        insert into friends.requests (sender, receiver) values (me, other) on conflict do nothing;
    end if;
    return friends.snapshot(me);
end $$;

create or replace function public.friends_answer(p_token text, p_person uuid, p_accept boolean) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    if p_accept and exists (select 1 from friends.requests where sender = p_person and receiver = me) then
        if (select count(*) from friends.links where person = me) >= 200
            or (select count(*) from friends.links where person = p_person) >= 200 then
            return jsonb_build_object('error', 'full');
        end if;
        perform friends.befriend(me, p_person);
    else
        delete from friends.requests where sender = p_person and receiver = me;
    end if;
    return friends.snapshot(me);
end $$;

/** Ends a friendship or takes back a request, for both sides, with any invites between them. */
create or replace function public.friends_remove(p_token text, p_person uuid) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    delete from friends.links where (person, friend) in ((me, p_person), (p_person, me));
    delete from friends.requests where sender = me and receiver = p_person;
    delete from friends.invites where (sender, receiver) in ((me, p_person), (p_person, me));
    return friends.snapshot(me);
end $$;

create or replace function public.friends_block(p_token text, p_person uuid, p_blocked boolean) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    if p_blocked then
        -- Only people the caller has met: the ids of anyone else are never given out, and this must not test for them.
        insert into friends.blocks (person, blocked)
            select me, p_person where exists (select 1 from friends.links where person = me and friend = p_person)
                or exists (select 1 from friends.requests where sender = p_person and receiver = me)
            on conflict do nothing;
        delete from friends.links where (person, friend) in ((me, p_person), (p_person, me));
        delete from friends.requests where (sender, receiver) in ((me, p_person), (p_person, me));
        delete from friends.invites where (sender, receiver) in ((me, p_person), (p_person, me));
    else
        delete from friends.blocks where person = me and blocked = p_person;
    end if;
    return friends.snapshot(me);
end $$;

/** Turning sharing off also deletes what was shared. */
create or replace function public.friends_set_sharing(p_token text, p_sharing boolean) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    update friends.people set sharing = coalesce(p_sharing, false) where id = me;
    if not coalesce(p_sharing, false) then delete from friends.activity where person = me; end if;
    return friends.snapshot(me);
end $$;

/** Records what the caller is watching. Does nothing while they don't share. */
create or replace function public.friends_watching(p_token text, p_media jsonb, p_finished boolean) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    if not friends.valid_media(p_media) then return jsonb_build_object('error', 'invalid'); end if;
    -- Locked, so that sharing can't be turned off between this check and the insert.
    perform 1 from friends.people where id = me and sharing for update;
    if not found then return jsonb_build_object('ok', false); end if;
    insert into friends.activity as a (person, media_type, media_id, title, poster, season, episode, finished)
        values (me, p_media ->> 'type', p_media ->> 'id', friends.clean(p_media ->> 'title', 200),
            friends.clean_url(p_media ->> 'poster'), (p_media ->> 'season')::integer, (p_media ->> 'episode')::integer,
            coalesce(p_finished, false))
        on conflict (person, media_type, media_id) do update set title = excluded.title, poster = excluded.poster,
            season = excluded.season, episode = excluded.episode, finished = excluded.finished, updated_at = now();
    delete from friends.activity a where a.person = me and (a.media_type, a.media_id) not in (
        select k.media_type, k.media_id from friends.activity k where k.person = me order by k.updated_at desc limit 20);
    return jsonb_build_object('ok', true);
end $$;

/** Takes one title back. */
create or replace function public.friends_unshare(p_token text, p_type text, p_id text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    delete from friends.activity where person = me and media_type = p_type and media_id = p_id;
    return jsonb_build_object('ok', true);
end $$;

/** What friends currently see of the caller. */
create or replace function public.friends_shared(p_token text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    return jsonb_build_object('activity', coalesce((
        select jsonb_agg(jsonb_build_object('type', a.media_type, 'id', a.media_id, 'title', a.title, 'poster', a.poster,
            'season', a.season, 'episode', a.episode, 'finished', a.finished,
            'ago', extract(epoch from now() - a.updated_at)::bigint) order by a.updated_at desc)
        from friends.activity a where a.person = me and a.updated_at > now() - interval '30 days'), '[]'));
end $$;

/** Invites friends to a watch party. Anyone in the list who isn't a friend is skipped. */
create or replace function public.friends_invite(p_token text, p_people uuid[], p_party_code text, p_media jsonb) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
    invited uuid[];
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    if p_party_code is null or p_party_code !~ '^[A-HJ-NP-Z2-9]{6}$' or not friends.valid_media(p_media)
        or coalesce(cardinality(p_people), 0) not between 1 and 20 then
        return jsonb_build_object('error', 'invalid');
    end if;
    if not friends.allow(me::text, 'invite', 40, interval '1 hour') then
        return jsonb_build_object('error', 'rate_limited');
    end if;
    delete from friends.invites where sent_at < now() - interval '3 hours';
    with sent as (
        insert into friends.invites (sender, receiver, party_code, media_type, media_id, title, poster, season, episode)
            select me, l.friend, p_party_code, p_media ->> 'type', p_media ->> 'id', friends.clean(p_media ->> 'title', 200),
                friends.clean_url(p_media ->> 'poster'), (p_media ->> 'season')::integer, (p_media ->> 'episode')::integer
            from friends.links l where l.person = me and l.friend = any (p_people)
            on conflict (sender, receiver, party_code) do update set sent_at = now()
            returning receiver
    ) select coalesce(array_agg(receiver), '{}') into invited from sent;
    return jsonb_build_object('invited', to_jsonb(invited));
end $$;

/** Uses up an invite. Accepting counts towards who is suggested for the next party, on both sides. */
create or replace function public.friends_invite_answer(p_token text, p_invite uuid, p_accept boolean) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
    host uuid;
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    delete from friends.invites where id = p_invite and receiver = me returning sender into host;
    if p_accept and host is not null then
        update friends.links set parties = parties + 1 where (person, friend) in ((me, host), (host, me));
    end if;
    return friends.snapshot(me);
end $$;

/** A new friend code. The old one stops working, and friends stay. */
create or replace function public.friends_new_code(p_token text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    if me is null then return jsonb_build_object('error', 'unknown'); end if;
    if not friends.allow(me::text, 'code', 10, interval '1 day') then
        return jsonb_build_object('error', 'rate_limited');
    end if;
    update friends.people set code = friends.new_code() where id = me;
    return friends.snapshot(me);
end $$;

/** Deletes the caller and everything about them. */
create or replace function public.friends_delete(p_token text) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
    me uuid := friends.caller(p_token);
begin
    delete from friends.attempts where subject = me::text;
    delete from friends.people where id = me;
    return jsonb_build_object('ok', true);
end $$;

-- Functions are open to everyone by default, so close the helpers and open only the calls above.
revoke all on all functions in schema friends from public;
do $$
declare
    call regprocedure;
begin
    for call in select p.oid::regprocedure from pg_proc p
        where p.pronamespace = 'public'::regnamespace and p.proname like 'friends\_%'
    loop
        execute format('revoke all on function %s from public', call);
        execute format('grant execute on function %s to anon, authenticated', call);
    end loop;
end $$;

commit;

notify pgrst, 'reload schema';
