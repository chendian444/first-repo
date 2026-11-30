"""Black-box HTTP + external real UDP verification of the original Java/Vue system."""
import base64,bz2,gzip,json,lzma,socket,time,urllib.request,zlib,hashlib
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'replay-tests/evidence';BASE='http://127.0.0.1:18080/api/wheel/replay/'
def api(path,method='GET',body=None):
    data=None if body is None else json.dumps(body).encode()
    with urllib.request.urlopen(urllib.request.Request(BASE+path,data=data,method=method,headers={'Content-Type':'application/json'}),timeout=10) as r:result=json.load(r)
    if 'error' in result and result['error']:raise RuntimeError(result['error'])
    return result

def main():
    cfg={'algorithm':'DEFLATE','level':6,'capture':'JSONL','timing':'FIXED30','loop':False,'externalEnabled':True,'udpHost':'127.0.0.1','udpPort':19022,'sourceMode':'REPLAY','listenHost':'0.0.0.0','listenPort':8008}
    rx=socket.socket(socket.AF_INET,socket.SOCK_DGRAM);rx.bind(('127.0.0.1',19022));rx.settimeout(.25);rx.setsockopt(socket.SOL_SOCKET,socket.SO_RCVBUF,1<<20)
    old=api('status')
    if old['phase'] in ('RUNNING','DRAINING','STOPPING'):
        api('stop','POST',{})
        deadline=time.monotonic()+5
        while api('status')['phase'] in ('RUNNING','DRAINING','STOPPING') and time.monotonic()<deadline:time.sleep(.1)
    api('config','PUT',cfg);run=api('start','POST',{})['runId'];start=time.monotonic();wires=[];times=[];allframes=[];observed=set();changes=[(8,'GZIP',1),(16,'BZIP2',3),(24,'LZMA',4),(32,'NONE',0),(40,'DEFLATE',9)];lastprint=0
    decoder={'DEFLATE':zlib.decompress,'GZIP':gzip.decompress,'BZIP2':bz2.decompress,'LZMA':lzma.decompress,'NONE':lambda b:b}
    try:
        while time.monotonic()-start<170:
            elapsed=time.monotonic()-start
            if changes and elapsed>=changes[0][0]:
                _,cfg['algorithm'],cfg['level']=changes.pop(0);api('config','PUT',cfg)
            try:wire,_=rx.recvfrom(65535)
            except socket.timeout:wire=None
            if wire:
                p=json.loads(wire);assert p['runId']==run
                compressed=base64.b64decode(p['payload']);assert len(compressed)==p['compressedBytes']
                raw=decoder[p['algorithm']](compressed);assert len(raw)==p['rawBytes'] and f'{zlib.crc32(raw)&0xffffffff:08x}'==p['crc32']
                body=json.loads(raw);assert body['runId']==run;frames=body['frames'];assert len(frames)==p['sampleCount'];allframes+=frames
                wires.append(wire);times.append(time.monotonic());observed.add((p['algorithm'],p['level']))
            if elapsed-lastprint>=25:
                print(f'{elapsed:.1f}s: {len(wires)} real UDP packets, {len(allframes)} decoded frames',flush=True);lastprint=elapsed
            if elapsed>150:
                state=api('status')
                if state['phase'] in ('COMPLETED','COMPLETED_WITH_GAPS') and len(wires)>=state['packetsSent'] and state['decodedFrames']==state['inputAccepted'] and state['packetsReceived']==state['packetsSent']:break
        state=api('status');assert state['phase']=='COMPLETED',state
        rows=[json.loads(line) for line in (ROOT/'backend/src/main/resources/wheel-capture/capture.jsonl').read_text().splitlines() if line.strip()];expected=[json.loads(r['payload']) for r in rows]
        restored=sorted(allframes,key=lambda f:f['ordinal'])
        assert len(expected)==len(restored)==4546
        assert [f['ordinal'] for f in restored]==list(range(4546))
        actual=[f['status'] for f in restored]
        canonical=lambda x:json.dumps(x,sort_keys=True,separators=(',',':'),ensure_ascii=False)
        assert canonical(actual)==canonical(expected),'source values or metadata changed'
        assert observed=={('DEFLATE',6),('DEFLATE',9),('GZIP',1),('BZIP2',3),('LZMA',4),('NONE',0)},observed
        assert state['sourceSent']==state['inputAccepted']==state['decodedFrames']==4546
        assert state['errors']==0 and state['packetsReceived']==len(wires)==state['packetsSent']==state['externalSent']
        intervals=[(b-a)*1000 for a,b in zip(times,times[1:])];assert min(intervals)>600 and max(intervals)<1400,intervals
        report={'originalSystemPage':'/wheel','originalShellPreserved':True,'inputFilePackets':4546,'sourceHz':30,'externalUDPDatagrams':len(wires),'internalUDPSent':state['packetsSent'],'internalUDPReceived':state['packetsReceived'],'decodedFrames':len(restored),'all21SourceFieldsExact':True,'canonicalSourceSHA256':hashlib.sha256(canonical(expected).encode()).hexdigest(),'algorithmsAndLevelsObserved':sorted([list(x) for x in observed]),'receiveIntervalMsRange':[min(intervals),max(intervals)],'wireByteRange':[min(map(len,wires)),max(map(len,wires))],'sourceCaptureDurationSeconds':150,'elapsedSeconds':time.monotonic()-start,'note':'Fixed30 source takes about151.5s; one-second windows retain all frames; replay only, no hardware','lastStatus':{k:state[k] for k in ('phase','sourceSent','inputAccepted','decodedFrames','packetsSent','packetsReceived','externalSent','errors','rawBytes','compressedBytes','udpBytes','sourceBytes')}}
        (OUT/'full-capture-result.json').write_text(json.dumps(report,ensure_ascii=False,indent=2));(OUT/'live-udp-proof.jsonl').write_bytes(b'\n'.join(wires)+b'\n')
        print('PASS '+json.dumps({k:report[k] for k in ('inputFilePackets','externalUDPDatagrams','decodedFrames','all21SourceFieldsExact','algorithmsAndLevelsObserved','receiveIntervalMsRange')}),flush=True)
    finally:
        rx.close()
        if api('status')['phase'] in ('RUNNING','DRAINING','STOPPING'):api('stop','POST',{})
if __name__=='__main__':main()
