const $=id=>document.getElementById(id);
let state=null;
function metric(label,value){const d=document.createElement('div');d.className='metric';d.textContent=label;const b=document.createElement('b');b.textContent=value;d.append(b);$('metrics').append(d)}
function f32(v){const a=new ArrayBuffer(4),d=new DataView(a);d.setFloat32(0,v,true);return [...new Uint8Array(a)].map(x=>x.toString(16).padStart(2,'0')).join(' ')}
function row(parent,cells){const tr=document.createElement('tr');for(const text of cells){const td=document.createElement('td');td.textContent=text;tr.append(td)}parent.append(tr)}
async function update(){
 try{
  const r=await fetch('/api/status');if(!r.ok)throw Error('HTTP '+r.status);state=await r.json();
  const p=state.packet,latest=state.latest,q=state.sourceQuality;
  $('health').textContent=state.online?'遥测更新中':q&&!q.valid?'STM32数据无效':q&&q.age_ms>=200?'STM32数据陈旧':'等待源数据 / 采样陈旧';
  $('role').textContent=state.role==='relay'?'压缩发送端':'UDP接收解压端';
  $('origin').textContent='来源：'+(latest?.origin??'未知');$('time').textContent='距最近上报 '+(state.latestAgeSeconds?.toFixed(1)??'—')+' s';$('device').textContent=latest?.device_id??'';
  $('metrics').replaceChildren();metric('接收源样本累计',state.counts.accepted);metric('UDP发送 / 接收',`${state.counts.sent} / ${state.counts.receivedPackets}`);
  metric('当前窗口源样本 / 保留样本',p?`${p.source_count} / ${p.sample_count}`:'—');metric('规范化JSON / zlib压缩',p?`${p.raw_bytes} / ${p.compressed_bytes} B`:'—');
  metric('载荷节省',p?((1-p.compressed_bytes/p.raw_bytes)*100).toFixed(1)+'%':'—');metric('UDP JSON帧体大小',p?p.udp_bytes+' B':'—');
  metric('拒绝 / 同序号重复',`${state.counts.invalid} / ${state.counts.duplicate}`);metric('输出包序缺口 / 迟到',`${state.counts.packetGaps} / ${state.counts.latePackets}`);
  $('window').textContent=p?`包序号 ${p.packet_seq} · ${p.mode} · 窗口 ${new Date(p.window_start_unix_ms).toISOString()} ～ ${new Date(p.window_end_unix_ms).toISOString()}`:'等待第一个1Hz窗口';
  $('source-meta').textContent=latest?`协议 ${state.schema} · 源序号 ${latest.seq} · PC收包 ${latest.received_unix_ms?new Date(latest.received_unix_ms).toISOString():'无独立记录'} · gateway_ms不是AT32采样时间`:'';
  $('metadata').replaceChildren();
  if(q){for(const [key,label,unit] of [['type','报文类型',''],['seq','ESP32上报序号','uint32'],['up_ms','ESP32运行时间','ms'],['age_ms','STM32数据年龄','ms'],['valid','STM32帧有效','bool']]){const value=q[key];row($('metadata'),[label,String(value),unit,typeof value==='number'?'0x'+(value>>>0).toString(16).padStart(8,'0'):'—'])}}
  $('values').replaceChildren();const selected=$('channel').value;$('channel').replaceChildren();
  state.channels.forEach(([key,label,unit],i)=>{const v=latest?.values[key],usable=!q||(q.valid&&q.age_ms>=0&&q.age_ms<200);row($('values'),[`DBG${String(i+1).padStart(3,'0')} ${label}`,v===undefined||!usable?'—':Number(v).toFixed(key.startsWith('wheel')&&key.endsWith('speed')?2:key.startsWith('controlout')?4:3),unit,v===undefined||!usable?'—':f32(v)]);$('channel').add(new Option(label,key))});
  if(state.channels.some(x=>x[0]===selected))$('channel').value=selected;
  $('events').textContent=state.events.map(e=>new Date(e.time*1000).toLocaleTimeString()+' '+e.message).join('\n')||'暂无协议错误';draw();
 }catch(e){$('health').textContent='连接失败：'+e.message}
}
function draw(){
 const c=$('chart'),ctx=c.getContext('2d');ctx.clearRect(0,0,c.width,c.height);if(!state)return;
 const key=$('channel').value,history=state.history||[],values=history.filter(x=>x.valid!==false).map(x=>x.values[key]);if(!values.length)return;
 let lo=Math.min(...values),hi=Math.max(...values),span=hi-lo||1,connected=false;ctx.strokeStyle='#6ce1c7';ctx.lineWidth=1.5;ctx.beginPath();
 history.forEach((item,i)=>{if(item.valid===false){connected=false;return}const v=item.values[key],x=20+i/Math.max(1,history.length-1)*1060,y=190-(v-lo)/span*150;connected?ctx.lineTo(x,y):ctx.moveTo(x,y);connected=true});ctx.stroke();ctx.fillStyle='#b8c8de';ctx.fillText(`${key} min=${lo.toFixed(4)} max=${hi.toFixed(4)} · ${values.length} 有效样本`,20,18);
}
$('channel').onchange=draw;
$('download').onclick=async()=>{const values=await(await fetch('/api/window')).json();const u=URL.createObjectURL(new Blob([JSON.stringify(values,null,2)],{type:'application/json'}));const a=document.createElement('a');a.href=u;a.download='decoded-telemetry-window.json';a.click();setTimeout(()=>URL.revokeObjectURL(u),1000)};
update();setInterval(update,500);
