import test from 'node:test'
import assert from 'node:assert/strict'
import { describeLocation, generateWeekly } from '../src/api/weekly.js'

test('weekly topics require one course, a session and the minimum group size', async t => {
  const requests = []
  t.mock.method(globalThis, 'fetch', async url => {
    requests.push(url)
    return Response.json({ code: 200, data: { minPeople: 3, topics: [{ title: '隔离级别', people: 2 }] } })
  })
  await assert.rejects(generateWeekly('demo', 'all'), /请选择一门/)
  await assert.rejects(generateWeekly('', 12), { code: 401 })
  await assert.rejects(generateWeekly('demo', 12), { code: 502 })
  assert.deepEqual(requests, ['/api/campusai/courses/12/rag/teaching-weekly'])
})

test('weekly report submits no identity fields or questions and supports cancellation', async t => {
  const controller = new AbortController()
  const report = { minPeople: 3, topics: [] }
  const calls = []
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push({ url, ...options })
    return Response.json({ code: 200, data: report })
  })
  assert.deepEqual(await generateWeekly('demo', '5', controller.signal), report)
  assert.equal(calls.length, 1)
  assert.equal(calls[0].url, '/api/campusai/courses/5/rag/teaching-weekly')
  assert.equal(calls[0].method, 'POST')
  assert.equal(calls[0].body, '{}')
  assert.equal(calls[0].headers.Authorization, 'Bearer demo')
  controller.abort()
  assert.equal(calls[0].signal.aborted, true)
})

test('weekly report keeps the material version and handles no candidate', () => {
  assert.match(describeLocation(null), /未定位/)
  assert.equal(describeLocation({ filename: 'chapter.pdf', version: 4, page: 2 }), 'chapter.pdf · 版本 4 · 第 2 页')
  assert.match(describeLocation({ filename: '课.txt', version: 2, paragraph: 3, paragraphEnd: 7 }), /第 3–7 行/)
  assert.match(describeLocation({ filename: '试验.xlsx', version: 1, sheet: '数据', cellRange: 'B3:C8' }), /数据」 · B3:C8/)
})
