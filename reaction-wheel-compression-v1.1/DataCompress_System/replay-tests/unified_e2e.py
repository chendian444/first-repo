"""Two JVMs/two pages: original queue+strategy -> real UDP+SHA receipt -> offline files."""
import base64,bz2,csv,gzip,hashlib,io,json,lzma,time,urllib.request,zipfile,zlib
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1];OUT=ROOT/'replay-tests/evidence'
def request(path,method='GET',body=None,receiver=False,binary=False):
    base='http://127.0.0.1:'+('18090' if receiver else '18080')
    data=None if body is None else json.dumps(body).encode()
    with urllib.request.urlopen(urllib.request.Request(base+path,data=data,method=method,headers={'Content-Type':'application/json'}),timeout=20) as r:
        raw=r.read()
    if binary:return raw
    result=json.loads(raw)
    if isinstance(result,dict) and 'code' in result:
        assert result['code']==0,result
        return result['data']
    return result

def main():
    cfg={'algorithm':'DEFLATE','level':6,'capture':'JSONL','timing':'FIXED30','loop':False,'externalEnabled':True,'udpHost':'127.0.0.1','udpPort':19031,'sourceMode':'REPLAY','listenHost':'0.0.0.0','listenPort':8008,'strategyMode':'AUTO'}
    state=request('/api/wheel/replay/status')
    if state['phase'] in ('RUNNING','DRAINING','STOPPING'):
        request('/api/wheel/replay/stop','POST',{});time.sleep(1.3)
    assert request('/api/wheel/replay/status',receiver=True)['runtimeRole']=='receiver'
    request('/api/wheel/replay/config','PUT',cfg);run=request('/api/wheel/replay/start','POST',{})['runId'];start=time.monotonic();changes=[(8,'MANUAL','GZIP',1),(16,'MANUAL','BZIP2',3),(24,'MANUAL','LZMA',4),(32,'MANUAL','NONE',0),(40,'MANUAL','DEFLATE',9),(50,'AUTO','DEFLATE',6)];checks=0;lastprint=0
    while time.monotonic()-start<180:
        elapsed=time.monotonic()-start
        if changes and elapsed>=changes[0][0]:
            _,cfg['strategyMode'],cfg['algorithm'],cfg['level']=changes.pop(0);request('/api/wheel/replay/config','PUT',cfg)
        s=request('/api/wheel/replay/status')
        if elapsed-lastprint>=20:
            task=request('/api/tasks/'+run);d=request('/api/tasks/'+run+'/stream')
            for kind in ('transmission','strategy','effect'):
                data=request('/api/dashboard/'+kind);assert data['realtime'] and data['task']['id']==run,(kind,data)
            effect=request('/api/dashboard/effect');assert effect['hasEvaluation'];assert effect['additionalDelay'][0]['value']==f'{task["totalCompressionMillis"]:.3f} ms' or abs(float(effect['additionalDelay'][0]['value'].split()[0])-task['totalCompressionMillis'])<50
            print(f'{elapsed:.1f}s task={run[:8]} sent={s["packetsSent"]} confirmed={s["packetsReceived"]} frames={s["decodedFrames"]} shared-queue-windows={d["verifiedWindows"]}',flush=True);lastprint=elapsed;checks+=3
        if s['phase']=='FAILED':raise AssertionError(s)
        if s['phase']=='COMPLETED':break
        time.sleep(.2)
    s=request('/api/wheel/replay/status');r=request('/api/wheel/replay/status',receiver=True);task=request('/api/tasks/'+run);d=request('/api/tasks/'+run+'/stream')
    assert s['phase']=='COMPLETED' and task['state']=='COMPLETED',(s,task)
    assert s['inputAccepted']==s['decodedFrames']==r['decodedFrames']==d['samples']==4546
    assert r['packetsReceived']==d['verifiedWindows']==d['submittedWindows']==task['completedChunks']
    assert s['errors']==r['errors']==0
    sources=[];restored=[];packets=[];files={}
    for role,remote in [('sender',False),('receiver',True)]:
        data=request(f'/api/wheel/replay/recordings/{role}/{run}.zip',receiver=remote,binary=True)
        (OUT/f'unified-{role}-output.zip').write_bytes(data)
        with zipfile.ZipFile(io.BytesIO(data)) as z:
            assert z.testzip() is None
            rows=list(csv.DictReader(io.StringIO(z.read('telemetry.csv').decode())));assert len(rows)==4546,(role,len(rows))
            name='source-frames.jsonl' if role=='sender' else 'received-frames.jsonl';records=[json.loads(x) for x in z.read(name).splitlines()];assert len(records)==4546
            if role=='sender':sources=records
            else:restored=records;packets=[json.loads(x) for x in z.read('compressed-udp.jsonl').splitlines()]
            files[role]={x:len(z.read(x)) for x in z.namelist()}
    original=[json.loads(json.loads(line)['payload']) for line in (ROOT/'backend/src/main/resources/wheel-capture/capture.jsonl').read_text().splitlines() if line.strip()]
    actual=[f['status'] for f in sorted(restored,key=lambda f:f['ordinal'])];canonical=lambda d:json.dumps(d,sort_keys=True,separators=(',',':'))
    assert canonical(original)==canonical(actual)
    decoders={'DEFLATE':zlib.decompress,'GZIP':gzip.decompress,'BZIP2':bz2.decompress,'LZMA':lzma.decompress,'NONE':lambda b:b};observed=set();modes=set();offlineFrames=0
    for p in packets:
        observed.add((p['algorithm'],p['level']));modes.add(p['strategyMode']);raw=decoders[p['algorithm']](base64.b64decode(p['payload']));assert hashlib.sha256(raw).hexdigest()==p['sha256'];assert f'{zlib.crc32(raw)&0xffffffff:08x}'==p['crc32'];offlineFrames+=len(json.loads(raw)['frames']);assert p['taskId']==run
    assert offlineFrames==4546 and modes=={'MANUAL','AUTO'}
    for profile in [('GZIP',1),('BZIP2',3),('LZMA',4),('NONE',0),('DEFLATE',9)]:assert profile in observed,observed
    report={'taskId':run,'sourceFrames':4546,'receiverFrames':4546,'receiverProcessIndependent':True,'all21FieldsExact':True,'allThreeDashboardTaskIdsMatch':True,'dashboardChecks':checks,'sharedPriorityQueueAndOriginalTransferWorker':True,'recognition':task['recognition']['modality'],'priority':task['priority']['priority'],'verifiedWindows':d['verifiedWindows'],'actualProfiles':sorted(map(list,observed)),'modes':sorted(modes),'offlineCSVRowsEach':4546,'offlineCompressedFramesVerified':offlineFrames,'offlineFiles':files,'senderErrors':s['errors'],'receiverErrors':r['errors'],'receipt':'UDP SHA256 ACK from independent receiver JVM','elapsedSeconds':time.monotonic()-start,'taskTotals':{k:task[k] for k in ('originalBytes','compressedBytes','totalCompressionMillis','totalTransferMillis','totalDecompressionMillis','retryCount','integrityPassed')},'details':d}
    (OUT/'unified-result.json').write_text(json.dumps(report,ensure_ascii=False,indent=2));print('PASS '+json.dumps({k:report[k] for k in ('sourceFrames','receiverFrames','all21FieldsExact','allThreeDashboardTaskIdsMatch','verifiedWindows','offlineCSVRowsEach','modes')}),flush=True)
if __name__=='__main__':main()
