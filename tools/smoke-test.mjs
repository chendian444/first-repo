// Run after starting both services. Uses newly generated samples, never historical captures.
import assert from 'node:assert/strict'
import dgram from 'node:dgram'
import { setTimeout as delay } from 'node:timers/promises'

const sender = process.env.WHEEL_SMOKE_SENDER_URL || 'http://127.0.0.1:18080'
const receiver = process.env.WHEEL_SMOKE_RECEIVER_URL || 'http://127.0.0.1:18090'
async function api(path, { base = sender, method = 'GET', body } = {}) {
  const form = body instanceof FormData
  const response = await fetch(base + path, {
    method, headers: form ? {} : { 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : form ? body : JSON.stringify(body),
    signal: AbortSignal.timeout(15000)
  })
  const data = await response.json()
  assert.ok(response.ok && (data.code === undefined || data.code === 0), JSON.stringify(data))
  return data.code === 0 ? data.data : data
}
const route = '/api/wheel/replay/'
const state = base => api(route + 'status', { base })
async function waitFinished(phase) {
  for (let i = 0; i < 80; i++) {
    const status = await state(sender)
    assert.notEqual(status.phase, 'FAILED', status.error)
    if (status.phase === phase) return status
    await delay(100)
  }
  throw Error('Timed out waiting for ' + phase)
}
const samples = Array.from({ length: 60 }, (_, i) => ({
  type: 'status', seq: i + 1, up_ms: 1000 + i * 33, age_ms: 0, valid: true,
  gx: i / 10, gy: -i / 10, gz: i / 20,
  rpm1: i, rpm2: -i, rpm3: i / 2,
  iq1: 0.1, iq2: 0.2, iq3: 0.3, vq1: 0.01, vq2: 0.02, vq3: 0.03,
  cmd1: 64, cmd2: -63.5, cmd3: 57.18, vbat: 24.4
}))
const raw = samples.map(sample => JSON.stringify(sample))
async function verify(status, label) {
  const received = await state(receiver)
  assert.equal(status.inputAccepted, samples.length)
  assert.equal(status.decodedFrames, samples.length)
  assert.equal(received.decodedFrames, samples.length)
  assert.equal(status.errors, 0)
  assert.equal(received.errors, 0)
  assert.equal(received.runId, status.runId)
  assert.deepEqual(received.history.map(frame => frame.status), raw.map(text => JSON.parse(text)))
  assert.deepEqual(received.history.map(frame => frame.rawStatusJson), raw)
  for (const page of ['transmission', 'strategy', 'effect']) {
    const dashboard = await api('/api/dashboard/' + page)
    assert.equal(dashboard.task.id, status.runId)
  }
  for (const [base, role] of [[sender, 'sender'], [receiver, 'receiver']]) {
    const response = await fetch(`${base}${route}recordings/${role}/${status.runId}.zip`)
    assert.ok(response.ok)
    const bytes = Buffer.from(await response.arrayBuffer())
    assert.equal(bytes.readUInt32LE(0), 0x04034b50)
  }
  console.log(`PASS ${label}: ${samples.length} frames restored; original text exact; dashboards and downloads available`)
}

try {
  const initial = await state(sender)
  assert.ok(!['RUNNING', 'DRAINING', 'STOPPING'].includes(initial.phase), 'Stop the current task before testing')
  const options = await api(route + 'options')
  assert.ok(options.captureFiles.every(file => !file.builtin))
  if (process.argv.includes('--expect-empty')) {
    assert.equal(options.captureFiles.length, 0)
    assert.equal(initial.config.capture, '')
    for (const base of [sender, receiver]) for (const role of ['sender', 'receiver']) {
      assert.equal((await api(route + 'recordings/' + role, { base })).length, 0)
    }
    console.log('PASS clean startup: no bundled captures, selections or recordings')
  }
  // Live mode must work before any file has been uploaded.
  const config = { ...initial.config, sourceMode: 'LIVE_UDP', listenHost: '0.0.0.0', listenPort: 9010,
    algorithm: 'GZIP', level: 3, externalEnabled: true,
    udpHost: process.env.WHEEL_SMOKE_TARGET_HOST || '127.0.0.1',
    udpPort: Number(process.env.WHEEL_SMOKE_TARGET_PORT || 19031) }
  await api(route + 'config', { method: 'PUT', body: config })
  await api(route + 'start', { method: 'POST', body: {} })
  const socket = dgram.createSocket('udp4')
  try {
    for (const sample of raw) {
      await new Promise((resolve, reject) => socket.send(sample, Number(process.env.WHEEL_SMOKE_INPUT_PORT || 9010),
        process.env.WHEEL_SMOKE_INPUT_HOST || '127.0.0.1', error => error ? reject(error) : resolve()))
      await delay(1000 / 30)
    }
  } finally { socket.close() }
  await delay(100)
  await api(route + 'stop', { method: 'POST', body: {} })
  await verify(await waitFinished('STOPPED'), 'live UDP')

  const form = new FormData()
  form.append('file', new Blob([raw.join('\n') + '\n'], { type: 'application/x-ndjson' }), 'smoke.jsonl')
  const capture = await api(route + 'captures', { method: 'POST', body: form })
  assert.equal(capture.frames, samples.length)
  assert.equal(capture.builtin, false)
  const uploadedConfig = (await state(sender)).config
  await api(route + 'config', { method: 'PUT', body: { ...uploadedConfig, sourceMode: 'REPLAY', capture: capture.id,
    timing: 'FIXED30', loop: false, algorithm: 'DEFLATE', level: 6 } })
  await api(route + 'start', { method: 'POST', body: {} })
  await verify(await waitFinished('COMPLETED'), 'uploaded capture')
} catch (error) {
  try { await api(route + 'stop', { method: 'POST', body: {} }) } catch {}
  console.error(error)
  process.exitCode = 1
}
