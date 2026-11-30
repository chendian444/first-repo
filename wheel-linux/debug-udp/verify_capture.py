"""Full paced UDP mirror -> compression -> reception verification on supplied capture."""
import argparse,json,os,sys,threading,time,shutil
from pathlib import Path
from cubli import read_capture,capture_summary
from service import State,Relay,Receiver,ThreadingHTTPServer,WebHandler
from protocol import canonical,decode_window,CUBLI_SCHEMA
ROOT=Path(__file__).resolve().parent
sys.path.insert(0,str(ROOT/'console'))
from telemetry_forward import StatusForwarder

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--file',type=Path,default=ROOT/'captures/cubli_raw_20261130_161835.jsonl');p.add_argument('--runtime',type=Path,default=ROOT/'runtime/capture-validation');p.add_argument('--web',action='store_true');a=p.parse_args()
    records=read_capture(a.file);state_r=State('receive',CUBLI_SCHEMA);state_s=State('relay',CUBLI_SCHEMA)
    receiver=Receiver('127.0.0.1',0,state_r,a.runtime/'receive');relay=Relay('127.0.0.1',0,('127.0.0.1',receiver.port),state_s,a.runtime/'relay',input_format='cubli',origin='replay')
    mirror=StatusForwarder();mirror.target=('127.0.0.1',relay.port);mirror.enabled=True
    threads=[threading.Thread(target=x,daemon=True) for x in (receiver.run,relay.run)];webs=[]
    if a.web:
        for state,port in [(state_r,9030),(state_s,9031)]:
            web=ThreadingHTTPServer(('127.0.0.1',port),WebHandler);web.state=state;webs.append(web);threads.append(threading.Thread(target=web.serve_forever,daemon=True))
    for t in threads:t.start()
    start=time.monotonic()
    try:
        for i,(stamp,wire) in enumerate(records):
            time.sleep(max(0,start+stamp-records[0][0]-time.monotonic()));mirror.forward(wire)
            if i%900==0:print(f'{i}/{len(records)} input, {state_r.counts["accepted"]} decoded, {time.monotonic()-start:.1f}s',flush=True)
        deadline=time.monotonic()+3
        while state_r.counts['accepted']<len(records) and time.monotonic()<deadline:time.sleep(.05)
    finally:
        state_s.stopped.set();state_r.stopped.set()
        for t in threads[:2]:t.join(timeout=3)
        for web in webs:web.shutdown();web.server_close()
        for t in threads[2:]:t.join(timeout=3)
        mirror.sock.close()
    wires=[line.encode() for line in Path(receiver.log.name).read_text().splitlines()];frames=[];packets=[]
    for wire in wires:
        packet,window=decode_window(wire);packets.append(packet);frames.extend(window)
    source={json.loads(w)['seq']:json.loads(w) for _,w in records};actual={f['seq']:f['source_status'] for f in frames}
    assert len(frames)==len(source)==len(records),(len(frames),len(source),len(records))
    assert canonical(source)==canonical(actual),'source field mismatch'
    assert mirror.errors==0 and state_s.counts['invalid']==state_r.counts['invalid']==0
    intervals=[(b-a)*1000 for a,b in zip(state_r.packet_times,list(state_r.packet_times)[1:])]
    assert intervals and all(700<d<1300 for d in intervals),intervals
    expected=max(source);assert state_r.latest['seq']==expected
    report={'capture':capture_summary(a.file),'elapsedSeconds':time.monotonic()-start,'inputFrames':len(records),'decodedFrames':len(frames),'allSourceJSONFieldsExact':True,'origin':'replay','liveHardwareTested':False,'udpPackets':len(wires),'countsPerWindow':[p['sample_count'] for p in packets],
        'totalRawCanonicalBytes':sum(p['raw_bytes'] for p in packets),'totalZlibBytes':sum(p['compressed_bytes'] for p in packets),'totalUDPBytes':sum(len(w) for w in wires),'udpByteRange':[min(map(len,wires)),max(map(len,wires))],'lastReceiveIntervalsMs':intervals,'relay':state_s.counts,'receiver':state_r.counts}
    (ROOT/'evidence/capture-150s-result.json').write_text(json.dumps(report,ensure_ascii=False,indent=2))
    shutil.copyfile(receiver.log.name,ROOT/'evidence/capture-udp-1hz.jsonl')
    (ROOT/'examples/cubli-input.json').write_text(json.dumps(json.loads(records[0][1]),indent=2))
    (ROOT/'examples/cubli-output-packet.json').write_text(json.dumps(json.loads(wires[0]),indent=2))
    print('PASS: '+json.dumps({k:report[k] for k in ('inputFrames','decodedFrames','allSourceJSONFieldsExact','udpPackets','udpByteRange')}),flush=True)
if __name__=='__main__':main()
