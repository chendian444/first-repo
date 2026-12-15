// Check the receiver UDP port from the Docker host, including the SHA-256 reply path.
import assert from 'node:assert/strict'
import dgram from 'node:dgram'
import { createHash, randomUUID } from 'node:crypto'
import { deflateSync, inflateSync, gunzipSync, crc32 } from 'node:zlib'

const base = process.env.WHEEL_SMOKE_RECEIVER_URL || 'http://127.0.0.1:18090'
async function state() {
  const response = await fetch(base + '/api/wheel/replay/status')
  assert.ok(response.ok)
  return response.json()
}
const previous = await state()
const template = previous.lastPacket
assert.ok(template?.payload, 'Run tools/smoke-test.mjs first')
const bytes = Buffer.from(template.payload, 'base64')
const oldRaw = template.algorithm === 'DEFLATE' ? inflateSync(bytes) : template.algorithm === 'GZIP' ? gunzipSync(bytes) : null
assert.ok(oldRaw, 'This check expects the DEFLATE or GZIP task from the smoke test')
const oldBody = JSON.parse(oldRaw)
const runId = randomUUID()
const frame = { ...oldBody.frames.at(-1), runId, ordinal: 0, loopIndex: 0 }
const raw = Buffer.from(JSON.stringify({ schema: 'cubli.tm.window.v2', runId, frames: [frame] }))
const compressed = deflateSync(raw, { level: 6 })
const sha256 = createHash('sha256').update(raw).digest('hex')
const packet = { ...template, runId, taskId: runId, windowTaskId: runId + '-w0', packetSeq: 0, sampleCount: 1, algorithm: 'DEFLATE', level: 6,
  rawBytes: raw.length, compressedBytes: compressed.length, payload: compressed.toString('base64'),
  crc32: crc32(raw).toString(16).padStart(8, '0'), sha256, endOfStream: true }
const socket = dgram.createSocket('udp4')
try {
  const ack = await new Promise((resolve, reject) => {
    const timeout = setTimeout(() => reject(Error('No UDP reply from published port 19031')), 5000)
    socket.once('error', error => { clearTimeout(timeout); reject(error) })
    socket.once('message', bytes => {
      clearTimeout(timeout)
      try { resolve(JSON.parse(bytes)) } catch (error) { reject(error) }
    })
    socket.send(Buffer.from(JSON.stringify(packet)), 19031, '127.0.0.1', error => {
      if (error) { clearTimeout(timeout); reject(error) }
    })
  })
  assert.equal(ack.type, 'cubli.receipt')
  assert.equal(ack.runId, runId)
  assert.equal(ack.sha256, sha256)
  const received = await state()
  assert.equal(received.runId, runId)
  assert.equal(received.decodedFrames, 1)
  assert.equal(received.errors, 0)
  assert.deepEqual(received.latest.status, frame.status)
  assert.equal(received.latest.rawStatusJson, frame.rawStatusJson)
  console.log('PASS published UDP 19031: host -> container restored a new sample and returned the correct SHA-256 receipt')
} finally { socket.close() }
