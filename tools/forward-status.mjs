/** Copy received status datagrams byte for byte; does not generate device commands. */
import dgram from 'node:dgram'
import net from 'node:net'
import {pathToFileURL} from 'node:url'

export async function startStatusRelay({host='0.0.0.0',port=8008,targets=[{host:'127.0.0.1',port:9010}],print=console.log}={}) {
  if(!net.isIPv4(host) || !Number.isInteger(port) || port<0 || port>65535 || !targets.length || targets.some(t=>!net.isIPv4(t.host)||!Number.isInteger(t.port)||t.port<1||t.port>65535))throw Error('需要有效IPv4与UDP端口')
  const socket=dgram.createSocket('udp4'),stats={received:0,forwarded:0,deliveries:0,filtered:0,errors:0,lastPeer:''}
  socket.on('message',(bytes,peer)=>{
    stats.received++;stats.lastPeer=`${peer.address}:${peer.port}`
    if(bytes.length>8192){stats.filtered++;return}
    try{if(JSON.parse(bytes.toString('utf8'))?.type!=='status'){stats.filtered++;return}}catch{stats.filtered++;return}
    stats.forwarded++
    for(const target of targets)socket.send(bytes,target.port,target.host,error=>{if(error){stats.errors++;if(print)print(`转发失败 ${target.host}:${target.port} ${error.message}`)}else stats.deliveries++})
  })
  await new Promise((resolve,reject)=>{const failed=e=>{socket.close();reject(Error(`监听UDP ${host}:${port} 失败：${e.message}。8008若已由测控终端占用，请改用终端单向镜像到9010。`))};socket.once('error',failed);socket.bind(port,host,()=>{socket.off('error',failed);resolve()})})
  socket.on('error',error=>{stats.errors++;if(print)print(`UDP错误：${error.message}`)})
  if(print)print(`状态镜像 ${host}:${socket.address().port} -> ${targets.map(t=>`${t.host}:${t.port}`).join(', ')}；Ctrl+C停止`)
  const timer=print?setInterval(()=>print(`收到 ${stats.received} 转发 ${stats.forwarded} 投递 ${stats.deliveries} 过滤 ${stats.filtered} 错误 ${stats.errors} 来源 ${stats.lastPeer||'—'}`),5000):null
  timer?.unref()
  return {port:socket.address().port,stats,close:async()=>{if(timer)clearInterval(timer);await new Promise(resolve=>socket.close(resolve))}}
}
if(process.argv[1] && import.meta.url===pathToFileURL(process.argv[1]).href){
  const args=process.argv.slice(2);let host='0.0.0.0',port=8008,targets=[]
  try{
    for(let i=0;i<args.length;i++){
      if(args[i]==='--host')host=args[++i]
      else if(args[i]==='--port')port=Number(args[++i])
      else if(args[i]==='--to'){const [ip,p]=String(args[++i]).split(':');targets.push({host:ip,port:Number(p)})}
      else throw Error('用法：node tools/forward-status.mjs --host 0.0.0.0 --port 8008 --to 127.0.0.1:9010 [--to 127.0.0.1:8009]')
    }
    const relay=await startStatusRelay({host,port,targets:targets.length?targets:undefined})
    for(const event of ['SIGINT','SIGTERM'])process.once(event,()=>relay.close().then(()=>process.exit(0)))
  }catch(error){console.error(error.message);process.exitCode=1}
}
