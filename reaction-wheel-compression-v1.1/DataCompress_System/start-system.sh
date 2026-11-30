#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "${BASH_SOURCE[0]}")"
command -v java >/dev/null || { echo 'Install Java 17+.'; exit 1; }
command -v node >/dev/null || { echo 'Install Node.js 18.17+.'; exit 1; }
command -v curl >/dev/null || { echo 'Install curl for readiness checks.'; exit 1; }
ui_port=${WHEEL_UI_PORT:-18080}
api_port=${WHEEL_API_PORT:-18082}
runtime_role=${WHEEL_ROLE:-sender}
receive_port=${WHEEL_RECEIVE_PORT:-19021}
input_port=19020
if [[ "$runtime_role" == receiver ]];then input_port=0;fi
jar=runtime/wheel-replay-system.jar
[[ -f "$jar" && -f frontend/dist/index.html ]] || { echo 'Extract the COMPLETE release ZIP first (runtime JAR + frontend/dist required).'; exit 1; }
node -e 'const net=require("net");for(const p of process.argv.slice(1)){const s=net.createServer();s.on("error",e=>{console.error("Port "+p+": "+e.message);process.exitCode=1});s.listen(Number(p),"127.0.0.1",()=>s.close())}' "$ui_port" "$api_port"
logs="runtime/logs/$runtime_role"
mkdir -p "$logs"
backend_pid='';bridge_pid=''
cleanup(){
 if [[ -n "$bridge_pid" ]];then kill "$bridge_pid" 2>/dev/null || true;wait "$bridge_pid" 2>/dev/null || true;fi
 if [[ -n "$backend_pid" ]];then kill "$backend_pid" 2>/dev/null || true;wait "$backend_pid" 2>/dev/null || true;fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM
(cd backend && exec java -Xms128m -Xmx1536m -jar ../"$jar" --server.port="$api_port" --server.address=127.0.0.1 --wheel.runtime.role="$runtime_role" --wheel.replay.receive-port="$receive_port" --wheel.replay.input-port="$input_port" --wheel.recording.dir=../runtime/wheel-recordings) >"$logs/backend.log" 2>&1 &
backend_pid=$!
ready(){
 local port=$1 pid=$2
 for ((attempt=0;attempt<100;attempt++));do
  kill -0 "$pid" 2>/dev/null || { echo 'Service exited; read runtime/logs.';return 1; }
  if curl --noproxy 127.0.0.1 -fsS --max-time 1 "http://127.0.0.1:$port/api/wheel/replay/options" >/dev/null 2>&1;then return 0;fi
  sleep .3
 done
 echo 'Startup timed out; read runtime/logs.';return 1
}
ready "$api_port" "$backend_pid"
(cd bridge && exec env BRIDGE_HOST=127.0.0.1 BRIDGE_PORT="$ui_port" BACKEND_URL="http://127.0.0.1:$api_port" AUTO_START_RECEIVER=false DEFAULT_RECEIVER_PORT=18081 DEFAULT_RECEIVER_BOOTSTRAP_PORT="$ui_port" node src/server.mjs) >"$logs/bridge.log" 2>&1 &
bridge_pid=$!
ready "$ui_port" "$bridge_pid"
page=wheel
if [[ "$runtime_role" == receiver ]];then page=wheel-receiver;fi
echo "Ready: http://127.0.0.1:$ui_port/$page ; Ctrl+C stops this stack."
wait -n "$backend_pid" "$bridge_pid"
