/* Exercise capture upload through the real Vue page, bridge, Java queue and UDP receiver. */
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const fs = require('fs'), path = require('path'), assert = require('assert/strict')
const OUT = path.resolve(process.env.EVIDENCE_DIR || 'replay-tests/evidence/v2.4')
const FIXTURES = path.resolve('backend/src/test/resources/capture-upload')
fs.mkdirSync(OUT, { recursive: true })
;(async () => {
 const browser = await chromium.launch({ headless: true, executablePath: process.env.CHROMIUM_PATH || '/usr/bin/chromium', args: ['--no-sandbox'] })
 try {
  const p = await browser.newPage({ viewport: { width: 1600, height: 1000 }, locale: 'zh-CN', timezoneId: 'Asia/Shanghai' })
  const errors = []; p.on('pageerror', e => errors.push(e.message))
  async function api(route, method='GET', data, receiver=false) {
   const r = await p.request.fetch(`http://127.0.0.1:${receiver?18090:18080}${route}`, { method, data })
   assert.ok(r.ok(), await r.text()); const j = await r.json(); return j.code===0?j.data:j
  }
  const status = receiver => api('/api/wheel/replay/status','GET',undefined,receiver)
  const options = () => api('/api/wheel/replay/options')
  async function uploadRequest(name,buffer,receiver=false) {
   return p.request.post(`http://127.0.0.1:${receiver?18090:18080}/api/wheel/replay/captures`, { multipart: { file: { name, mimeType:'application/octet-stream', buffer } } })
  }
  const truth = JSON.parse(fs.readFileSync(path.join(FIXTURES,'expected.json')))
  if (process.env.VERIFY_RESTART === '1') {
   const result = JSON.parse(fs.readFileSync(path.join(OUT,'upload-result.json')))
   assert.equal((await status()).config.capture,result.lastCaptureId)
   assert.equal((await options()).captureFiles.length,6)
   await p.goto('http://127.0.0.1:18080/wheel')
   await p.waitForFunction(id => document.querySelector('[aria-label="抓包来源"]')?.value === id,result.lastCaptureId)
   assert.match(await p.locator('[data-testid=capture-summary]').innerText(),/90 帧/)
   await p.getByRole('button',{name:'开始传输',exact:true}).click()
   let s
   for(let i=0;i<120;i++){ s=await status();if(s.phase==='COMPLETED')break;await p.waitForTimeout(100) }
   const r=await status(true);assert.equal(s.phase,'COMPLETED');assert.equal(r.decodedFrames,90)
   assert.deepEqual(r.history.map(f=>f.status),truth)
   result.restart={selectionRestored:true,uploadedFilesRestored:4,replayedFrames:90,all21FieldsExact:true};result.browserErrors.push(...errors)
   fs.writeFileSync(path.join(OUT,'upload-result.json'),JSON.stringify(result,null,2)+'\n')
   console.log('PASS restart '+JSON.stringify(result.restart));return
  }
  assert.equal((await options()).captureFiles.length,2)
  const initial = (await status()).config.capture
  const bad = { ...truth[0] };delete bad.gx
  let reply=await uploadRequest('broken.jsonl',Buffer.from(JSON.stringify(bad)))
  assert.equal(reply.status(),400);assert.match((await reply.json()).message,/第1行/)
  reply=await uploadRequest('broken.pcap',fs.readFileSync(path.join(FIXTURES,'mixed-traffic.pcap')).subarray(0,30))
  assert.equal(reply.status(),400);assert.equal((await status()).config.capture,initial);assert.equal((await options()).captureFiles.length,2)
  reply=await uploadRequest('receiver.jsonl',fs.readFileSync(path.join(FIXTURES,'console-capture.jsonl')),true)
  assert.equal(reply.status(),400)
  await p.goto('http://127.0.0.1:18080/wheel')
  await p.waitForSelector('[aria-label="抓包来源"] option', { state: 'attached' })
  const cases=[
   {file:'console-capture.jsonl',name:'新的测试抓包.jsonl',format:'JSONL',algorithm:'GZIP',level:'3',timing:'FIXED30'},
   {file:'mixed-traffic.pcap',name:'mixed-traffic.pcap',format:'PCAP',algorithm:'DEFLATE',level:'6',timing:'CAPTURE_TIME'},
   {file:'wireshark-traffic.pcapng',name:'wireshark-traffic.pcapng',format:'PCAPNG',algorithm:'BZIP2',level:'3',timing:'CAPTURE_TIME'},
   {file:'native-status.ndjson',name:'native-status.ndjson',format:'JSONL',algorithm:'LZMA',level:'1',timing:'FIXED30'}
  ]
  const runs=[]
  for(const [index,c] of cases.entries()){
   await p.waitForFunction(()=>!document.querySelector('.wheel-capture-tools button')?.disabled)
   const chooser=p.waitForEvent('filechooser');await p.getByRole('button',{name:'上传抓包',exact:true}).click()
   await (await chooser).setFiles({name:c.name,mimeType:'application/octet-stream',buffer:fs.readFileSync(path.join(FIXTURES,c.file))})
   await p.waitForFunction(name=>document.querySelector('.capture-upload-success')?.textContent.includes(name),c.name)
   const id=await p.getByLabel('抓包来源',{exact:true}).inputValue();assert.match(id,/^upload:/)
   let entry=(await options()).captureFiles.find(f=>f.id===id)
   assert.equal(entry.frames,90);assert.equal(entry.format,c.format);assert.equal(entry.skippedPackets,index===1||index===2?2:0)
   assert.match(await p.locator('[data-testid=capture-summary]').innerText(),/90 帧/)
   await p.reload();await p.waitForFunction(id=>document.querySelector('[aria-label="抓包来源"]')?.value===id,id)
   if(index===0)await p.locator('.wheel-config-panel').screenshot({path:path.join(OUT,'upload-controls.png')})
   await p.getByLabel('策略模式',{exact:true}).selectOption('MANUAL')
   await p.getByLabel('压缩算法',{exact:true}).selectOption(c.algorithm)
   await p.getByLabel('压缩等级',{exact:true}).selectOption(c.level)
   await p.getByLabel('源数据时序',{exact:true}).selectOption(c.timing)
   await p.getByLabel('目标IPv4',{exact:true}).fill('127.0.0.1')
   await p.getByLabel('UDP端口',{exact:true}).fill('19031')
   if(index===3)assert.equal(await p.locator('[aria-label="源数据时序"] option[value=CAPTURE_TIME]').evaluate(el => el.disabled),true)
   await p.getByRole('button',{name:'开始传输',exact:true}).click()
   await p.waitForFunction(()=>document.querySelector('.telemetry-state')?.textContent.includes('传输中'))
   assert.equal(await p.getByRole('button',{name:'上传抓包',exact:true}).isDisabled(),true)
   if(index===0){reply=await uploadRequest('blocked.jsonl',fs.readFileSync(path.join(FIXTURES,'console-capture.jsonl')));assert.equal(reply.status(),400);assert.match((await reply.json()).message,/先停止/)}
   let s
   for(let i=0;i<120;i++){s=await status();if(s.phase==='COMPLETED')break;assert.notEqual(s.phase,'FAILED',s.error);await p.waitForTimeout(100)}
   assert.equal(s.phase,'COMPLETED');const r=await status(true)
   assert.equal(s.sourceCapture.id,id);assert.equal(s.inputAccepted,90);assert.equal(s.decodedFrames,90);assert.equal(r.decodedFrames,90);assert.equal(s.errors,0);assert.equal(r.errors,0)
   assert.equal(r.lastPacket.algorithm,c.algorithm);assert.equal(r.lastPacket.level,Number(c.level))
   assert.deepEqual(r.history.map(f=>f.status),truth)
   assert.equal(r.history[0].captureId,id)
   assert.equal(r.history.at(-1).replayElapsedMs,c.timing==='CAPTURE_TIME'?2937:2967)
   if(index===3)assert.equal(r.history[0].captureUnixMs,null)
   else assert.equal(r.history[0].captureUnixMs,1796788800000)
   for(const route of ['transmission','strategy','effect'])assert.equal((await api('/api/dashboard/'+route)).task.id,s.runId)
   for(const role of ['sender','receiver']){
    const resp=await p.request.get(`http://127.0.0.1:${role==='receiver'?18090:18080}/api/wheel/replay/recordings/${role}/${s.runId}.zip`)
    assert.ok(resp.ok());fs.writeFileSync(path.join(OUT,`${c.format.toLowerCase()}-${index}-${role}.zip`),await resp.body())
   }
   runs.push({file:c.name,captureId:id,runId:s.runId,sourceFrames:90,receivedFrames:90,all21FieldsExact:true,algorithm:c.algorithm,level:Number(c.level),timing:c.timing,packets:r.packetsReceived})
  }
  await p.goto('http://127.0.0.1:18090/wheel-receiver');await p.waitForSelector('.signal-card')
  assert.equal(await p.locator('.signal-card').count(),6);assert.equal(await p.locator('.telemetry-table tbody tr').count(),21)
  await p.screenshot({path:path.join(OUT,'receiver-new-capture.png'),fullPage:true})
  await p.goto('http://127.0.0.1:18090/receiver');await p.waitForSelector('[data-testid=monitor-frames]')
  assert.equal(Number(await p.locator('[data-testid=monitor-frames]').textContent()),90)
  await p.goto('http://127.0.0.1:18080/wheel');await p.waitForSelector('[aria-label="抓包来源"]')
  for(const width of [1280,1600]){await p.setViewportSize({width,height:900});await p.waitForTimeout(250);assert.ok(await p.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),`width=${width}`)}
  assert.equal((await options()).captureFiles.length,6);assert.deepEqual(errors,[])
  const result={syntheticTestInputs:true,fromExtractedRelease:true,invalidUploadsDoNotReplaceSelection:true,uploadBlockedWhileRunning:true,receiverRejectsUploads:true,refreshKeepsSelection:true,filesInSelector:6,runs,lastCaptureId:runs.at(-1).captureId,browserErrors:errors}
  fs.writeFileSync(path.join(OUT,'upload-result.json'),JSON.stringify(result,null,2)+'\n');console.log('PASS '+JSON.stringify(result))
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
