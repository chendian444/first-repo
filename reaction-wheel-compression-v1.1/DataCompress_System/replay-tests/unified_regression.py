"""Release smoke: real native UDP inlet, missing-receiver failure, legacy file task."""
import csv,io,json,socket,time,urllib.request,zipfile
from pathlib import Path
from unified_e2e import request,ROOT,OUT

def wait_end(run,expected,seconds=20):
    deadline=time.monotonic()+seconds
    while time.monotonic()<deadline:
        state=request('/api/wheel/replay/status')
        if state['runId']==run and state['phase']==expected:return state
        if state['phase']=='FAILED' and expected!='FAILED':raise AssertionError(state)
        time.sleep(.15)
    raise AssertionError(state)

def main():
    assert request('/api/wheel/replay/options',receiver=True)['runtimeRole']=='receiver'
    with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as sock: sock.bind(('127.0.0.1',0));port=sock.getsockname()[1]
    cfg={'algorithm':'GZIP','level':3,'capture':'JSONL','timing':'FIXED30','loop':False,'externalEnabled':True,'udpHost':'127.0.0.1','udpPort':19031,'sourceMode':'LIVE_UDP','listenHost':'127.0.0.1','listenPort':port,'strategyMode':'MANUAL'}
    request('/api/wheel/replay/config','PUT',cfg);run=request('/api/wheel/replay/start','POST',{})['runId']
    frames=[json.loads(json.loads(s)['payload']) for s in (ROOT/'backend/src/main/resources/wheel-capture/capture.jsonl').read_text().splitlines()[:90]]
    with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as tx:
        for i,f in enumerate(frames):tx.sendto(json.dumps(f).encode(),('127.0.0.1',port));time.sleep(1/30)
    request('/api/wheel/replay/stop','POST',{});s=wait_end(run,'STOPPED');r=request('/api/wheel/replay/status',receiver=True)
    assert s['inputAccepted']==s['decodedFrames']==r['decodedFrames']==90,(s,r)
    assert r['runId']==run and r['latest']['origin']=='LIVE_UDP' and r['latest']['captureUnixMs'] is None
    assert s['errors']==r['errors']==0
    for page in ('transmission','strategy','effect'):assert request('/api/dashboard/'+page)['task']['id']==run
    with zipfile.ZipFile(io.BytesIO(request(f'/api/wheel/replay/recordings/receiver/{run}.zip',receiver=True,binary=True))) as z:
        rows=list(csv.DictReader(io.StringIO(z.read('telemetry.csv').decode())));assert len(rows)==90
        decoded=[json.loads(x)['status'] for x in z.read('received-frames.jsonl').splitlines()];assert decoded==frames
    print('PASS release native status UDP -> original queue -> independent receiver, 90 frames exact and 3 dashboards',flush=True)

    # Connected UDP to a port verified unused. No local preview may mark it successful.
    with socket.socket(socket.AF_INET,socket.SOCK_DGRAM) as free:free.bind(('127.0.0.1',0));missing=free.getsockname()[1]
    cfg.update(sourceMode='REPLAY',udpPort=missing);request('/api/wheel/replay/config','PUT',cfg);bad=request('/api/wheel/replay/start','POST',{})['runId'];failed=wait_end(bad,'FAILED')
    task=request('/api/tasks/'+bad);assert task['state']=='FAILED' and not task['integrityPassed'] and task['retryCount']>=3,task
    assert failed['decodedFrames']==failed['packetsReceived']==0
    with zipfile.ZipFile(io.BytesIO(request(f'/api/wheel/replay/recordings/sender/{bad}.zip',binary=True))) as z:assert len(z.read('source-frames.jsonl').splitlines())>0
    # Let canceled producer callbacks settle before asserting it cannot revert to transmitting.
    time.sleep(.4);assert request('/api/tasks/'+bad)['state']=='FAILED'
    print('PASS missing receiver fails with retries; no false success; source offline records preserved',flush=True)

    payload=('legacy file task regression: telemetry integration must preserve file compression\n'*20).encode();boundary='wheelRegressionBoundary'
    fields={'sourceId':'log-center','mode':'MANUAL','algorithm':'DEFLATE','level':'6'}
    chunks=[f'--{boundary}\r\nContent-Disposition: form-data; name="{k}"\r\n\r\n{v}\r\n'.encode() for k,v in fields.items()]
    chunks += [f'--{boundary}\r\nContent-Disposition: form-data; name="files"; filename="legacy-check.txt"\r\nContent-Type: text/plain\r\n\r\n'.encode()+payload+b'\r\n',f'--{boundary}--\r\n'.encode()]
    req=urllib.request.Request('http://127.0.0.1:18082/api/tasks',data=b''.join(chunks),headers={'Content-Type':'multipart/form-data; boundary='+boundary})
    with urllib.request.urlopen(req,timeout=20) as response:legacy=json.load(response)
    for _ in range(100):
        task=request('/api/tasks/'+legacy['id'])
        if task['state'] in ('COMPLETED','FAILED'):break
        time.sleep(.1)
    assert task['state']=='COMPLETED' and task['packageKind']=='FILE' and task['integrityPassed'],task
    with zipfile.ZipFile(io.BytesIO(request('/api/tasks/'+legacy['id']+'/download/restored',binary=True))) as z:assert any(z.read(n)==payload for n in z.namelist() if not n.endswith('/'))
    print('PASS original FILE task compress/restore integrity and downloadable offline ZIP',flush=True)
    request('/api/transfer/select','POST',{'id':run})
    report={'nativeRunId':run,'nativeFrames':90,'native21FieldsExact':True,'separateReceiver':True,'missingReceiverRunId':bad,'missingReceiverFailed':True,'missingReceiverRetries':request('/api/tasks/'+bad)['retryCount'],'legacyTaskId':legacy['id'],'legacyFileRestoredExact':True}
    (OUT/'unified-regression-result.json').write_text(json.dumps(report,ensure_ascii=False,indent=2));print('PASS '+json.dumps(report),flush=True)
if __name__=='__main__':main()
