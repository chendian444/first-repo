"""Software ESP32 status source for testing LIVE_UDP without hardware. Sends no commands."""
import argparse,json,socket,time
from pathlib import Path
p=argparse.ArgumentParser(description=__doc__);p.add_argument('--host',default='127.0.0.1');p.add_argument('--port',type=int,default=8008);p.add_argument('--count',type=int,default=180);a=p.parse_args()
rows=[json.loads(x)['payload'].encode() for x in (Path(__file__).resolve().parents[1]/'backend/src/main/resources/wheel-capture/capture.jsonl').read_text().splitlines() if x.strip()]
with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as tx:
 start=time.monotonic()
 for i,wire in enumerate(rows[:a.count]):
  time.sleep(max(0,start+i/30-time.monotonic()));tx.sendto(wire,(a.host,a.port))
print('Software status fixture sent; no physical device or control command involved.')
