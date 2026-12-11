/* Confirm the user's rpm convention affects labels only, using nonzero original speed values. */
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright')
const fs=require('fs'),assert=require('assert/strict'),path=require('path'),dgram=require('dgram')
const OUT='replay-tests/evidence/v2.5',rows=fs.readFileSync('backend/src/test/resources/native21/cubli_raw_20261208_234037.jsonl','utf8').trim().split(/\r?\n/).map(JSON.parse)
const truth=rows.map(r=>JSON.parse(r.payload)),end=truth.findIndex((s,i)=>i>=89&&['spdx','spdy','spdz'].every(k=>Math.abs(s[k])>100)),original=rows.slice(end-89,end+1),expected=truth.slice(end-89,end+1)
;(async()=>{
 assert.equal(original.length,90)
 const browser=await chromium.launch({headless:true,executablePath:'/usr/bin/chromium',args:['--no-sandbox']})
 try{
  const p=await browser.newPage({viewport:{width:1600,height:1000},locale:'zh-CN'}),errors=[];p.on('pageerror',e=>errors.push(e.message))
  async function api(route,method='GET',data,receiver=false){const r=await p.request.fetch(`http://127.0.0.1:${receiver?18090:18080}/api/wheel/replay/${route}`,{method,data});assert.ok(r.ok(),await r.text());return r.json()}
  const current=await api('status'),config={...current.config,algorithm:'GZIP',level:3,sourceMode:'LIVE_UDP',listenHost:'127.0.0.1',listenPort:8008,udpHost:'127.0.0.1',udpPort:19031,externalEnabled:true}
  await api('config','PUT',config);const run=await api('start','POST',{})
  const socket=dgram.createSocket('udp4');try{for(const r of original){await new Promise((resolve,reject)=>socket.send(Buffer.from(r.payload),8008,'127.0.0.1',e=>e?reject(e):resolve()));await p.waitForTimeout(33)}}finally{socket.close()}
  await p.waitForTimeout(200);await api('stop','POST',{});let source
  for(let i=0;i<100;i++){source=await api('status');if(source.phase==='STOPPED')break;await p.waitForTimeout(100)}
  const received=await api('status','GET',undefined,true);assert.equal(source.phase,'STOPPED');assert.equal(source.inputAccepted,90);assert.equal(received.decodedFrames,90);assert.deepEqual(received.history.map(f=>f.status),expected);assert.deepEqual(received.history.map(f=>f.rawStatusJson),original.map(r=>r.payload))
  await p.goto('http://127.0.0.1:18090/wheel-receiver');await p.waitForSelector('[data-field=spdx]')
  for(const key of ['spdx','spdy','spdz']){const row=p.locator(`[data-field=${key}]`);assert.equal((await row.locator('td').nth(3).textContent()).trim(),'rpm');assert.equal(Number(await row.locator('td').nth(2).textContent()),expected.at(-1)[key])}
  assert.match(await p.locator('[data-group=speed]').innerText(),/rpm/);assert.match(await p.locator('[data-field=vq1]').innerText(),/归一化/);assert.match(await p.locator('[data-field=trim]').innerText(),/内部偏置/);assert.equal(await p.locator('.telemetry-table tbody tr').count(),21)
  await p.locator('.telemetry-table-panel').screenshot({path:OUT+'/native-table.png'});await p.locator('.signal-section').screenshot({path:OUT+'/native-signals.png'})
  assert.deepEqual(errors,[])
  const result={runId:run.runId,fromCurrentExtractedRelease:true,originalSliceStart:end-89,frames:90,speedUnit:'rpm',allThreeDisplayedSpeedsEqualOriginalValues:true,noAdditionalDivideBySix:true,trimLabel:'内部偏置',trimUnitUnspecified:true,all21FieldsAndRawTextExact:true,browserErrors:errors}
  fs.writeFileSync(path.join(OUT,'native-units-result.json'),JSON.stringify(result,null,2)+'\n');console.log('PASS '+JSON.stringify(result))
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
