#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-only
# Checks friends.sql on a throwaway PostgreSQL. Needs the PostgreSQL server programs, and can't run as root.
set -euo pipefail
cd "$(dirname "$0")"
bin=$(pg_config --bindir)
tmp=$(mktemp -d)
trap '"$bin/pg_ctl" -D "$tmp/data" -m immediate stop >/dev/null 2>&1 || true; rm -rf "$tmp"' EXIT
"$bin/initdb" -D "$tmp/data" -A trust >/dev/null
"$bin/pg_ctl" -D "$tmp/data" -o "-c listen_addresses='' -k $tmp" -l "$tmp/log" -w start >/dev/null
db() { psql -X -q -v ON_ERROR_STOP=1 -h "$tmp" -d postgres "$@"; }
db -c 'create role anon nologin; create role authenticated nologin; grant usage on schema public to anon, authenticated;'
db -f friends.sql
db -f friends.sql 2>/dev/null # must stay safe to run again
db -f friends_test.sql
echo 'The friends service passed.'
