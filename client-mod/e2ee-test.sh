#!/usr/bin/env bash
# Two Minecraft clients chat and call through a recording proxy; the test then searches the recording, the server's
# database and log, and both game folders for message texts, sound and keys.
# Needs: ../backend/build/libs/craftphone-backend.jar (gradlew bootJar).
# E2EE_NETWORK=150,40,700 makes it a bad network too: delay, jitter and a stall every 8 s, in ms.
# Usage: ./e2ee-test.sh <empty work dir> [extra gradle args, for example -PskipVideo]
set -u
mkdir -p "$1"; [ -z "$(ls -A "$1")" ] || { echo "the work dir is not empty: $1"; exit 2; }
work=$(cd "$1" && pwd); shift
port=${E2EE_PORT:-18108}; inner=${E2EE_BACKEND_PORT:-18208}
for p in $port $inner; do (exec 3<>/dev/tcp/127.0.0.1/$p) 2>/dev/null && { echo "port $p is in use: set E2EE_PORT and E2EE_BACKEND_PORT"; exit 2; }; done
winpath() { cygpath -m "$1" 2>/dev/null || echo "$1"; }
backend_pid=; tap_pid=; watcher=
cleanup() { kill $watcher 2>/dev/null; kill -9 $backend_pid $tap_pid 2>/dev/null; }
trap cleanup EXIT
CRAFTPHONE_DB_URL="jdbc:h2:file:$(winpath "$work/db")/cp;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH" \
  java -jar ../backend/build/libs/craftphone-backend.jar --server.port=$inner --server.address=127.0.0.1 \
  "--craftphone.peers[0].name=GameTestSMP" "--craftphone.peers[0].secret=only-for-game-tests-0123456789" > "$work/backend.log" 2>&1 & backend_pid=$!
java "$(winpath "$PWD/WireTap.java")" $port $inner "$(winpath "$work/wire")" ${E2EE_NETWORK:-} > "$work/tap.log" 2>&1 & tap_pid=$!
for _ in $(seq 120); do curl -sf "http://localhost:$port/actuator/health/readiness" >/dev/null && break; sleep 0.5; done
curl -sf "http://localhost:$port/actuator/health/readiness" >/dev/null || { echo "backend did not start"; tail -n 20 "$work/backend.log"; cat "$work/tap.log"; exit 2; }
# The database file can only be read once the backend has let go of it.
( until [ -e "$work/stop-backend" ]; do sleep 0.2; done; kill $backend_pid; while kill -0 $backend_pid 2>/dev/null; do sleep 0.2; done; touch "$work/backend-stopped" ) & watcher=$!
./gradlew runClientGameTest -PtestBackend=http://localhost:$port -PcaptureDir="$(winpath "$work")" "$@" > "$work/live.log" 2>&1
code=$?
tr -d '\000\r' < "$work/live.log" > "$work/live.txt"
echo "gradle exit $code; client A PASS: $(grep -c 'GameTest\] PASS' "$work/live.txt")"
grep -E 'GameTest\] (FAIL|RESULT|BLOCKED)' "$work/live.txt" | cut -c1-300
grep -iE 'encrypt|safety|relay:|no message text|the search finds' "$work/live.txt" | grep PASS | sed 's/.*GameTest\] //' | cut -c1-260
exit $code
