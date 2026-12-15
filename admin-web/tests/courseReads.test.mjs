import test from 'node:test'
import assert from 'node:assert/strict'
import request, { courseRead } from '../src/api/request.js'

test('course reads share three slots, cancel queued work and leave writes independent', async (t) => {
  const calls = []
  const release = []
  t.mock.method(globalThis, 'fetch', async (url, { method }) => {
    calls.push(url)
    if (method === 'GET') await new Promise(resolve => release.push(resolve))
    return Response.json({ code: 200 })
  })
  const controller = new AbortController()
  const reads = [1, 2, 3, 4].map(id => courseRead({ url: '/' + id }))
  const cancelled = courseRead({ url: '/old', signal: controller.signal })
  controller.abort()
  await assert.rejects(cancelled, { name: 'AbortError' })
  await request({ url: '/save', method: 'post' })
  assert.deepEqual(calls, ['/api/1', '/api/2', '/api/3', '/api/save'])
  release.shift()()
  await reads[0]
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(calls.at(-1), '/api/4')
  release.forEach(done => done())
  await Promise.all(reads)
  assert.equal(calls.length, 5)
})
