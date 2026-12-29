#!/usr/bin/env bash
# The packaged server plugin on a real Paper server, with the real relay and a real Minecraft client.
# Needs: ../backend/build/libs/craftphone-backend.jar (gradlew bootJar), ../server-plugin/build/libs/PhoneOSServer-*.jar
# (gradlew jar) and a Paper jar from papermc.io. Paper downloads Minecraft's server on its first start. By running this
# you accept the Minecraft EULA (https://aka.ms/MinecraftEULA) for the test server.
# Usage: ./paper-test.sh <paper.jar> <empty work dir>
set -u
paper=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
mkdir -p "$2"; [ -z "$(ls -A "$2")" ] || { echo "the work dir is not empty: $2"; exit 2; }
work=$(cd "$2" && pwd); here=$PWD
relay_port=18151; paper_port=18565 # PaperCheck knows the second one
for p in $relay_port $paper_port; do (exec 3<>/dev/tcp/127.0.0.1/$p) 2>/dev/null && { echo "port $p is in use"; exit 2; }; done
winpath() { cygpath -m "$1" 2>/dev/null || echo "$1"; }
secret=paper-test-only-0123456789abcdef
relay_pid=; paper_pid=
cleanup() { kill -9 $paper_pid $relay_pid 2>/dev/null; }
trap cleanup EXIT
mkdir -p "$work/relay" "$work/paper/plugins/bStats"

( cd "$work/relay" && exec java -jar "$(winpath "$here/../backend/build/libs/craftphone-backend.jar")" --server.port=$relay_port --server.address=127.0.0.1 --craftphone.invite-code=paper-test-invite \
  "--craftphone.peers[0].name=PaperTestSMP" "--craftphone.peers[0].secret=$secret" ) > "$work/relay.log" 2>&1 & relay_pid=$!

cd "$work/paper"
cp "$here"/../server-plugin/build/libs/PhoneOSServer-*.jar plugins/
echo "eula=true" > eula.txt
echo "enabled: false" > plugins/bStats/config.yml # a test server reports no statistics
printf '%s\n' server-ip=127.0.0.1 server-port=$paper_port online-mode=false enforce-secure-profile=false level-type=minecraft\\:flat view-distance=4 simulation-distance=4 spawn-protection=0 max-players=4 > server.properties
python -c "
import hashlib, uuid, json
h = bytearray(hashlib.md5(b'OfflinePlayer:Player0').digest()); h[6] = h[6] & 0x0f | 0x30; h[8] = h[8] & 0x3f | 0x80
json.dump([{'uuid': str(uuid.UUID(bytes=bytes(h))), 'name': 'Player0', 'level': 4, 'bypassesPlayerLimit': False}], open('ops.json', 'w'))"
start_paper() { # <log>
  : > "$work/console"
  tail -f "$work/console" 2>/dev/null | java -Xmx2G -jar "$(winpath "$paper")" --nogui > "$1" 2>&1 & paper_pid=$!
  for _ in $(seq 360); do grep -q 'Done (' "$1" && return; kill -0 $paper_pid 2>/dev/null || break; sleep 0.5; done
  echo "Paper did not start"; tail -n 30 "$1"; exit 1
}
stop_paper() { echo stop >> "$work/console"; for _ in $(seq 60); do kill -0 $paper_pid 2>/dev/null || return 0; sleep 0.5; done; echo "FAIL: Paper did not stop"; failed=1; }
failed=0
expect() { if grep -q "$2" "$1"; then echo "PASS $3"; else echo "FAIL $3"; failed=1; fi; }

start_paper "$work/paper-first.log"; stop_paper
expect "$work/paper-first.log" "Not started: relay.url is not set yet" "a fresh install says what to fill in"
expect plugins/PhoneOS/config.yml "relay.example.com" "a fresh install writes config.yml"
sed -i "s#https://relay.example.com#http://localhost:$relay_port#; s/YourServerName/PaperTestSMP/; s/CHANGE_ME/$secret/" plugins/PhoneOS/config.yml
mv plugins/PhoneOS plugins/CraftPhone # as a server has it that used the plugin before 1.0
start_paper "$work/paper.log"
expect "$work/paper.log" "Took over the settings and messages of the CraftPhone plugin" "the folder from before the new name is taken over"
for _ in $(seq 40); do grep -q "Connected to the relay" "$work/paper.log" && break; sleep 0.5; done
expect "$work/paper.log" "Connected to the relay as PaperTestSMP" "the plugin connects after filling in config.yml"

cd "$here"
./gradlew runClientGameTest -PtestBackend=http://localhost:$relay_port -PgametestOnly=paper > "$work/live.log" 2>&1 || failed=1
cd "$work/paper"; stop_paper
tr -d '\000\r' < "$work/live.log" | grep -E 'GameTest\] (PASS|FAIL|RESULT)' | sed 's/.*GameTest\] //' | cut -c1-400
problems=$(grep -E "Exception|ERROR|PhoneOS.*WARN|WARN.*PhoneOS" "$work/paper.log"); [ -z "$problems" ] && echo "PASS no errors in Paper's log" || { echo "FAIL Paper's log has:"; echo "$problems" | head -20; failed=1; }
grep -q "$secret" "$work/paper.log" "$work/relay.log" && { echo "FAIL the secret is in a log"; failed=1; } || echo "PASS the secret is in no log"
grep -q "Hi back from the phone" "$work/relay.log" && { echo "FAIL text in the relay's log"; failed=1; } || echo "PASS no message text in the relay's log"
exit $failed
