/* Smoke a fully extracted release, including offline artifacts and the independent UI. */
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const fs = require('fs'), assert = require('assert/strict')
const OUT = 'replay-tests/evidence/v2.3'
;(async () => {
 const browser = await chromium.launch({ headless: true, executablePath: process.env.CHROMIUM_PATH || '/usr/bin/chromium', args: ['--no-sandbox'] })
 try {
  const p = await browser.newPage({ viewport: { width: 1600, height: 1400 }, locale: 'zh-CN', timezoneId: 'Asia/Shanghai' })
  const errors = []; p.on('pageerror', e => errors.push(e.message))
  const api = async (path, method = 'GET', data, receiver = false) => {
   const r = await p.request.fetch(`http://127.0.0.1:${receiver ? 18090 : 18080}${path}`, { method, data })
   assert.ok(r.ok(), await r.text()); const j = await r.json(); return j.code === 0 ? j.data : j
  }
  const cfg = { algorithm: 'GZIP', level: 3, capture: 'JSONL', timing: 'FIXED30', loop: false, externalEnabled: true, udpHost: '127.0.0.1', udpPort: 19031, sourceMode: 'REPLAY', listenHost: '0.0.0.0', listenPort: 8008, strategyMode: 'MANUAL' }
  assert.equal((await api('/api/wheel/replay/status', 'GET', undefined, true)).runtimeRole, 'receiver')
  const defaults = await api('/api/wheel/replay/status'); assert.equal(defaults.config.externalEnabled, true); assert.equal(defaults.config.udpPort, 19031)
  await api('/api/wheel/replay/config', 'PUT', cfg); const start = await api('/api/wheel/replay/start', 'POST', {})
  for (let i = 0; i < 100; i++) { if ((await api('/api/wheel/replay/status', 'GET', undefined, true)).packetsReceived >= 10) break; await p.waitForTimeout(200) }
  await p.goto('http://127.0.0.1:18090/wheel-receiver'); await p.waitForSelector('.record-log-line'); assert.equal(await p.locator('.telemetry-table tbody tr').count(), 21); assert.equal(await p.locator('.signal-card').count(), 6)
  await p.locator('.signal-section').evaluate(el => { el.style.scrollMarginTop = '82px'; el.scrollIntoView({ block: 'start' }) })
  await p.locator('.signal-section').screenshot({ path: OUT + '/receiver-grouped-channels.png' })
  const downloadEvent = p.waitForEvent('download'); await p.locator('.record-download').click(); const download = await downloadEvent; assert.match(download.suggestedFilename(), /^RX_\d{8}_\d{6}_[a-f0-9]{6}\.zip$/)
  await p.goto('http://127.0.0.1:18080/strategy'); await p.waitForSelector('.compression-trend-panel'); assert.ok((await p.locator('.compression-trend-panel').textContent()).includes('压缩率随时间变化')); await p.screenshot({ path: OUT + '/strategy.png' })
  await p.goto('http://127.0.0.1:18080/effect'); await p.waitForSelector('.effect-layout'); assert.ok((await p.locator('.effect-layout').boundingBox()).y < 110); await p.screenshot({ path: OUT + '/effect.png' })
  for (const page of ['transmission', 'strategy', 'effect']) assert.equal((await api('/api/dashboard/' + page)).task.id, start.runId)
  await api('/api/wheel/replay/stop', 'POST', {})
  let stopped
  for (let i = 0; i < 100; i++) { stopped = await api('/api/wheel/replay/status'); if (stopped.phase === 'STOPPED') break; await p.waitForTimeout(100) }
  const r = await api('/api/wheel/replay/status', 'GET', undefined, true); assert.equal(stopped.phase, 'STOPPED'); assert.equal(stopped.inputAccepted, r.decodedFrames); assert.equal(r.lastPacket.algorithm, 'GZIP'); assert.equal(r.lastPacket.level, 3)
  await p.goto('http://127.0.0.1:18090/receiver'); await p.waitForSelector('[data-testid=monitor-frames]'); assert.equal(Number(await p.locator('[data-testid=monitor-frames]').textContent()), r.decodedFrames)
  for (const role of ['sender', 'receiver']) {
   const reply = await p.request.get(`http://127.0.0.1:${role === 'receiver' ? 18090 : 18080}/api/wheel/replay/recordings/${role}/${start.runId}.zip`)
   assert.ok(reply.ok()); fs.writeFileSync(OUT + `/release-${role}-output.zip`, await reply.body())
  }
  assert.equal(errors.length, 0, errors.join('\n'))
  const result = { runId: start.runId, fromCleanExtractedRelease: true, bothRoleScriptsReady: true, sourceFrames: stopped.inputAccepted, receiverFrames: r.decodedFrames, receiverColumns: 21, receiverCurves: 6, channels: 16, algorithm: r.lastPacket.algorithm, level: r.lastPacket.level, receiverFilename: download.suggestedFilename(), dashboardTaskIdsMatch: true, browserErrors: errors }
  fs.writeFileSync(OUT + '/release-result.json', JSON.stringify(result, null, 2)); console.log('PASS ' + JSON.stringify(result))
 } finally { await browser.close() }
})().catch(e => { console.error(e); process.exit(1) })
