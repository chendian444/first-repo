import http from 'node:http'
import { runtimeRoles, rolePorts } from './runtime-config.mjs'

export function ready(port) {
  return new Promise((resolve, reject) => {
    const request = http.get(`http://127.0.0.1:${port}/api/wheel/replay/options`, { timeout: 3000 }, response => {
      let body = ''
      response.setEncoding('utf8')
      response.on('data', chunk => { body += chunk })
      response.on('end', () => {
        try {
          const options = JSON.parse(body)
          if (response.statusCode !== 200 || !Array.isArray(options.captureFiles)) throw Error('Service is not ready')
          resolve()
        } catch (error) { reject(error) }
      })
      response.on('error', reject)
    })
    request.on('timeout', () => request.destroy(Error('Health check timed out')))
    request.on('error', reject)
  })
}

if (process.argv[1]?.endsWith('/healthcheck.mjs')) {
  try {
    await Promise.all(runtimeRoles().flatMap(role => {
      const ports = rolePorts(role)
      return [ready(ports.api), ready(ports.ui)]
    }))
  } catch (error) {
    console.error(error.message)
    process.exitCode = 1
  }
}
