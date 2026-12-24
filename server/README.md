# Friends server

`friends.sql` is the whole service behind the app's Friends page: tables that nobody can reach and 14 functions that the app calls. It runs on any Supabase project, and running it again updates it.

**Set up your own:** make a Supabase project, run `friends.sql` in its SQL editor, then set `NUVIO_FRIENDS_URL` and `NUVIO_FRIENDS_KEY` (the publishable key, never the secret one) when you build. If `NUVIO_FRIENDS_URL` and its default are empty, the app hides the Friends page.

**Test it:** `./check.sh` runs `friends_test.sql` on a throwaway local Postgres. Run it as a user other than root.

## What is stored, and how it goes away

| What | Where | Until |
| --- | --- | --- |
| Profile name, picture link, colour, friend code, last time seen | Server | The person deletes their friends profile, or deletes the app profile |
| Titles watched (public catalogue id, title, poster, episode) | Server, only while the person shares, which is off until they turn it on | Sharing is turned off, the title is removed under "What friends see", or 20 newer titles replace it. Friends see 30 days |
| Friends, requests, blocks | Server | Either side removes them; removing and blocking work at once |
| Party invites | Server | Answered, or 3 hours |
| Hashed network address or person id, for rate limits | Server | Removed by the next limited call after a day |
| The friends key that proves who someone is | Device; the server keeps only its SHA-256 | Sign-out |
| Discord webhook link | Device only | Disconnected, or sign-out |

Signing out removes the key from the device but leaves the profile on the server, so a person who wants to keep their friends should copy the friends key first, and one who wants everything gone should delete the friends profile first.

Provider tokens, playlist links, stream links, files and home server items are never sent. Titles someone hid and streams from an add-on marked adult aren't either. An adult title that plays from an ordinary add-on can't be recognised.
