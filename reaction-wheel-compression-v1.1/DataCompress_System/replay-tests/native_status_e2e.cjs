/* Full unchanged user capture, independent UDP receiver, direct device-format UDP and readable failure. */
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const fs=require('fs'),path=require('path'),assert=require('assert/strict'),crypto=require('crypto'),dgram=require('dgram')
const OUT=path.resolve('replay-tests/evidence/v2.5'),INPUT=path.resolve('backend/src/test/resources/native21/cubli_raw_20261208_234037.jsonl')
const RAW=fs.readFileSync(INPUT),SHA='35dcdf27438a50d4744f6cf42331ad63841b9f1a98de810c0e0495b315fe6ab8'
const envelopes=RAW.toString('utf8').trim().split(/\r?\n/).map(JSON.parse),truth=envelopes.map(e=>JSON.parse(e.payload))
const hash=b=>crypto.createHash('sha256').update(b).digest('hex')
fs.mkdirSync(OUT,{recursive:true})
;(async()=>{
 assert.equal(hash(RAW),SHA);assert.equal(truth.length,2453)
 const browser=await chromium.launch({headless:true,executablePath:process.env.CHROMIUM_PATH||'/usr/bin/chromium',args:['--no-sandbox']})
 try{
  const p=await browser.newPage({viewport:{width:1600,height:1000},locale:'zh-CN',timezoneId:'Asia/Shanghai'}),errors=[]
  p.on('pageerror',e=>errors.push(e.message))
  async function api(route,method='GET',data,receiver=false){const r=await p.request.fetch(`http://127.0.0.1:${receiver?18090:18080}${route}`,{method,data});assert.ok(r.ok(),await r.text());const j=await r.json();return j.code===0?j.data:j}
  const state=receiver=>api('/api/wheel/replay/status','GET',undefined,receiver)
  async function upload(){
   const r=await p.request.post('http://127.0.0.1:18080/api/wheel/replay/captures',{multipart:{file:{name:path.basename(INPUT),mimeType:'application/x-ndjson',buffer:RAW}}});assert.ok(r.ok(),await r.text());return r.json()
  }
  async function exportRun(run,label){for(const role of ['sender','receiver']){const r=await p.request.get(`http://127.0.0.1:${role==='receiver'?18090:18080}/api/wheel/replay/recordings/${role}/${run}.zip`);assert.ok(r.ok());fs.writeFileSync(path.join(OUT,`${label}-${role}.zip`),await r.body())}}
  async function waitPhase(phase,seconds=12){let s;for(let i=0;i<seconds*2;i++){s=await state();if(s.phase===phase)return s;await p.waitForTimeout(500)}assert.fail(`Expected ${phase}: ${JSON.stringify({phase:s.phase,error:s.error})}`)}
  await p.goto('http://127.0.0.1:18080/wheel');await p.waitForSelector('[aria-label="抓包来源"] option',{state:'attached'})
  const fileChooser=p.waitForEvent('filechooser');await p.getByRole('button',{name:'上传抓包',exact:true}).click();await(await fileChooser).setFiles(INPUT)
  await p.waitForFunction(()=>document.querySelector('.capture-upload-success')?.textContent.includes('2453'))
  const captureId=await p.getByLabel('抓包来源',{exact:true}).inputValue()
  const capture=(await api('/api/wheel/replay/options')).captureFiles.find(c=>c.id===captureId)
  assert.equal(capture.sha256,SHA);assert.equal(capture.frames,2453);assert.equal(capture.statusSchema,'cubli.status.native21')
  const stored=path.join(process.env.EXTRACT_ROOT,'runtime/wheel-captures',captureId.slice(7),'capture.bin');assert.equal(hash(fs.readFileSync(stored)),SHA)
  await p.locator('.wheel-config-panel').screenshot({path:path.join(OUT,'native-upload.png')})
  await p.getByLabel('策略模式',{exact:true}).selectOption('MANUAL');await p.getByLabel('压缩算法',{exact:true}).selectOption('DEFLATE');await p.getByLabel('压缩等级',{exact:true}).selectOption('6');await p.getByLabel('源数据时序',{exact:true}).selectOption('FIXED30');await p.getByLabel('目标IPv4',{exact:true}).fill('127.0.0.1');await p.getByLabel('UDP端口',{exact:true}).fill('19031')
  await p.getByRole('button',{name:'开始传输',exact:true}).click()
  let source
  for(let i=0;i<220;i++){
   source=await state();assert.notEqual(source.phase,'FAILED',source.error)
   if(i%20===0)console.log('Replay '+source.inputAccepted+'/2453; confirmed '+source.decodedFrames)
   if(source.phase==='COMPLETED')break
   await p.waitForTimeout(500)
  }
  assert.equal(source.phase,'COMPLETED');const receiver=await state(true)
  assert.equal(source.inputAccepted,2453);assert.equal(source.sourceSent,2453);assert.equal(receiver.decodedFrames,2453);assert.equal(source.decodedFrames,2453);assert.equal(source.errors,0);assert.equal(receiver.errors,0)
  assert.deepEqual(receiver.latest.status,truth.at(-1));assert.equal(receiver.latest.rawStatusJson,envelopes.at(-1).payload)
  for(const route of ['transmission','strategy','effect'])assert.equal((await api('/api/dashboard/'+route)).task.id,source.runId)
  await exportRun(source.runId,'full-capture')
  await p.goto('http://127.0.0.1:18090/wheel-receiver');await p.waitForSelector('[data-field=vbat]');assert.equal(await p.locator('.telemetry-table tbody tr').count(),21)
  const keys=(await p.locator('.signal-card').evaluateAll(cards=>cards.flatMap(c=>c.dataset.series.split(',')))).sort();assert.deepEqual(keys,Object.keys(truth[0]).filter(k=>!['type','seq','up_ms','age_ms','valid'].includes(k)).sort())
  assert.match(await p.locator('[data-field=vq1]').innerText(),/归一化/);assert.match(await p.locator('[data-field=vbat]').innerText(),/24.35/);assert.equal(await p.locator('[data-field=ax]').count(),0)
  await p.locator('.telemetry-table-panel').screenshot({path:path.join(OUT,'native-table.png')});await p.locator('.signal-section').screenshot({path:path.join(OUT,'native-signals.png')})
  await p.goto('http://127.0.0.1:18090/receiver');await p.waitForSelector('[data-testid=monitor-frames]');assert.equal(Number(await p.locator('[data-testid=monitor-frames]').textContent()),2453)
  const badCfg={...source.config,udpPort:19039}
  await api('/api/wheel/replay/config','PUT',badCfg);const badStart=await api('/api/wheel/replay/start','POST',{});const failed=await waitPhase('FAILED')
  assert.equal(failed.packetsReceived,0);assert.equal(failed.decodedFrames,0);assert.match(failed.error,/127\.0\.0\.1:19039/);assert.doesNotMatch(failed.error,/IllegalStateException/)
  await p.goto('http://127.0.0.1:18080/wheel');await p.waitForSelector('[role=alert]');assert.match(await p.locator('[role=alert]').innerText(),/19039/);await p.locator('[role=alert]').screenshot({path:path.join(OUT,'udp-target-error.png')})
  const reimport=await upload();assert.equal(reimport.sha256,SHA);assert.equal((await state()).phase,'IDLE');assert.equal((await state()).error,'')
  const cfg={...source.config,capture:reimport.id,sourceMode:'LIVE_UDP',listenHost:'127.0.0.1',listenPort:8008,udpPort:19031,algorithm:'GZIP',level:3}
  await api('/api/wheel/replay/config','PUT',cfg);const liveStart=await api('/api/wheel/replay/start','POST',{})
  const tx=dgram.createSocket('udp4')
  try{for(let i=0;i<90;i++){await new Promise((resolve,reject)=>tx.send(Buffer.from(envelopes[i].payload),8008,'127.0.0.1',e=>e?reject(e):resolve()));await p.waitForTimeout(33)}}finally{tx.close()}
  await p.waitForTimeout(200);await api('/api/wheel/replay/stop','POST',{});const liveSource=await waitPhase('STOPPED');const liveReceiver=await state(true)
  assert.equal(liveSource.inputAccepted,90);assert.equal(liveReceiver.decodedFrames,90);assert.deepEqual(liveReceiver.history.map(f=>f.status),truth.slice(0,90));assert.deepEqual(liveReceiver.history.map(f=>f.rawStatusJson),envelopes.slice(0,90).map(e=>e.payload))
  await exportRun(liveStart.runId,'native-live')
  await api('/api/wheel/replay/config','PUT',{...source.config,capture:'JSONL'});await api('/api/wheel/replay/start','POST',{});await p.waitForTimeout(1300);await api('/api/wheel/replay/stop','POST',{});const legacy=await waitPhase('STOPPED')
  await p.goto('http://127.0.0.1:18090/wheel-receiver');await p.waitForSelector('[data-field=ax]');assert.equal(await p.locator('.signal-card').count(),6)
  assert.equal(hash(fs.readFileSync(INPUT)),SHA);assert.equal(hash(fs.readFileSync(stored)),SHA);assert.deepEqual(errors,[])
  const result={inputSha256:SHA,inputBytes:RAW.length,unmodifiedStoredFile:true,originalInputStillUnmodified:true,captureId,fromExtractedRelease:true,fullCapture:{runId:source.runId,sourceFrames:2453,receiverFrames:2453,windows:receiver.packetsReceived,all21FieldsExact:true,rawStatusTextExact:true,threeDashboardTaskIdsMatch:true},closedPort:{runId:badStart.runId,failed:true,confirmedFrames:0,message:failed.error},nativeUdp:{runId:liveStart.runId,sourceFrames:90,receiverFrames:90,rawStatusTextExact:true,all21FieldsExact:true},legacyCompatible:{sourceFrames:legacy.inputAccepted,receiverFrames:legacy.decodedFrames,plots:6},browserErrors:errors}
  fs.writeFileSync(path.join(OUT,'native-result.json'),JSON.stringify(result,null,2)+'\n');console.log('PASS '+JSON.stringify(result))
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
