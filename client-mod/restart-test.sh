#!/usr/bin/env bash
# Two Minecraft clients in a call while the backend process is killed (kill -9) and restarted.
# Needs: ../backend/build/libs/craftphone-backend.jar (gradlew bootJar) and the backend's test dependencies in the Gradle cache.
# Redis is jedis-mock (in memory, own process, so it survives the backend); this does not test a real Redis server.
# Usage: ./restart-test.sh <work dir> [extra gradle args]
set -u
work=$(mkdir -p "$1" && cd "$1" && pwd); shift
port=${RESTART_PORT:-18101}; redis=${RESTART_REDIS_PORT:-16399}
for p in $port $redis; do (exec 3<>/dev/tcp/127.0.0.1/$p) 2>/dev/null && { echo "port $p is in use: set RESTART_PORT and RESTART_REDIS_PORT"; exit 2; }; done
winpath() { cygpath -m "$1" 2>/dev/null || echo "$1"; }
cache="$HOME/.gradle/caches/modules-2/files-2.1"
sep=:; [ -n "${WINDIR:-}" ] && sep=';'
cp=.
for d in com.github.fppt/jedis-mock redis.clients/jedis org.luaj/luaj-jse com.google.code.gson/gson org.slf4j/slf4j-api; do
  jar=$(find "$cache/$d" -name '*.jar' ! -name '*sources*' | sort | tail -1)
  [ -n "$jar" ] || { echo "missing in the Gradle cache: $d"; exit 2; }
  cp="$cp$sep$(winpath "$jar")"
done
cat > "$work/MockRedis.java" <<'J'
public class MockRedis {
    public static void main(String[] a) throws Exception {
        int port = Integer.parseInt(a[0]);
        com.github.fppt.jedismock.RedisServer.newRedisServer(port, java.net.InetAddress.getLoopbackAddress()).start();
        // Lua needs more of the class path than the rest; without it the server silently stops answering.
        try (var j = new redis.clients.jedis.Jedis("127.0.0.1", port, 5000)) {
            if (!Long.valueOf(1).equals(j.eval("return redis.call('INCR', KEYS[1])", 1, "selftest"))) throw new IllegalStateException("Lua self-test failed");
        }
        System.out.println("ready");
        Thread.currentThread().join();
    }
}
J
rm -rf "$work/signals" "$work/db"; mkdir -p "$work/signals"
redis_pid=; backend_pid=; watcher=
cleanup() { kill $watcher 2>/dev/null; kill -9 $(cat "$work/backend.pid" 2>/dev/null) $redis_pid 2>/dev/null; }
trap cleanup EXIT
start_backend() {
  CRAFTPHONE_REDIS_URL="redis://127.0.0.1:$redis" CRAFTPHONE_DB_URL="jdbc:h2:file:$(winpath "$work/db")/cp;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH" \
    java -jar ../backend/build/libs/craftphone-backend.jar --server.port=$port --server.address=127.0.0.1 >> "$work/backend.log" 2>&1 &
  echo $! > "$work/backend.pid"
}
ready() { for _ in $(seq 120); do curl -sf "http://localhost:$port/actuator/health/readiness" >/dev/null && return 0; sleep 0.5; done; return 1; }
: > "$work/backend.log"
java -cp "$cp" "$(winpath "$work/MockRedis.java")" $redis > "$work/redis.log" 2>&1 & redis_pid=$!
for _ in $(seq 40); do grep -q ready "$work/redis.log" && break; sleep 0.5; done
grep -q ready "$work/redis.log" || { echo "redis stand-in did not start"; tail -5 "$work/redis.log"; exit 2; }
start_backend; ready || { echo "backend did not start"; tail -20 "$work/backend.log"; exit 2; }
echo "backend ready, pid $(cat "$work/backend.pid")"
(
  until [ -e "$work/signals/kill" ]; do sleep 0.2; done
  kill -9 "$(cat "$work/backend.pid")"; echo "$(date +%T) backend killed"
  sleep 3; start_backend
  ready && echo "$(date +%T) backend restarted, pid $(cat "$work/backend.pid")" || echo "backend did NOT come back"
) & watcher=$!
./gradlew runClientGameTest -PtestBackend=http://localhost:$port -PrestartDir="$(winpath "$work/signals")" "$@" > "$work/live.log" 2>&1
code=$?
tr -d '\000\r' < "$work/live.log" > "$work/live.txt"
echo "gradle exit $code; client A PASS: $(grep -c 'GameTest\] PASS' "$work/live.txt")"
grep -E 'GameTest\] (FAIL|RESULT|BLOCKED)' "$work/live.txt" | cut -c1-300
grep -E 'restart|same call|no duplicates|hears|got back' "$work/live.txt" | grep PASS | sed 's/.*GameTest\] //'
exit $code
