import assert from 'node:assert/strict'
import { beforeEach, test } from 'node:test'
import {
  gradeRecall, loadQuizMistake, mistakeCauses, quizMistakeIds, quizMistakeStats,
  removeQuizMistake, saveQuizAttempts, setQuizCause
} from '../src/api/quiz-mistakes.js'
import { studySource } from '../src/api/study.js'
import { joinDemoCourse } from '../src/api/workspace.js'
import { setToken } from '../src/utils/auth.js'

const course = { id: 5 }
const source = {
  courseId: 5, materialId: 'ppt', chunkId: 'chunk', version: 3,
  filename: '敏捷实践.pptx', slideNumber: 4, text: '迭代结束后回顾。下一次迭代的目标…'
}
const question = {
  prompt: '迭代结束后应进行什么？', options: ['回顾', '冻结需求'], correct: 0,
  explanation: '回顾有助于持续改进。', source, quote: '迭代结束后回顾。'
}
const student = { mode: 'live', token: 'first', owner: 'student:7' }
const demo = { mode: 'demo', owner: 'demo' }
async function demoQuestion() {
  const source = await studySource(demo, course, 'demo-note')
  return {
    prompt: 'TCP 怎样处理可能丢失的数据？', options: ['必要时重传', '直接忽略'], correct: 0,
    explanation: 'TCP 会根据序号与确认判断数据的传递情况。', source, quote: source.text
  }
}
let storage, calls
beforeEach(() => {
  calls = []
  storage = new Map()
  globalThis.uni = {
    getStorageSync: key => storage.get(key),
    setStorageSync: (key, value) => storage.set(key, structuredClone(value)),
    request(options) { calls.push(options) }
  }
  setToken(student.token)
})
function respond(data, code = 200) {
  const request = calls.shift()
  assert.match(request.url, /\/courses\/5\/rag\/sources\/chunk$/)
  request.success({ statusCode: code, data: { code, data } })
}

test('self-test stores only errors locally and rechecks the source before showing prompt and choices', async () => {
  const correct = { ...question, prompt: '另一个问题' }
  saveQuizAttempts(student, course, [correct, question], [0, 1])
  assert.equal(calls.length, 0)
  const ids = quizMistakeIds(student, course)
  assert.equal(ids.length, 1)
  assert.ok(!JSON.stringify([...storage.values()]).includes('下一次迭代的目标'))
  const restored = loadQuizMistake(student, course, ids[0])
  respond(source)
  const item = await restored
  assert.equal(item.prompt, question.prompt)
  assert.equal(item.options[item.selected], '冻结需求')
  assert.equal(item.options[item.correct], '回顾')
  assert.equal(item.source.slideNumber, 4)
  assert.equal(item.explanation, question.explanation)
  assert.equal(item.wrongCount, 1)
  assert.equal(item.cause, '')
  assert.equal(calls.length, 0)
})

test('retries match the whole prompt and source despite shuffled choices; a correct answer removes one item', () => {
  const other = { ...question, source: { ...source, chunkId: 'other' } }
  const retry = { ...question, options: ['冻结需求', '回顾'], correct: 1 }
  saveQuizAttempts(student, course, [other, question], [1, 1])
  const old = quizMistakeIds(student, course)
  saveQuizAttempts(student, course, [retry], [0])
  const updated = quizMistakeIds(student, course)
  assert.equal(updated.length, 2)
  assert.notEqual(updated[0], old[0])
  assert.equal(saveQuizAttempts(student, course, [retry], [1]), 1)
  assert.deepEqual(quizMistakeIds(student, course), [old[1]])
  removeQuizMistake(student, course, old[1])
  assert.deepEqual(quizMistakeIds(student, course), [])
})

test('mistakes stay scoped to the course and owner across re-login and stale sessions cannot write', async () => {
  saveQuizAttempts(student, course, [question], [1])
  assert.deepEqual(quizMistakeIds(student, { id: 6 }), [])
  assert.throws(() => saveQuizAttempts(student, { id: 6 }, [question], [1]), /当前课程/)
  const [id] = quizMistakeIds(student, course)
  const loading = loadQuizMistake(student, course, id)
  setToken('second')
  respond(source)
  await assert.rejects(loading, /登录状态/)
  assert.throws(() => removeQuizMistake(student, course, id), /登录状态/)
  assert.deepEqual(quizMistakeIds({ ...student, token: 'second', owner: 'student:8' }, course), [])
  setToken('third')
  assert.deepEqual(quizMistakeIds({ ...student, token: 'third' }, course), [id])
})

test('demo uses local notes and keeps mistakes separate from live users with the same course id', async () => {
  saveQuizAttempts(student, course, [question], [1])
  const [liveId] = quizMistakeIds(student, course)
  setToken('')
  assert.deepEqual(quizMistakeIds(demo, course), [])
  assert.throws(() => gradeRecall(demo, course, liveId, true), /变更/)
  const q = await demoQuestion()
  saveQuizAttempts(demo, course, [q], [1])
  const [id] = quizMistakeIds(demo, { id: String(course.id) })
  assert.deepEqual(quizMistakeIds(demo, { id: 2 }), [])
  setQuizCause(demo, course, id, '记不清')
  gradeRecall(demo, course, id, false)
  const item = await loadQuizMistake(demo, course, id)
  assert.equal(item.prompt, q.prompt)
  assert.equal(item.source.text, q.quote)
  assert.equal(item.cause, '记不清')
  assert.equal(item.wrongCount, 2)
  setToken(student.token)
  assert.deepEqual(quizMistakeIds(student, course), [liveId])
  assert.throws(() => gradeRecall(student, course, id, true), /变更/)
  removeQuizMistake(student, course, liveId)
  setToken('')
  assert.deepEqual(quizMistakeIds(demo, course), [id])
  assert.equal(saveQuizAttempts(demo, course, [q], [0]), 1)
  assert.deepEqual(quizMistakeIds(demo, course), [])
  assert.equal(calls.length, 0)
})

test('demo checks the current owner and course enrollment before accessing mistakes', () => {
  storage.delete('CampusAI-Token')
  for (const invalid of [{ ...demo, owner: student.owner }, { ...demo, token: student.token }, { mode: 'demo' }]) {
    assert.throws(() => quizMistakeIds(invalid, course), error => error.code === 401)
    assert.throws(() => saveQuizAttempts(invalid, course, [question], [1]), /登录状态/)
  }
  for (const id of [undefined, '', [5], 999, 8]) {
    assert.throws(() => quizMistakeStats(demo, { id }), /课程不存在/)
  }
  assert.equal(storage.size, 0)
  const joined = joinDemoCourse(demo, 'AI2026').course
  assert.deepEqual(quizMistakeIds(demo, joined), [])
  assert.equal(calls.length, 0)
})

test('sign-in invalidates an in-flight demo read and prevents stale demo writes', async () => {
  setToken('')
  const q = await demoQuestion()
  saveQuizAttempts(demo, course, [q], [1])
  const [id] = quizMistakeIds(demo, course)
  const loading = loadQuizMistake(demo, course, id)
  setToken(student.token)
  await assert.rejects(loading, error => error.code === 401)
  assert.throws(() => saveQuizAttempts(demo, course, [q], [0]), /登录状态/)
  assert.throws(() => gradeRecall(demo, course, id, false), /登录状态/)
  assert.throws(() => setQuizCause(demo, course, id, '漏看条件'), /登录状态/)
  assert.throws(() => removeQuizMistake(demo, course, id), /登录状态/)
  assert.deepEqual(quizMistakeIds(student, course), [])
  setToken('')
  assert.deepEqual(quizMistakeIds(demo, course), [id])
  assert.deepEqual(quizMistakeStats(demo, course), { total: 1, repeated: 0, topCause: '', topCount: 0 })
  assert.equal(calls.length, 0)
})

test('inaccessible, replaced and removed items never resolve to cached question text', async () => {
  saveQuizAttempts(student, course, [question], [1])
  const [id] = quizMistakeIds(student, course)
  const denied = loadQuizMistake(student, course, id)
  respond(null, 404)
  await assert.rejects(denied, error => error.code === 404)
  const stale = loadQuizMistake(student, course, id)
  respond({ ...source, version: 4 })
  await assert.rejects(stale, /失效/)
  const changed = loadQuizMistake(student, course, id)
  respond({ ...source, text: '替换了已引用的内容。' })
  await assert.rejects(changed, error => error.code === 409)
  const removed = loadQuizMistake(student, course, id)
  removeQuizMistake(student, course, id)
  respond(source)
  await assert.rejects(removed, /变更/)
})

test('empty picks never persist an error and storage failures are reported', () => {
  assert.throws(() => saveQuizAttempts(student, course, [question], []), /全部/)
  const batch = Array.from({ length: 51 }, (_, i) => ({ ...question, prompt: String(i) }))
  saveQuizAttempts(student, course, batch, batch.map(() => 1))
  assert.equal(quizMistakeIds(student, course).length, 50)
  uni.setStorageSync = () => { throw new Error('quota') }
  assert.throws(() => saveQuizAttempts(student, course, [question], [1]), /可用空间/)
})

test('v1 rows default to one miss and only expose summaries before checking the source', async () => {
  const key = 'CampusAI-QuizMistakes-v1:' + student.owner + ':' + course.id
  const old = { ...question, selected: 1, id: 'old', source: { courseId: 5, materialId: 'ppt', chunkId: 'chunk', version: 3 } }
  storage.set(key, [old, { ...old, id: 'bad', prompt: '另一个问题', wrongCount: -3, cause: '不应展示的内容' }])
  assert.deepEqual(quizMistakeStats(student, course), { total: 2, repeated: 0, topCause: '', topCount: 0 })
  assert.equal(calls.length, 0)
  const restore = loadQuizMistake(student, course, 'old')
  respond(source)
  const item = await restore
  assert.equal(item.wrongCount, 1)
  assert.equal(item.cause, '')
  assert.equal(old.wrongCount, undefined)
})

test('wrong free recall preserves original choices and ordering, correction removes only that question', async () => {
  saveQuizAttempts(student, course, [question, { ...question, prompt: '另一个问题' }], [1, 1])
  const [other, id] = quizMistakeIds(student, course)
  assert.equal(setQuizCause(student, course, id, '概念混淆'), '概念混淆')
  const restore = loadQuizMistake(student, course, id)
  assert.equal(gradeRecall(student, course, id, false), 2)
  respond(source)
  const item = await restore
  assert.equal(item.wrongCount, 2)
  assert.equal(item.cause, '概念混淆')
  assert.equal(item.prompt, question.prompt)
  assert.deepEqual(item.options, question.options)
  assert.equal(item.selected, 1)
  assert.equal(item.correct, 0)
  assert.deepEqual(quizMistakeIds(student, course), [other, id])
  assert.deepEqual(quizMistakeStats(student, course), { total: 2, repeated: 1, topCause: '概念混淆', topCount: 1 })
  assert.equal(gradeRecall(student, course, id, true), 0)
  assert.deepEqual(quizMistakeIds(student, course), [other])
  assert.deepEqual(quizMistakeStats(student, course), { total: 1, repeated: 0, topCause: '', topCount: 0 })
  assert.throws(() => gradeRecall(student, course, id, false), /变更/)
  assert.throws(() => setQuizCause(student, course, id, ''), /变更/)
})

test('another miss carries the cause and miss count across shuffles but invalidates stale controls', async () => {
  saveQuizAttempts(student, course, [question], [1])
  const [id] = quizMistakeIds(student, course)
  setQuizCause(student, course, id, '审题失误')
  gradeRecall(student, course, id, false)
  const shuffled = { ...question, options: ['冻结需求', '回顾'], correct: 1 }
  saveQuizAttempts(student, course, [shuffled], [0])
  const [newId] = quizMistakeIds(student, course)
  assert.notEqual(newId, id)
  assert.throws(() => gradeRecall(student, course, id, true), /变更/)
  assert.throws(() => setQuizCause(student, course, id, '记不清'), /变更/)
  const restore = loadQuizMistake(student, course, newId)
  respond(source)
  const item = await restore
  assert.equal(item.wrongCount, 3)
  assert.equal(item.cause, '审题失误')
  assert.equal(item.selected, 0)
  assert.equal(item.correct, 1)
  assert.equal(saveQuizAttempts(student, course, [shuffled], [1]), 1)
  assert.deepEqual(quizMistakeStats(student, course), { total: 0, repeated: 0, topCause: '', topCount: 0 })
})

test('repeated-only filtering preserves book order and excludes corrected or single-miss questions', () => {
  saveQuizAttempts(student, course, ['甲', '乙', '丙'].map(prompt => ({ ...question, prompt })), [1, 1, 1])
  const [a, b, c] = quizMistakeIds(student, course)
  const repeated = () => quizMistakeIds(student, course, { repeatedOnly: true })
  assert.deepEqual(repeated(), [])
  gradeRecall(student, course, c, false)
  gradeRecall(student, course, a, false)
  assert.deepEqual(repeated(), [a, c])
  assert.deepEqual(quizMistakeIds(student, course, { repeatedOnly: false }), [a, b, c])
  gradeRecall(student, course, a, true)
  assert.deepEqual(repeated(), [c])
  assert.deepEqual(quizMistakeIds(student, course), [b, c])
  assert.equal(calls.length, 0)
})

test('cause totals count outstanding questions, not attempts, with deterministic ties and clearing', () => {
  assert.deepEqual(mistakeCauses, ['概念混淆', '漏看条件', '记不清', '审题失误'])
  saveQuizAttempts(student, course, ['甲', '乙', '丙'].map(prompt => ({ ...question, prompt })), [1, 1, 1])
  const [a, b, c] = quizMistakeIds(student, course)
  setQuizCause(student, course, a, '漏看条件')
  setQuizCause(student, course, b, '记不清')
  setQuizCause(student, course, c, '记不清')
  gradeRecall(student, course, a, false)
  gradeRecall(student, course, a, false)
  assert.deepEqual(quizMistakeStats(student, course), { total: 3, repeated: 1, topCause: '记不清', topCount: 2 })
  setQuizCause(student, course, c, '')
  assert.deepEqual(quizMistakeStats(student, course), { total: 3, repeated: 1, topCause: '漏看条件', topCount: 1 })
  assert.equal(calls.length, 0)
})

test('invalid inputs, obsolete sessions and quota errors cannot change outcomes or store free text', () => {
  saveQuizAttempts(student, course, [question], [1])
  const [id] = quizMistakeIds(student, course)
  const before = structuredClone(storage)
  for (const bad of ['true', 'false', '随意填写的内容', null, 1, undefined]) {
    assert.throws(() => gradeRecall(student, course, id, bad), /核对/)
    assert.throws(() => setQuizCause(student, course, id, bad), /错因/)
  }
  assert.throws(() => gradeRecall(student, { id: 6 }, id, true), /变更/)
  assert.throws(() => setQuizCause({ ...student, owner: 'student:8' }, course, id, '概念混淆'), /变更/)
  uni.setStorageSync = () => { throw new Error('quota') }
  assert.throws(() => gradeRecall(student, course, id, false), /可用空间/)
  assert.throws(() => setQuizCause(student, course, id, '概念混淆'), /可用空间/)
  assert.deepEqual(storage, before)
  uni.setStorageSync = (key, value) => storage.set(key, structuredClone(value))
  setToken('new')
  assert.throws(() => quizMistakeStats(student, course), /登录状态/)
  assert.throws(() => gradeRecall(student, course, id, true), /登录状态/)
  assert.throws(() => setQuizCause(student, course, id, ''), /登录状态/)
})
