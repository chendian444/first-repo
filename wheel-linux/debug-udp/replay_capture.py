"""Read-only UDP replay of captured ESP32 status packets (JSONL or classic PCAP)."""
import argparse,json,math,socket,time
from pathlib import Path
from cubli import read_capture

def replay(records,target,mode='time',hz=30):
    sock=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);start=time.monotonic();sent=0
    try:
        for i,(stamp,wire) in enumerate(records):
            offset=stamp-records[0][0] if mode=='time' else i/hz
            time.sleep(max(0,start+offset-time.monotonic()));sock.sendto(wire,target);sent+=1
    finally:sock.close()
    return sent

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--file',type=Path,default=Path(__file__).resolve().parent/'captures/cubli_raw_20261130_161835.jsonl')
    p.add_argument('--host',default='127.0.0.1');p.add_argument('--port',type=int,default=9010);p.add_argument('--mode',choices=['time','fixed'],default='time');p.add_argument('--hz',type=float,default=30)
    a=p.parse_args()
    if not math.isfinite(a.hz) or a.hz<=0:p.error('positive finite hz required')
    records=read_capture(a.file)
    print(f'Replaying {len(records)} captured packets, duration {records[-1][0]-records[0][0]:.3f}s, mode={a.mode}; no motor commands.',flush=True)
    print(json.dumps({'sent':replay(records,(a.host,a.port),a.mode,a.hz),'origin':'replay'}))
if __name__=='__main__':main()
