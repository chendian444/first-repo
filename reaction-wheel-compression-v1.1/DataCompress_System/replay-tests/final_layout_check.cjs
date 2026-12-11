/* Verify the six-column final protocol table at supported widths with real UDP input. */
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright')
const fs=require('fs'),dgram=require('dgram'),assert=require('assert/strict')
;(async()=>{
 const browser=await chromium.launch({headless:true,executablePath:'/usr/bin/chromium',args:['--no-sandbox']})
 try{
  const p=await browser.newPage(),api=async(route,method='GET',data)=>{const r=await p.request.fetch('http://127.0.0.1:18080/api/wheel/replay/'+route,{method,data});assert.ok(r.ok(),await r.text());return r.json()}
  const current=await api('status');await api('config','PUT',{...current.config,sourceMode:'LIVE_UDP',listenHost:'127.0.0.1',listenPort:9010});await api('start','POST',{})
  const first=JSON.parse(fs.readFileSync('backend/src/test/resources/final21/cubli_raw_20261210_222513.jsonl','utf8').split(/\r?\n/)[0]),tx=dgram.createSocket('udp4')
  await new Promise((resolve,reject)=>tx.send(Buffer.from(first.payload),9010,'127.0.0.1',e=>e?reject(e):resolve()));tx.close();await p.waitForTimeout(100);await api('stop','POST',{})
  let state;for(let i=0;i<50;i++){state=await api('status');if(state.phase==='STOPPED')break;await p.waitForTimeout(100)}assert.equal(state.phase,'STOPPED');assert.equal(state.decodedFrames,1)
  const checks=[]
  for(const width of [1280,1600]){
   await p.setViewportSize({width,height:900});await p.goto('http://127.0.0.1:18090/wheel-receiver');await p.waitForSelector('[data-field=cmd1]')
   const result=await p.evaluate(()=>({width:innerWidth,documentOverflow:document.documentElement.scrollWidth>innerWidth,tableOverflow:document.querySelector('.telemetry-table').scrollWidth>document.querySelector('.telemetry-table').clientWidth+1,rows:document.querySelectorAll('.telemetry-table tbody tr').length,columns:document.querySelectorAll('.telemetry-table thead th').length}))
   assert.equal(result.documentOverflow,false);assert.equal(result.tableOverflow,false);assert.equal(result.rows,21);assert.equal(result.columns,6);checks.push(result)
  }
  fs.writeFileSync('replay-tests/evidence/v2.6/layout-result.json',JSON.stringify({realUdpFinalProtocol:true,checks},null,2)+'\n');console.log('PASS '+JSON.stringify(checks))
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1})
