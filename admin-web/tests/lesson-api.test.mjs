import test from 'node:test'
import assert from 'node:assert/strict'
import { askLesson, locationOf, verifyLessonSources } from '../src/api/lesson.js'

const source = {
  courseId: 2, materialId: '50000000-eaa5-4621-8e04-fc6a2e983de8', version: 4,
  chunkId: 'fee2b352-c909-430d-b129-83fcd659ae80', filename: '测试.pptx', slideNumber: 8,
  text: '📘要点：等价类划分将输入域分组。每组选择代表值。',
}
const quote = '等价类划分将输入域分组。'
const claim = {
  text: '第一步是将输入域分组。', citationNumber: 1, chunkId: source.chunkId,
  quote, quoteStart: source.text.indexOf(quote), quoteEnd: source.text.indexOf(quote) + quote.length,
}
const result = { status: 'generated', claims: [claim], citations: [source], evidence: [{ source }], answer: '禁止直接展示的整段回答' }
const base = '/api/campusai/courses/2/rag'

function mock(t, data) {
  const calls = []
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push({ url, ...options })
    return Response.json({ code: 200, data })
  })
  return calls
}

test('teacher asks only the course question, and receives a verified claim with a UTF-16 quote', async t => {
  const calls = mock(t, result)
  const controller = new AbortController()
  const output = await askLesson('teacher', '2', ' 等价类划分的第一步是什么？ ', controller.signal)
  assert.deepEqual(output, { mode: 'ai', reason: '', points: [{ text: claim.text, quote, source }] })
  assert.equal(calls.length, 1)
  assert.equal(calls[0].url, base + '/ask')
  assert.equal(calls[0].method, 'POST')
  assert.equal(calls[0].headers.Authorization, 'Bearer teacher')
  assert.deepEqual(JSON.parse(calls[0].body), { question: '等价类划分的第一步是什么？' })
  controller.abort()
  assert.ok(calls[0].signal.aborted)
})

test('rejects invalid scope, credentials and questions before sending any data', async t => {
  const calls = mock(t, result)
  await assert.rejects(askLesson('teacher', 'all', '怎么分组'), { code: 400 })
  await assert.rejects(askLesson('', 2, '怎么分组'), { code: 401 })
  for (const input of [null, {}, ' \n ', '问'.repeat(501)]) {
    await assert.rejects(askLesson('teacher', 2, input), { code: 400 })
  }
  assert.equal(calls.length, 0)
})

test('invalid claim discards all AI content and only returns verified course excerpts', async t => {
  const reply = { ...result }
  mock(t, reply)
  for (const wrong of [{ citationNumber: 2 }, { chunkId: source.materialId }, { quoteStart: 1 },
    { quoteEnd: 99 }, { quote: '名词随便替换' }, { quote: '并未出现在原文', quoteStart: -1, quoteEnd: 6 }]) {
    reply.claims = [claim, { ...claim, ...wrong }]
    const output = await askLesson('teacher', 2, '怎么分组')
    assert.equal(output.mode, 'source')
    assert.match(output.reason, /引用/)
    assert.deepEqual(output.points, [{ text: source.text, quote: source.text, source }])
  }
  reply.claims = [claim]
  reply.citations = [{ ...source, courseId: 99 }]
  assert.equal((await askLesson('teacher', 2, '怎么分组')).mode, 'source')
  reply.evidence = [{ source: reply.citations[0] }]
  await assert.rejects(askLesson('teacher', 2, '怎么分组'), { code: 502 })
})

test('timeout, insufficient evidence, withdrawn and unexpected responses stay distinct', async t => {
  const reply = { ...result, status: 'retrieval_only', reason: 'timeout' }
  mock(t, reply)
  const excerpts = await askLesson('teacher', 2, '怎么分组')
  assert.equal(excerpts.mode, 'source')
  assert.match(excerpts.reason, /超时/)
  assert.equal(excerpts.points[0].text, source.text)
  reply.status = 'no_evidence'
  const missing = await askLesson('teacher', 2, '怎么分组')
  assert.equal(missing.mode, 'empty')
  assert.deepEqual(missing.points, [])
  reply.status = 'sources_changed'
  await assert.rejects(askLesson('teacher', 2, '怎么分组'), { code: 409 })
  reply.status = 'personal_memory'
  await assert.rejects(askLesson('teacher', 2, '怎么分组'), { code: 502 })
})

test('revalidate once per chunk, reject mixed courses and conflicting copies before fetching', async t => {
  const calls = mock(t, source)
  await verifyLessonSources('teacher', '2', [source, { ...source }])
  assert.equal(calls[0].url, base + '/sources/' + source.chunkId)
  assert.equal(calls[0].method, 'GET')
  assert.equal(calls[0].headers.Authorization, 'Bearer teacher')
  for (const items of [[], [{ ...source, courseId: 3 }], [source, { ...source, version: 2 }], [{ ...source, chunkId: '../qa' }]]) {
    await assert.rejects(verifyLessonSources('teacher', 2, items), { code: 409 })
  }
  assert.equal(calls.length, 1)
})

test('revalidation rejects changed source, version, text and location, and propagates access errors', async t => {
  let payload
  t.mock.method(globalThis, 'fetch', async () => Response.json(payload))
  for (const changed of [{ materialId: source.chunkId }, { chunkId: source.materialId }, { courseId: 4 },
    { version: 5 }, { text: '同版本的正文发生变化' }, { slideNumber: 10 }]) {
    payload = { code: 200, data: { ...source, ...changed } }
    await assert.rejects(verifyLessonSources('teacher', 2, [source]), { code: 409 })
  }
  for (const code of [401, 403, 404]) {
    payload = { code, msg: '无法访问' }
    await assert.rejects(verifyLessonSources('teacher', 2, [source]), { code })
  }
})

test('citation labels preserve the real material coordinate system', () => {
  assert.equal(locationOf(source), '测试.pptx · 版本 4 · 第 8 张幻灯片')
  const pdf = { filename: '讲义.pdf', version: 2, pageNumber: 6 }
  assert.equal(locationOf(pdf), '讲义.pdf · 版本 2 · 第 6 页')
  const rows = { filename: '课后.txt', version: 1, paragraphStart: 8, paragraphEnd: 10 }
  assert.equal(locationOf(rows), '课后.txt · 版本 1 · 第 8–10 行')
  assert.equal(locationOf({ ...rows, filename: '笔记.docx' }), '笔记.docx · 版本 1 · 第 8–10 段')
  assert.equal(locationOf({ filename: '表.xlsx', version: 1, sheetName: '示例', cellRange: 'A1:B2' }),
    '表.xlsx · 版本 1 · 工作表「示例」 · A1:B2')
})
