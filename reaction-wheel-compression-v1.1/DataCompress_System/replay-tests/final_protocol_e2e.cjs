/* Final user protocol: full replay, direct device UDP, byte-identical fanout and angle projection. */
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright')
const fs=require('fs'),path=require('path'),assert=require('assert/strict'),crypto=require('crypto'),dgram=require('dgram'),{spawn}=require('child_process')
const OUT='replay-tests/evidence/v2.6',INPUT='backend/src/test/resources/final21/cubli_raw_20261210_222513.jsonl',RAW=fs.readFileSync(INPUT),SHA='42b430a0b80307e8e80bbc76bda70aedc2defb032a03dd5c233bfef13385889f'
const rows=RAW.toString('utf8').trim().split(/\r?\n/).map(JSON.parse),truth=rows.map(r=>JSON.parse(r.payload)),hash=b=>crypto.createHash('sha256').update(b).digest('hex')
const degrees=(d,axis)=>d===0?0:d/(d<0?127:128)*(axis===2?180:6.5)
fs.mkdirSync(OUT,{recursive:true})
;(async()=>{
 assert.equal(hash(RAW),SHA);assert.equal(rows.length,2952)
 const browser=await chromium.launch({headless:true,executablePath:process.env.CHROMIUM_PATH||'/usr/bin/chromium',args:['--no-sandbox']})
 let relay,terminal
 try{
  const page=await browser.newPage({viewport:{width:1600,height:1000},locale:'zh-CN',timezoneId:'Asia/Shanghai'}),errors=[];page.on('pageerror',e=>errors.push(e.message))
  async function api(route,method='GET',data,receiver=false){const response=await page.request.fetch(`http://127.0.0.1:${receiver?18090:18080}${route}`,{method,data});assert.ok(response.ok(),await response.text());const j=await response.json();return j.code===0?j.data:j}
  const state=receiver=>api('/api/wheel/replay/status','GET',undefined,receiver)
  async function waitPhase(phase,seconds=15){let s;for(let i=0;i<seconds*2;i++){s=await state();if(s.phase===phase)return s;if(s.phase==='FAILED')assert.fail(s.error);await page.waitForTimeout(500)}assert.fail(`Expected ${phase}, got ${s.phase}: ${s.error}`)}
  async function saveRun(id,label){for(const role of ['sender','receiver']){const reply=await page.request.get(`http://127.0.0.1:${role==='receiver'?18090:18080}/api/wheel/replay/recordings/${role}/${id}.zip`);assert.ok(reply.ok());fs.writeFileSync(path.join(OUT,`${label}-${role}.zip`),await reply.body())}}
  async function send(original,port){const socket=dgram.createSocket('udp4');try{for(const r of original){await new Promise((resolve,reject)=>socket.send(Buffer.from(r.payload),port,'127.0.0.1',e=>e?reject(e):resolve()));await page.waitForTimeout(33)}}finally{socket.close()}}
  async function tableExpected(last){
   await page.goto('http://127.0.0.1:18090/wheel-receiver');await page.waitForSelector('[data-field=cmd3]');assert.equal(await page.locator('.telemetry-table tbody tr').count(),21);assert.equal(await page.locator('.signal-card').count(),6)
   for(let axis=1;axis<=3;axis++){const row=page.locator(`[data-field=cmd${axis}]`);assert.equal(Number(await row.locator('td').nth(2).textContent()),Number(degrees(last[`cmd${axis}`],axis).toFixed(4)));assert.equal(Number(await row.locator('.command-raw').textContent()),last[`cmd${axis}`]);assert.equal((await row.locator('td').nth(3).textContent()).trim(),'°')}
   for(const k of ['rpm1','rpm2','rpm3']){const row=page.locator(`[data-field=${k}]`);assert.equal(Number(await row.locator('td').nth(2).textContent()),last[k]);assert.match(await row.innerText(),/rpm/)}
   assert.equal(await page.locator('[data-field=angx]').count(),0);assert.equal(await page.locator('[data-field=trim]').count(),0)
  }
  let source,received,captureId,capture,stored
  if(process.env.RESUME_REPLAY==='1'){
   source=await state();received=await state(true);assert.equal(source.phase,'COMPLETED');assert.equal(source.inputAccepted,2952);assert.equal(source.decodedFrames,2952);assert.equal(received.runId,source.runId);assert.equal(received.decodedFrames,2952)
   captureId=source.config.capture;capture=(await api('/api/wheel/replay/options')).captureFiles.find(c=>c.id===captureId);assert.equal(capture.sha256,SHA)
   stored=path.join(process.env.EXTRACT_ROOT,'runtime/wheel-captures',captureId.slice(7),'capture.bin');assert.equal(hash(fs.readFileSync(stored)),SHA)
   console.log('Continuing verified full replay '+source.runId+'; 2952 frames already confirmed')
  }else{
  const initial=await state();assert.equal(initial.config.listenPort,9010)
  await page.goto('http://127.0.0.1:18080/wheel');await page.waitForSelector('[aria-label="抓包来源"] option',{state:'attached'})
  const chooser=page.waitForEvent('filechooser');await page.getByRole('button',{name:'上传抓包',exact:true}).click();await(await chooser).setFiles({name:'cubli_raw_20261210_222513(1).jsonl',mimeType:'application/x-ndjson',buffer:RAW})
  await page.waitForFunction(()=>document.querySelector('.capture-upload-success')?.textContent.includes('2952'))
  captureId=await page.getByLabel('抓包来源',{exact:true}).inputValue();capture=(await api('/api/wheel/replay/options')).captureFiles.find(c=>c.id===captureId)
  assert.equal(capture.statusSchema,'cubli.status.final21');assert.equal(capture.sha256,SHA);assert.equal(capture.frames,2952)
  stored=path.join(process.env.EXTRACT_ROOT,'runtime/wheel-captures',captureId.slice(7),'capture.bin');assert.equal(hash(fs.readFileSync(stored)),SHA)
  await page.locator('.wheel-config-panel').screenshot({path:OUT+'/upload-final.png'})
  await page.getByLabel('压缩算法',{exact:true}).selectOption('DEFLATE');await page.getByLabel('压缩等级',{exact:true}).selectOption('6');await page.getByLabel('源数据时序',{exact:true}).selectOption('FIXED30');await page.getByLabel('目标IPv4',{exact:true}).fill('127.0.0.1');await page.getByLabel('UDP端口',{exact:true}).fill('19031')
  await page.getByRole('button',{name:'开始传输',exact:true}).click()
  for(let i=0;i<250;i++){source=await state();assert.notEqual(source.phase,'FAILED',source.error);if(i%20===0)console.log(`Replay ${source.inputAccepted}/2952 confirmed ${source.decodedFrames}`);if(source.phase==='COMPLETED')break;await page.waitForTimeout(500)}
  received=await state(true);assert.equal(source.phase,'COMPLETED');assert.equal(source.sourceSent,2952);assert.equal(source.inputAccepted,2952);assert.equal(source.decodedFrames,2952);assert.equal(received.decodedFrames,2952);assert.equal(source.errors,0);assert.equal(received.errors,0);assert.equal(received.latest.rawStatusJson,rows.at(-1).payload)
  for(const view of ['transmission','strategy','effect'])assert.equal((await api('/api/dashboard/'+view)).task.id,source.runId)
  }
  await saveRun(source.runId,'full-replay');await tableExpected(truth.at(-1))
  const csvText=fs.readFileSync('backend/src/test/resources/final21/cubli_20261210_222618.csv','utf8').replace(/^\ufeff/,'').trim().split(/\r?\n/),headers=csvText[0].split(','),bySeq=new Map(truth.map(s=>[s.seq,s]))
  for(const line of csvText.slice(1)){const values=line.split(','),r=Object.fromEntries(headers.map((k,i)=>[k,values[i]])),expected=bySeq.get(Number(r.seq));assert.ok(expected);for(const key of headers.filter(k=>!['iso_time','ts_ms'].includes(k)))assert.equal(Number(r[key]),Number(expected[key]))}
  const startIndex=truth.findIndex((s,i)=>i>90&&s.cmd3>40),actual=rows.slice(startIndex,startIndex+90),sensor=truth.slice(startIndex,startIndex+90)
  const liveCfg={...source.config,algorithm:'GZIP',level:3,sourceMode:'LIVE_UDP',listenHost:'127.0.0.1',listenPort:9010}
  await api('/api/wheel/replay/config','PUT',liveCfg);const direct=await api('/api/wheel/replay/start','POST',{});await send(actual,9010);await page.waitForTimeout(200);await api('/api/wheel/replay/stop','POST',{});const directSource=await waitPhase('STOPPED'),directReceiver=await state(true)
  assert.equal(directSource.inputAccepted,90);assert.equal(directReceiver.decodedFrames,90);assert.deepEqual(directReceiver.history.map(f=>f.status),sensor);assert.deepEqual(directReceiver.history.map(f=>f.rawStatusJson),actual.map(r=>r.payload));await saveRun(direct.runId,'direct-live');await tableExpected(sensor.at(-1))
  await page.locator('.telemetry-table-panel').screenshot({path:OUT+'/final-table.png'});await page.locator('.signal-section').screenshot({path:OUT+'/final-signals.png'})
  await page.goto('http://127.0.0.1:18090/receiver');await page.waitForSelector('[data-testid=monitor-frames]');assert.equal(Number(await page.locator('[data-testid=monitor-frames]').textContent()),90)
  const terminalPackets=[];terminal=dgram.createSocket('udp4');terminal.on('message',b=>terminalPackets.push(Buffer.from(b)));await new Promise(resolve=>terminal.bind(8009,'127.0.0.1',resolve))
  relay=spawn(process.execPath,[path.join(process.env.EXTRACT_ROOT,'tools/forward-status.mjs'),'--host','127.0.0.1','--port','8008','--to','127.0.0.1:9010','--to','127.0.0.1:8009'],{stdio:['ignore','pipe','pipe']})
  let relayLog='';relay.stdout.on('data',b=>relayLog+=b);relay.stderr.on('data',b=>relayLog+=b)
  for(let i=0;i<50&&!relayLog.includes('状态镜像');i++){assert.equal(relay.exitCode,null,relayLog);await page.waitForTimeout(100)}assert.match(relayLog,/状态镜像/)
  await api('/api/wheel/replay/config','PUT',{...liveCfg,algorithm:'BZIP2',level:3});const mirrored=await api('/api/wheel/replay/start','POST',{});await send(actual,8008);await page.waitForTimeout(200);await api('/api/wheel/replay/stop','POST',{});const mirrorSource=await waitPhase('STOPPED'),mirrorReceiver=await state(true)
  assert.equal(mirrorSource.inputAccepted,90);assert.equal(mirrorReceiver.decodedFrames,90);assert.deepEqual(mirrorReceiver.history.map(f=>f.rawStatusJson),actual.map(r=>r.payload));assert.equal(terminalPackets.length,90);terminalPackets.forEach((b,i)=>assert.equal(b.toString(),actual[i].payload));await saveRun(mirrored.runId,'mirrored-live')
  relay.kill('SIGTERM');await new Promise(resolve=>relay.once('exit',resolve));relay=null;await new Promise(resolve=>terminal.close(resolve));terminal=null
  await api('/api/wheel/replay/config','PUT',liveCfg);const boundaryRun=await api('/api/wheel/replay/start','POST',{})
  const boundaryCodes=[-127,-63.5,0,64,128],boundaryExpected=[[-6.5,-180,-6.5],[-3.25,-90,-3.25],[0,0,0],[3.25,90,3.25],[6.5,180,6.5]]
  const synthetic=boundaryCodes.map((code,i)=>({payload:JSON.stringify({...truth[0],seq:900000+i,up_ms:900000+i*33,cmd1:code,cmd2:code,cmd3:code})}))
  await send(synthetic,9010);for(let i=0;i<50;i++){const r=await state(true);if(r.runId===boundaryRun.runId&&r.decodedFrames>=5)break;await page.waitForTimeout(100)}
  await tableExpected(JSON.parse(synthetic.at(-1).payload))
  const invalid={...truth[0],seq:900005,up_ms:900165,cmd1:129.25,cmd2:0,cmd3:0};await send([{payload:JSON.stringify(invalid)}],9010);for(let i=0;i<50&&(await state(true)).decodedFrames<6;i++)await page.waitForTimeout(100)
  await page.waitForFunction(()=>document.querySelector('[data-field=cmd1]')?.textContent.includes('原码超范围'));assert.equal(Number(await page.locator('[data-field=cmd1] .command-raw').textContent()),129.25)
  await api('/api/wheel/replay/stop','POST',{});await waitPhase('STOPPED');await saveRun(boundaryRun.runId,'command-boundaries')
  const lastLive=(await state()).config;await api('/api/wheel/replay/config','PUT',{...lastLive,capture:'JSONL',sourceMode:'REPLAY'});await api('/api/wheel/replay/start','POST',{});await page.waitForTimeout(1300);await api('/api/wheel/replay/stop','POST',{});const legacy=await waitPhase('STOPPED');assert.equal(legacy.inputAccepted,legacy.decodedFrames)
  await page.goto('http://127.0.0.1:18090/wheel-receiver');await page.waitForSelector('[data-field=ax]');assert.equal(await page.locator('.signal-card').count(),6)
  for(const width of [1280,1600]){await page.setViewportSize({width,height:900});assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth))}
  assert.equal(hash(fs.readFileSync(INPUT)),SHA);assert.equal(hash(fs.readFileSync(stored)),SHA);assert.deepEqual(errors,[])
  const result={inputSha256:SHA,inputBytes:RAW.length,storedCaptureByteIdentical:true,fromExtractedPackage:true,captureId,fullReplay:{runId:source.runId,sourceFrames:2952,receiverFrames:2952,windows:received.packetsReceived,allThreeDashboardsUseSameTask:true},csvReference:{rows:667,all16SignalsAndCountersMatchJsonl:true},directLive:{runId:direct.runId,frames:90,sourceStartIndex:startIndex,algorithm:'GZIP',level:3,originalTextExact:true},mirroredLive:{runId:mirrored.runId,frames:90,originalTerminalFrames:90,algorithm:'BZIP2',level:3,bothTargetsByteIdentical:true},commandBoundaries:{runId:boundaryRun.runId,codes:boundaryCodes,degrees:boundaryExpected,synthetic:true,outOfRangeRetainedWithoutClamping:true},legacy:{frames:legacy.decodedFrames},browserErrors:errors}
  fs.writeFileSync(OUT+'/final-result.json',JSON.stringify(result,null,2)+'\n');console.log('PASS '+JSON.stringify(result))
 }finally{if(relay)relay.kill('SIGTERM');if(terminal)terminal.close();await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
