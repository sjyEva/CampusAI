import test from 'node:test'
import assert from 'node:assert/strict'
import { describeLocation, generateWeekly } from '../src/api/weekly.js'

test('weekly report requires a single course and enabled study tools', async t => {
  const requests = []
  t.mock.method(globalThis, 'fetch', async url => {
    requests.push(url)
    return Response.json({ code: 200, data: {} })
  })
  await assert.rejects(generateWeekly('demo', 'all'), /请选择一门/)
  await assert.rejects(generateWeekly('demo', 12), /未启用/)
  assert.deepEqual(requests, ['/api/campusai/courses/12/rag/capabilities'])
})

test('weekly report submits no identity fields or questions and supports cancellation', async t => {
  const controller = new AbortController()
  const report = { questions: 3, topics: [] }
  const calls = []
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push({ url, ...options })
    return Response.json({ code: 200, data: calls.length === 1 ? { studyTools: true } : report })
  })
  assert.deepEqual(await generateWeekly('demo', '5', controller.signal), report)
  assert.equal(calls[1].url, '/api/campusai/courses/5/rag/teaching-weekly')
  assert.equal(calls[1].method, 'POST')
  assert.equal(calls[1].body, '{}')
  assert.equal(calls[1].headers.Authorization, 'Bearer demo')
  controller.abort()
  assert.equal(calls[1].signal.aborted, true)
})

test('weekly report keeps the material version and handles no candidate', () => {
  assert.match(describeLocation(null), /未定位/)
  assert.equal(describeLocation({ filename: 'chapter.pdf', version: 4, page: 2 }), 'chapter.pdf · 版本 4 · 第 2 页')
})
