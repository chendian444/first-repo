/* Two running stacks on 18080 and 18090; run after starting both role scripts. */
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright');const fs=require('fs');const assert=require('assert/strict');
const OUT='replay-tests/evidence/v2.2';fs.mkdirSync(OUT,{recursive:true});
(async()=>{const browser=await chromium.launch({headless:true,executablePath:process.env.CHROMIUM_PATH||'/usr/bin/chromium',args:['--no-sandbox']});try{
 const context=await browser.newContext({viewport:{width:1600,height:1000},locale:'zh-CN',timezoneId:'Asia/Shanghai'});const p=await context.newPage();const errors=[];p.on('pageerror',e=>errors.push(e.message));p.on('console',m=>{if(m.type()==='error'&&!m.text().includes('404'))errors.push(m.text())});
 const api=async(path,method='GET',data,receiver=false)=>{const r=await p.request.fetch('http://127.0.0.1:'+(receiver?'18090':'18080')+path,{method,data});assert.ok(r.ok(),await r.text());const j=await r.json();if(j.code!==undefined){assert.equal(j.code,0);return j.data}return j};
 const waitFor=async(fn)=>{for(let i=0;i<100;i++){const r=await fn();if(r)return r;await p.waitForTimeout(150)}throw Error('condition timed out')};
 let s=await api('/api/wheel/replay/status');if(['RUNNING','DRAINING','STOPPING'].includes(s.phase)){await api('/api/wheel/replay/stop','POST',{});await waitFor(async()=>['STOPPED','COMPLETED'].includes((await api('/api/wheel/replay/status')).phase))}
 // Use the original file picker before starting a stream, and compare panel widths.
 await p.goto('http://127.0.0.1:18080/transmission');await p.waitForSelector('.sender-panel');
 const upload=await p.request.post('http://127.0.0.1:18080/api/transfer/file',{multipart:{files:{name:'ui-layout-reference.txt',mimeType:'text/plain',buffer:Buffer.from('file transfer layout reference\n'.repeat(30))},packageName:'ui-layout-reference.txt',packageKind:'FILE'}});assert.ok(upload.ok(),await upload.text());
 await p.reload();await p.waitForFunction(()=>document.querySelector('.sender-panel')?.textContent.includes('消息队列流式传输'));
 const fileWidth=await p.locator('.sender-panel').evaluate(e=>e.getBoundingClientRect().width);await p.screenshot({path:OUT+'/file-sender.png'});
 const cfg={algorithm:'DEFLATE',level:6,capture:'JSONL',timing:'FIXED30',loop:false,externalEnabled:true,udpHost:'127.0.0.1',udpPort:19031,sourceMode:'REPLAY',listenHost:'0.0.0.0',listenPort:8008,strategyMode:'MANUAL'};
 await api('/api/wheel/replay/config','PUT',cfg);s=await api('/api/wheel/replay/start','POST',{});const run=s.runId;
 await waitFor(async()=>(await api('/api/wheel/replay/status', 'GET')).decodedFrames>=90);
 // Same ordinary sender panel; change an algorithm through its actual controls.
 await p.reload();await p.waitForSelector('.stream-sender-form');assert.equal(await p.locator('.sender-panel').evaluate(e=>e.getBoundingClientRect().width),fileWidth);
 await p.locator('.stream-sender-form select').nth(2).selectOption('NONE');await p.getByRole('button',{name:'应用配置',exact:true}).click();await waitFor(async()=>(await api('/api/wheel/replay/status')).lastPacket?.algorithm==='NONE');
 await p.locator('.stream-sender-form select').nth(2).selectOption('GZIP');await p.getByRole('button',{name:'应用配置',exact:true}).click();await waitFor(async()=>(await api('/api/wheel/replay/status')).lastPacket?.algorithm==='GZIP');
 await waitFor(async()=>(await api('/api/wheel/replay/status', 'GET',undefined,true)).receiverRecording.events.length>=12);
 const strategy=await api('/api/dashboard/strategy');assert.equal(strategy.task.id,run);assert.ok(strategy.compressionTrend.some(x=>x.algorithm==='NONE'&&x.ratio===100));assert.ok(strategy.compressionTrend.some(x=>x.algorithm==='GZIP'&&x.ratio<100));
 let prior=-1;for(const point of strategy.compressionTrend){assert.ok(point.elapsedMillis>=prior);prior=point.elapsedMillis}
 const results={runId:run,fileAndStreamSenderWidth:fileWidth,resolutions:[],timelinePoints:strategy.compressionTrend.length};
 for(const width of [1280,1600,2048]){
  await p.setViewportSize({width,height:1000});
  for(const route of ['transmission','strategy','effect','wheel','wheel-receiver','receiver']){
   const receiving=['receiver','wheel-receiver'].includes(route);await p.goto(`http://127.0.0.1:${receiving?'18090':'18080'}/${route}`);
   await p.waitForSelector(route==='wheel'||route==='wheel-receiver'?'.telemetry-table-panel':route==='effect'?'.effect-layout':route==='strategy'?'.compression-trend-panel':route==='transmission'?'.stream-sender-form':'.receiver-display-page');
   await p.waitForTimeout(450);
   const overflow=await p.evaluate(()=>document.documentElement.scrollWidth-innerWidth);assert.ok(overflow<=1,`${route} at ${width} overflow ${overflow}`);
   assert.equal(await p.locator('.stream-note,.field-help,.conclusion-intro').count(),0);
   if(route==='wheel'||route==='wheel-receiver'){
    assert.equal(await p.locator('.telemetry-table tbody tr').count(),21);assert.equal(await p.locator('.signal-card').count(),16);
    assert.equal(await p.locator('.telemetry-table-panel details,.telemetry-table-panel .table-scroll').count(),0);
    const dimensions=await p.locator('.telemetry-table-panel').evaluate(e=>({bottom:e.getBoundingClientRect().bottom,last:e.querySelector('tbody tr:last-child').getBoundingClientRect().bottom}));assert.ok(dimensions.last<=dimensions.bottom+1);
    for(const box of await p.locator('.record-log').all()){assert.ok(await box.locator('.record-log-line').count()<=10);assert.equal(await box.evaluate(e=>e.scrollHeight>e.clientHeight),false)}
    assert.equal(await p.getByText('原串口遥测',{exact:true}).count(),0);assert.equal(await p.getByText('当前完整UDP消息',{exact:true}).count(),0);
    if(route==='wheel-receiver'){assert.equal(await p.locator('.record-log-line').count(),10);assert.ok((await p.locator('.telemetry-kpis').textContent()).includes('GZIP'));assert.ok(await p.locator('.signal-card .line-chart-shell').first().getAttribute('data-points')!=='0')}
   }
   if(route==='effect'){
    const box=await p.locator('.effect-layout').boundingBox();assert.ok(box.y<110,`effect top gap ${box.y}`);
    const chart=await p.locator('.network-status-panel .line-chart-shell').boundingBox();assert.ok(chart.height>=230);
    const before=(await api('/api/dashboard/effect')).network.metrics[0].value;await p.waitForTimeout(1300);const after=(await api('/api/dashboard/effect')).network.metrics[0].value;assert.notEqual(before,after,'live effect stopped updating');
   }
   if(width===1600){await p.screenshot({path:OUT+'/'+route+'.png'});if(route==='wheel-receiver'){await p.locator('.signal-section').scrollIntoViewIfNeeded();await p.screenshot({path:OUT+'/receiver-16-channels.png',fullPage:true})}}
   results.resolutions.push({width,route,overflow});
  }
 }
 const r=await api('/api/wheel/replay/status','GET',undefined,true);const list=await api('/api/wheel/replay/recordings/receiver','GET',undefined,true);const name=list.find(x=>x.runId===run)?.name;assert.match(name,/^RX_\d{8}_\d{6}_[a-f0-9]{6}$/);
 await p.goto('http://127.0.0.1:18090/wheel-receiver');await p.waitForSelector('.record-download');const downloadEvent=p.waitForEvent('download');await p.locator('.record-download').click();const download=await downloadEvent;assert.equal(download.suggestedFilename(),name+'.zip');assert.ok(fs.statSync(await download.path()).size>1000);
 await api('/api/wheel/replay/stop','POST',{});await waitFor(async()=>(await api('/api/wheel/replay/status')).phase==='STOPPED');
 const end=await api('/api/wheel/replay/status'),received=await api('/api/wheel/replay/status','GET',undefined,true);assert.equal(end.inputAccepted,received.decodedFrames);
 // A user can return to normal uploads from a completed stream via the original picker.
 await p.goto('http://127.0.0.1:18080/transmission');await p.waitForSelector('.stream-sender-form');const fileChooser=p.waitForEvent('filechooser');await p.getByRole('button',{name:'选择文件',exact:true}).click();await(await fileChooser).setFiles({name:'after-stream.txt',mimeType:'text/plain',buffer:Buffer.from('normal file upload after stream')});await p.waitForFunction(()=>!document.querySelector('.stream-sender-form'));
 assert.equal(errors.length,0,errors.join('\n'));results.restoredFrames=received.decodedFrames;results.historyName=name;results.logsLastTen=true;results.tableRows=21;results.receiverCurves=16;results.effectRealtimePolling=true;results.originalFilePickerAfterStream=true;results.browserErrors=errors;
 fs.writeFileSync(OUT+'/ui-result.json',JSON.stringify(results,null,2));console.log('PASS '+JSON.stringify(results));
 }finally{await browser.close()}})().catch(e=>{console.error(e);process.exit(1)});
