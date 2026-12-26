import assert from 'node:assert/strict'
import { beforeEach, test } from 'node:test'
import { studyAnswer, studyCapabilities } from '../src/api/study.js'
import { outlineRows, planOptions, requestReview, reviewNoteDraft, saveReviewNotes, scoreQuiz } from '../src/api/review.js'
import { getWorkspace } from '../src/api/workspace.js'
import { setToken } from '../src/utils/auth.js'

const course = { id: 5, name: '软件工程' }
const source = { courseId: 5, version: 3, filename: '敏捷实践.pptx', slideNumber: 4, chunkId: 'chunk', materialId: 'ppt' }
const note = { title: '迭代', summary: '迭代后回顾', quote: '回顾', source }
const draft = { status: 'extractive', title: '敏捷实践', notes: [note, note] }
const question = { prompt: '哪项是敏捷实践？', options: ['站会', '冻结需求'], correct: 0, explanation: '站会', source }
let responses, calls, session

beforeEach(context => {
  const memory = new Map()
  calls = []
  responses = []
  session = { mode: 'live', token: context.name, owner: 'student:7' }
  globalThis.uni = {
    getStorageSync: key => memory.get(key),
    setStorageSync: (key, value) => memory.set(key, value),
    request(options) {
      calls.push(options)
      assert.ok(responses.length, 'unexpected request ' + options.url)
      const { code = 200, data } = responses.shift()
      options.success({ statusCode: code, data: { code, data } })
    }
  }
  setToken(session.token)
})

test('follow-ups send only the chosen question id and reuse course capabilities', async () => {
  responses.push({ data: { studyTools: true, answerTimeoutSeconds: 30 } }, { data: { answer: '回答' } })
  assert.equal((await studyCapabilities(session, course.id)).studyTools, true)
  await studyAnswer(session, course, '具体呢？', 'req-2', 'parent-1')
  assert.equal(calls.length, 2)
  assert.equal(calls[1].timeout, 30000)
  assert.deepEqual(calls[1].data, { question: '具体呢？', requestId: 'req-2', parentQuestionId: 'parent-1' })
  responses.push({ data: { answerTimeoutSeconds: 56 } })
  await assert.rejects(studyAnswer(session, { id: 6 }, '具体呢？', 'req-3', 'parent-1'), /不支持追问/)
  assert.equal(calls.length, 3)
  assert.equal((await studyCapabilities({ mode: 'demo' }, 5)).studyTools, false)
})

test('review requests preserve scope, validate citations and propagate conflicts', async () => {
  const body = { chapterId: 2, materialId: 'ppt' }
  responses.push({ data: { status: 'extractive', topics: [note], partial: true } })
  const outline = await requestReview(session, course, 'outline', body)
  assert.equal(outline.partial, true)
  assert.equal(calls[0].method, 'POST')
  assert.match(calls[0].url, /\/courses\/5\/rag\/study\/outline$/)
  assert.deepEqual(calls[0].data, body)
  responses.push({ data: draft }, { code: 409 }, { data: { status: 'no_evidence', topics: [] } })
  await assert.rejects(requestReview(session, { id: 4 }, 'notes', { questionId: 'q' }), /格式/)
  await assert.rejects(requestReview(session, course, 'notes', { questionId: 'q' }), e => e.code === 409)
  assert.equal((await requestReview(session, course, 'outline', {})).status, 'no_evidence')
  await assert.rejects(requestReview(session, course, '../ask', {}), /不可用/)
  setToken('other')
  await assert.rejects(requestReview(session, course, 'outline', {}), /登录状态/)
  assert.equal(calls.length, 4)
})

test('outline groups interleaved topics by chapter then falls back to material names', () => {
  const chapter = { ...note, chapterTitle: '第一章' }
  const rows = outlineRows([chapter, note, { ...chapter, title: '冲刺' }, { ...note, chapterTitle: ' ' }])
  assert.deepEqual(rows.map(row => row.group), ['第一章', '', '敏捷实践.pptx', ''])
  assert.equal(rows[1].title, '冲刺')
})

test('notes share one chapter layout, keep the original evidence and use readable headings', () => {
  const topics = [
    { ...note, title: '其中 1 和 14', summary: '1 和 14 应被接受，错误输入不得写入。' },
    { ...note, title: '测试', summary: '测试用例应记录输入和预期结果。' }
  ]
  const data = { status: 'generated', partial: true, topics }
  const merged = reviewNoteDraft(data, '测试设计')
  assert.equal(merged.title, '测试设计 · 复习笔记')
  assert.equal(merged.partial, true)
  assert.deepEqual(merged.notes.map(n => n.title), ['1 和 14 应被接受', '测试用例'])
  assert.equal(merged.notes[0].group, source.filename)
  assert.equal(merged.notes[1].group, '')
  assert.equal(merged.notes[0].quote, note.quote)
  assert.equal(merged.notes[0].summary, topics[0].summary)
  assert.equal(topics[0].title, '其中 1 和 14')
  assert.equal(reviewNoteDraft(draft, '测试设计').title, draft.title)
})

test('notes recheck each source once and never save stale or cancelled drafts', async () => {
  responses.push({ data: { ...source, version: 4 } }, { data: source }, { data: source })
  await assert.rejects(saveReviewNotes(session, course, draft, () => true), /引用已失效/)
  await saveReviewNotes(session, course, draft, () => false)
  assert.equal(getWorkspace(session).library.length, 0)
  const saved = await saveReviewNotes(session, course, draft, () => true)
  assert.equal(calls.length, 3)
  assert.equal(getWorkspace(session).library.length, 1)
  assert.equal(saved.courseId, '5')
  assert.match(saved.text, /敏捷实践.pptx · 第 4 张幻灯片 · 版本 3/)
  assert.equal(getWorkspace({ ...session, owner: 'student:8' }).library.length, 0)
})

test('quiz scoring distinguishes unanswered, index zero, and zero correct without submitting grades', async () => {
  responses.push({ data: { status: 'generated', questions: [question, { ...question, correct: 1 }] } })
  const { questions } = await requestReview(session, course, 'quiz', {})
  assert.equal(scoreQuiz(questions, [0]), null)
  assert.equal(scoreQuiz(questions, [0, 2]), null)
  assert.equal(scoreQuiz(questions, [0, 1]), 2)
  assert.equal(scoreQuiz(questions, [1, 0]), 0)
  assert.equal(calls.length, 1)
  responses.push({ data: { status: 'generated', questions: [{ ...question, correct: -1 }] } })
  await assert.rejects(requestReview(session, course, 'quiz', {}), /格式/)
})

test('plan limits and mistake records allow a non-AI explanation with no available source', async () => {
  assert.deepEqual(planOptions('14', '240', '  复习  '), { days: 14, minutesPerDay: 240, goal: '复习' })
  assert.deepEqual(planOptions(1, 10, ' '), { days: 1, minutesPerDay: 10 })
  for (const args of [[0, 10], [1.5, 20], [15, 60], [1, 9], [1, 241], [1, 30, 'a'.repeat(101)]]) {
    assert.throws(() => planOptions(...args))
  }
  responses.push(
    { data: { status: 'personalized', days: [{ day: 1, tasks: [{ title: '复习', minutes: 10 }] }] } },
    { data: { status: 'personalized', items: [{ key: 'a', prompt: '问题' }] } },
    { data: { status: 'no_evidence', prompt: '问题', analysis: '题目自带解析' } }
  )
  await requestReview(session, course, 'plan', planOptions(1, 10))
  const { items } = await requestReview(session, course, 'mistakes', {})
  const detail = await requestReview(session, course, 'mistake', { key: items[0].key })
  assert.equal(detail.analysis, '题目自带解析')
  assert.deepEqual(calls[2].data, { key: 'a' })
})
