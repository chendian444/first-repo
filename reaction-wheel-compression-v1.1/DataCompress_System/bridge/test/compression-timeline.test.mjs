import { test } from 'node:test'
import assert from 'node:assert/strict'
import { compressionTimeline } from '../src/compression-timeline.mjs'
test('compression time curve uses actual completed bytes and elapsed time', () => {
  const task = { chunks: [
    { elapsedMillis: 2100, originalBytes: 200, compressedBytes: 40, algorithm: 'GZIP', level: 3, compressionMillis: 2, modeledTransferMillis: 5, decompressionMillis: 1 },
    { elapsedMillis: 1100, originalBytes: 200, compressedBytes: 200, algorithm: 'NONE', level: 0 }
  ] }
  const points = compressionTimeline(task)
  assert.deepEqual(points.map(p => [p.elapsedMillis, p.ratio]), [[1100,100],[2100,20]])
  assert.equal(points[1].totalMillis,8)
  assert.equal(points[1].algorithm,'GZIP')
  assert.deepEqual(compressionTimeline(null),[])
})

import { IntegrationBridge } from '../src/server.mjs'
test('choosing a file after a stream shows pending file configuration without hiding history', async () => {
  const bridge = new IntegrationBridge()
  const old = { id: 'old-stream', packageKind: 'STREAM', state: 'COMPLETED' }
  bridge.backend = async path => path === '/api/tasks' ? [old] : old
  bridge.currentTaskId = old.id
  bridge.registerStoredPackage({ id: 'upload:new', packageName: 'new.txt', packageKind: 'FILE', storedFiles: [{ absolutePath: '/tmp/new.txt', relativePath: 'new.txt', bytes: 10 }] })
  assert.equal(bridge.config.fileId,'upload:new')
  assert.equal(await bridge.currentTask(),null)
  assert.equal(bridge.hiddenTaskIds.has(old.id),false)
  bridge.currentTaskId=old.id
  assert.equal((await bridge.currentTask()).id,old.id)
})
