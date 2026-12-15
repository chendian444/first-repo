import { spawn } from 'node:child_process'
import { mkdir } from 'node:fs/promises'
import path from 'node:path'
import { setTimeout as delay } from 'node:timers/promises'
import { ready } from './healthcheck.mjs'
import { runtimeRoles, rolePorts } from './runtime-config.mjs'

const children = []
let stopping = false
async function stop(code = 0) {
  if (stopping) return
  stopping = true
  const running = children.filter(child => child.exitCode === null && child.signalCode === null)
  const exited = running.map(child => new Promise(resolve => child.once('exit', resolve)))
  for (const child of running) child.kill('SIGTERM')
  const timer = setTimeout(() => { for (const child of running) if (child.exitCode === null && child.signalCode === null) child.kill('SIGKILL') }, 18000)
  timer.unref()
  await Promise.allSettled(exited)
  clearTimeout(timer)
  process.exit(code)
}
process.on('SIGTERM', () => { void stop() })
process.on('SIGINT', () => { void stop() })

function start(command, args, options) {
  const child = spawn(command, args, { stdio: 'inherit', ...options })
  children.push(child)
  child.on('error', error => { console.error(error); void stop(1) })
  child.on('exit', (code, signal) => {
    if (!stopping) { console.error(`Service exited: ${command}, code=${code}, signal=${signal}`); void stop(1) }
  })
  return child
}
async function waitReady(port, child, seconds) {
  const started = performance.now()
  const deadline = started + seconds * 1000
  let lastError, nextReport = started + 15000
  while (performance.now() < deadline) {
    if (stopping || child.exitCode !== null || child.signalCode !== null) throw Error('Service exited during startup')
    try {
      await ready(port)
      console.log('Ready on port %d after %ds', port, Math.ceil((performance.now() - started) / 1000))
      return
    } catch (error) {
      lastError = error
      if (performance.now() >= nextReport) {
        console.log('Waiting for port %d (%ds of %ds): %s', port, Math.floor((performance.now() - started) / 1000), seconds, error.message)
        nextReport = performance.now() + 15000
      }
      await delay(500)
    }
  }
  throw Error(`Service startup timed out on ${port} after ${seconds}s: ${lastError?.message}`)
}

try {
  const roles = runtimeRoles()
  const data = path.resolve(process.env.WHEEL_DATA_DIR || '/data')
  const heap = process.env.WHEEL_JAVA_MAX_HEAP || '768m'
  if (!/^\d+[mMgG]$/.test(heap)) throw Error('WHEEL_JAVA_MAX_HEAP must look like 768m or 1g')
  for (const role of roles) {
    const ports = rolePorts(role)
    const directory = path.join(data, role)
    await mkdir(directory, { recursive: true })
    const backend = start('java', [
      '-Xms64m', `-Xmx${heap}`, '-jar', '/app/runtime/wheel-replay-system.jar',
      '--server.address=127.0.0.1', `--server.port=${ports.api}`, `--wheel.runtime.role=${role}`,
      `--wheel.replay.receive-port=${ports.receive}`, `--wheel.replay.input-port=${ports.input}`,
      `--wheel.capture.dir=${directory}/captures`, `--app.history.dir=${directory}/history`,
      `--wheel.recording.dir=${data}/wheel-recordings`
    ], { cwd: '/app/backend' })
    await waitReady(ports.api, backend, 150)
    const bridge = start('node', ['src/server.mjs'], {
      cwd: '/app/bridge', env: { ...process.env,
        BRIDGE_HOST: '0.0.0.0', BRIDGE_PORT: String(ports.ui), BACKEND_URL: `http://127.0.0.1:${ports.api}`,
        AUTO_START_RECEIVER: 'false', DEFAULT_RECEIVER_PORT: '18081', DEFAULT_RECEIVER_BOOTSTRAP_PORT: String(ports.ui),
        UPLOADS_DIR: `${directory}/uploads`, RECEIVED_DIR: `${directory}/received`
      }
    })
    await waitReady(ports.ui, bridge, 30)
    console.log(`Ready ${role}: http://0.0.0.0:${ports.ui}/${role === 'receiver' ? 'wheel-receiver' : 'wheel'}`)
  }
  console.log('Wheel stack ready. Application records are stored in ' + data)
} catch (error) {
  console.error(error)
  await stop(1)
}
