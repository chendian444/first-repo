import {test} from 'node:test'
import assert from 'node:assert/strict'
import dgram from 'node:dgram'
import {readFile} from 'node:fs/promises'
import {startStatusRelay} from './forward-status.mjs'
const receiver=async()=>{const s=dgram.createSocket('udp4');await new Promise(resolve=>s.bind(0,'127.0.0.1',resolve));return s}
const next=s=>new Promise((resolve,reject)=>{const timer=setTimeout(()=>reject(Error('UDP receive timeout')),2000);s.once('message',bytes=>{clearTimeout(timer);resolve(bytes)})})
const send=(s,b,p)=>new Promise((resolve,reject)=>s.send(b,p,'127.0.0.1',e=>e?reject(e):resolve()))
const close=s=>new Promise(resolve=>s.close(resolve))
test('one original packet reaches both targets byte for byte, preserving whitespace and signed zero',async()=>{
 const a=await receiver(),b=await receiver(),tx=dgram.createSocket('udp4')
 const relay=await startStatusRelay({host:'127.0.0.1',port:0,targets:[{host:'127.0.0.1',port:a.address().port},{host:'127.0.0.1',port:b.address().port}],print:null})
 try{
  const line=(await readFile(new URL('../backend/src/test/resources/final21/cubli_raw_20261210_222513.jsonl',import.meta.url),'utf8')).split(/\r?\n/)[0]
  const original=Buffer.from(JSON.parse(line).payload+'\r\n'),pa=next(a),pb=next(b);await send(tx,original,relay.port)
  assert.deepEqual(await pa,original);assert.deepEqual(await pb,original);assert.equal(relay.stats.forwarded,1);assert.equal(relay.stats.errors,0)
 }finally{await relay.close();await close(a);await close(b);await close(tx)}
})
test('only status JSON is forwarded and packets over 8192 bytes are filtered',async()=>{
 const a=await receiver(),tx=dgram.createSocket('udp4'),relay=await startStatusRelay({host:'127.0.0.1',port:0,targets:[{host:'127.0.0.1',port:a.address().port}],print:null})
 try{for(const text of ['{"type":"rc"}','not-json','{"type":"pong"}'])await send(tx,Buffer.from(text),relay.port);await send(tx,Buffer.alloc(8193),relay.port);const message=next(a);await send(tx,Buffer.from('{"type":"status"}'),relay.port);assert.equal((await message).toString(),'{"type":"status"}');assert.equal(relay.stats.filtered,4);assert.equal(relay.stats.forwarded,1)}finally{await relay.close();await close(a);await close(tx)}
})
test('occupied UDP port reports the listener conflict',async()=>{
 const occupied=await receiver();try{await assert.rejects(startStatusRelay({host:'127.0.0.1',port:occupied.address().port,print:null}),/8008若已由测控终端占用/)}finally{await close(occupied)}
})
