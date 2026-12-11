import assert from 'node:assert/strict'
import { beforeEach, test } from 'node:test'
import {
  getPractice, listAttempts, listQuestions, listWrongQuestions, practiceChapterOptions, practiceRecordMatchesChapter, questionDetail,
  saveQuestion, saveQuestionFeedback, submitPractice
} from '../src/api/learning.js'
import { answerStatusLabel, searchCourseMaterials, studyAnswer, studyCourse, studySource } from '../src/api/study.js'
import {
  forgetReadingProgress, getWorkspace, isArchivedTodo, moveTodo, readingProgress, sameReadingMaterial, saveReadingProgress, saveTodo
} from '../src/api/workspace.js'
import { getToken, setToken } from '../src/utils/auth.js'
import { newRequestId } from '../src/utils/files.js'
import request from '../src/utils/request.js'
import { courseFilterOptions, markUsageGuideSeen, needsUsageGuide, queueUsageGuideHomeStep, usageGuideHomeStep } from '../src/utils/study-ui.js'

const demo = { mode: 'demo', owner: 'demo', nickname: '同学' }
const course = { id: 1, courseCode: 'CS101', name: '计算机导论' }
const chapter = { id: 102, title: '课程导论' }
let redirects

beforeEach(() => {
  const storage = new Map()
  redirects = []
  globalThis.uni = {
    getStorageSync: key => structuredClone(storage.get(key)),
    setStorageSync: (key, value) => storage.set(key, structuredClone(value)),
    removeStorageSync: key => storage.delete(key),
    reLaunch: ({ url }) => redirects.push(url)
  }
})

test('chapter practice grades only complete submissions and stores a round once', async () => {
  const practice = await getPractice(demo, course, chapter)
  assert.deepEqual(practice.questions.map(question => question.type), ['single', 'boolean'])
  assert.ok(practice.questions.every(question => !('correct' in question) && !('explanation' in question)))
  assert.equal((await getPractice(demo, course, { id: 999, title: '新建章节' })).questions.length, 0)

  await assert.rejects(submitPractice(demo, course, practice, {}), /完成全部题目/)
  assert.equal((await listAttempts(demo)).length, 0)

  const first = await submitPractice(demo, course, practice, { 'cs-system': 0, 'cs-os': 0 })
  assert.equal(first.score, 50)
  assert.equal(first.correct, 1)
  assert.deepEqual(await submitPractice(demo, course, practice, { 'cs-system': 0, 'cs-os': 1 }), first)
  assert.equal((await listAttempts(demo)).length, 1)
  assert.equal((await listWrongQuestions(demo, course.id))[0].item.id, 'cs-os')

  const retry = await getPractice(demo, course, chapter)
  assert.equal((await submitPractice(demo, course, retry, { 'cs-system': 0, 'cs-os': 1 })).score, 100)
  assert.equal((await listAttempts(demo, course.id)).length, 2)
  assert.deepEqual(await listWrongQuestions(demo), [])
})

test('chapter filters use practice coverage and isolate individual mistakes in older attempts', async () => {
  const fundamentals = { id: 102, title: '第 2 章 · 计算机系统基础' }
  const representation = { id: 103, title: '第 3 章 · 数据表示' }
  const practice = await getPractice(demo, course, null)
  const all = await submitPractice(demo, course, practice, { 'cs-system': 1, 'cs-os': 1, 'cs-byte': 0, 'cs-binary': 0 })
  assert.deepEqual(all.items.find(item => item.id === 'cs-byte').chapterTitles, ['数据表示'])
  const legacy = { ...all, items: all.items.map(({ chapterTitles, ...item }) => item) }
  delete legacy.chapterId
  uni.setStorageSync('CampusAI-Learning-v1:demo:demo:attempts', [legacy])

  assert.deepEqual(practiceChapterOptions([fundamentals, representation], [legacy]).slice(1), [fundamentals, representation])
  assert.deepEqual(practiceChapterOptions([], [legacy]).map(option => option.title), ['全部章节', '课程导论', '数据表示'])
  assert.equal(practiceRecordMatchesChapter(legacy, fundamentals), true)
  assert.equal(practiceRecordMatchesChapter(legacy, representation), true)
  const mistakes = async scope => (await listWrongQuestions(demo, course.id))
    .filter(({ item, attempt }) => practiceRecordMatchesChapter(attempt, scope, item))
    .map(({ item }) => item.id)
  assert.deepEqual(await mistakes(fundamentals), ['cs-system'])
  assert.deepEqual(await mistakes(representation), ['cs-byte'])

  const retry = await getPractice(demo, course, fundamentals)
  const corrected = await submitPractice(demo, course, retry, { 'cs-system': 0, 'cs-os': 1 })
  assert.equal(corrected.chapterId, fundamentals.id)
  assert.equal(practiceRecordMatchesChapter(corrected, { id: '102', title: '计算机系统' }), true)
  assert.equal(practiceRecordMatchesChapter(corrected, representation), false)
  assert.deepEqual(await mistakes(fundamentals), [])
  assert.deepEqual(await mistakes(representation), ['cs-byte'])
})

test('demo history preserves citations and keeps feedback inside its course', async () => {
  const result = {
    status: 'generated', answer: '示例回答',
    sources: [{ chunkId: 'chunk', materialId: 'material', version: 1, text: '原文片段' }]
  }
  const record = saveQuestion(demo, course, '例题', result)
  assert.deepEqual(record.sources, [{ chunkId: 'chunk', materialId: 'material', version: 1 }])
  assert.equal(await saveQuestionFeedback(demo, course.id, record.id, 'helpful'), 'helpful')
  assert.equal(await saveQuestionFeedback(demo, course.id, record.id, 'unhelpful'), 'unhelpful')
  await assert.rejects(saveQuestionFeedback(demo, 2, record.id, 'helpful'), /该问答记录不可用/)
  assert.equal((await listQuestions(demo, '1'))[0].feedback, 'unhelpful')
  assert.equal((await listQuestions(demo, 2)).length, 0)
})

test('live practice sends the issued ID and uses the server grade, history and wrong questions', async () => {
  const live = { mode: 'live', owner: 'student:1', token: 'test-session' }
  setToken(live.token)
  const openRound = { id: 'issued', courseId: '1', chapter, questions: [{ id: 'q1', type: 'single', prompt: '一道题', options: ['a', 'b'] }] }
  const item = { id: 'q1', isCorrect: false }
  const grade = { id: 'issued', score: 0, items: [item] }
  const mistakes = [{ key: '1:q1', item, attempt: grade }]
  const requests = []
  uni.request = options => {
    requests.push(options)
    const url = options.url
    const data = url.endsWith('/practice?chapterId=102') ? openRound
      : url.endsWith('/courses/1/practice-attempts') ? grade
      : url.endsWith('/practice-attempts?courseId=1') ? [grade] : mistakes
    options.success({ statusCode: 200, data: { code: 200, data } })
  }
  const practice = await getPractice(live, course, chapter)
  assert.deepEqual(practice, openRound)
  assert.deepEqual(await submitPractice(live, course, practice, { q1: 0 }), grade)
  assert.deepEqual(await listAttempts(live, 1), [grade])
  assert.deepEqual(await listWrongQuestions(live, 1), mistakes)
  assert.ok(requests.every(call => call.header.Authorization === 'Bearer ' + live.token))
  assert.ok(requests[1].url.endsWith('/courses/1/practice-attempts'))
  assert.equal(requests[1].method, 'POST')
  assert.deepEqual(requests[1].data, { practiceId: 'issued', answers: { q1: 0 } })
  assert.ok(requests[3].url.endsWith('/wrong-questions?courseId=1'))
  assert.deepEqual(await listAttempts(demo), [])

  uni.request = options => options.success({ statusCode: 404, data: { code: 404, msg: '接口尚未部署' } })
  await assert.rejects(getPractice(live, course, chapter), error => error.code === 404)
})

test('live question uses a stable request ID and course-scoped server history, detail and feedback', async () => {
  const live = { mode: 'live', owner: 'student:1', token: 'test-session' }
  setToken(live.token)
  const requestId = newRequestId()
  assert.match(requestId, /^[a-f0-9]{8}-[a-f0-9]{4}-4[a-f0-9]{3}-[89ab][a-f0-9]{3}-[a-f0-9]{12}$/)
  const answer = { status: 'retrieval_only', answer: '相关原文', reason: 'timeout', evidence: [{ source: { chunkId: 'c1' } }] }
  const summary = { questionId: 'server-id', question: '课程问题', originalStatus: answer.status, feedback: null }
  const calls = []
  uni.request = options => {
    calls.push(options)
    const url = options.url
    const data = url.endsWith('/capabilities') ? { answerTimeoutSeconds: 56 }
      : url.endsWith('/ask') ? { ...answer, questionId: summary.questionId }
      : url.endsWith('/feedback') ? { questionId: summary.questionId, feedback: 'helpful' }
      : url.endsWith('/history/server-id') ? { ...summary, result: { status: 'sources_changed', answer: '资料已变更' } }
      : { total: 101, items: url.includes('page=1&') ? [summary] : [{ ...summary, questionId: 'older-id' }] }
    options.success({ statusCode: 200, data: { code: 200, data } })
  }
  const response = await studyAnswer(live, course, summary.question, requestId)
  assert.equal(response.questionId, summary.questionId)
  assert.deepEqual(response.sources, [{ chunkId: 'c1' }])
  assert.equal(calls[1].timeout, 56000)
  assert.deepEqual(calls[1].data, { question: summary.question, requestId })
  const records = await listQuestions(live, course.id)
  assert.deepEqual(records.map(record => record.id), [summary.questionId, 'older-id'])
  assert.ok(calls[3].url.endsWith('/courses/1/qa/history?page=2&pageSize=100'))
  const detail = await questionDetail(live, course.id, records[0])
  assert.equal(detail.status, 'sources_changed')
  assert.deepEqual(detail.sources, [])
  assert.equal(await saveQuestionFeedback(live, course.id, response.questionId, 'helpful'), 'helpful')
  assert.ok(calls[5].url.endsWith('/courses/1/qa/history/server-id/feedback'))
  assert.equal(calls[5].method, 'PUT')
  assert.deepEqual(calls[5].data, { feedback: 'helpful' })

  let pending
  uni.request = options => { pending = options }
  const previous = listQuestions(live, course.id)
  setToken('new-session')
  pending.success({ statusCode: 200, data: { code: 200, data: { items: [summary], total: 1 } } })
  await assert.rejects(previous, /登录状态已变化/)
  await assert.rejects(listQuestions(live, course.id), /登录状态已变化/)
})

test('demo search opens its citation and separates no-evidence from model fallback', async () => {
  const active = await studyCourse(demo, course.id)
  const search = await searchCourseMaterials(demo, active, '二进制')
  assert.equal(search.status, 'ok')
  const source = search.sources[0]
  assert.equal(source.filename, '二进制学习笔记.txt')
  assert.equal((await studySource(demo, active, source.chunkId, source)).materialId, source.materialId)
  await assert.rejects(studySource(demo, active, source.chunkId, { ...source, version: 2 }), error => error.code === 404)
  assert.equal((await studyAnswer(demo, active, '量子纠缠')).status, 'no_evidence')
  const fallback = await studyAnswer(demo, active, '演示模型超时')
  assert.equal(fallback.status, 'retrieval_only')
  assert.match(answerStatusLabel(fallback), /模型响应超时/)
  assert.equal(fallback.sources.length, 1)
})

test('course filters keep optional assignments and merge numeric and string course ids', () => {
  const entries = [
    { courseId: '2', courseName: '旧课程名' },
    { courseId: '' },
    { courseId: null },
    { courseId: 2 },
  ]
  assert.deepEqual(courseFilterOptions([{ id: 2, name: '软件工程' }, { id: 1, name: '计算机导论' }], entries, '9'), [
    { id: null, name: '全部课程' },
    { id: '2', name: '软件工程' },
    { id: '', name: '未归入课程' },
    { id: '9', name: '课程 9' },
    { id: '1', name: '计算机导论' },
  ])
})

test('request accepts string JSON and reports the shared gateway HTTP status', async () => {
  uni.request = options => {
    assert.equal(options.header.Accept, 'application/json')
    options.success({ statusCode: 200, data: '{"code":200,"data":[]}' })
  }
  assert.deepEqual((await request({ url: '/campusai/courses' })).data, [])
  uni.request = options => options.success({ statusCode: 502, data: 'no tunnel' })
  await assert.rejects(request({ url: '/captchaImage' }), error => error.retryable && /HTTP 502/.test(error.message))
})

test('a request timeout allows retry while an unavailable version requires a fresh open', async () => {
  uni.request = options => options.fail({ errMsg: 'request:fail timeout' })
  await assert.rejects(request({ url: '/material' }), error => error.retryable && /超时/.test(error.message))
  uni.request = options => options.success({ statusCode: 200, data: { code: 409, msg: '资料已更新' } })
  await assert.rejects(request({ url: '/material' }), error => !error.retryable && error.code === 409)
})

test('reading position is private to the account and the current material version', () => {
  const entry = { id: 'fixture', courseId: '1', name: '课程讲义.pdf', origin: 'live', version: 1 }
  const student = { mode: 'live', owner: 'student:1', nickname: '学生一' }
  const other = { mode: 'live', owner: 'student:2', nickname: '学生二' }
  assert.equal(readingProgress(getWorkspace(student), 1), null)
  saveReadingProgress(student, entry, { page: 0, offset: 12, scroll: 64 })
  assert.equal(readingProgress(getWorkspace(student), 1).offset, 12)
  assert.equal(readingProgress(getWorkspace(other), 1), null)
  const newEntry = { ...entry, version: 2 }
  assert.equal(sameReadingMaterial(readingProgress(getWorkspace(student), 1), newEntry), false)
  saveReadingProgress(student, newEntry, { page: 0, offset: 0, scroll: 20 })
  forgetReadingProgress(student, entry)
  assert.equal(readingProgress(getWorkspace(student), 1).version, 2)
  forgetReadingProgress(student, newEntry)
  assert.equal(readingProgress(getWorkspace(student), 1), null)
})

test('only the active expired session returns to login', async () => {
  setToken('old')
  let pending
  uni.request = options => { pending = options }
  const delayed = request({ url: '/getInfo' })
  setToken('current')
  pending.success({ statusCode: 200, data: { code: 401, msg: '请先登录' } })
  await assert.rejects(delayed, error => error.code === 401)
  assert.equal(getToken(), 'current')
  assert.deepEqual(redirects, [])

  uni.request = options => options.success({ statusCode: 200, data: { code: 401, msg: '请先登录' } })
  await assert.rejects(request({ url: '/getInfo' }), error => error.code === 401)
  assert.equal(getToken(), undefined)
  assert.deepEqual(redirects, ['/pages/login/index?expired=1'])
})

test('todo completion leaves time to undo and active moves cross archived rows', () => {
  const added = saveTodo(demo, { text: '准备课堂讨论' }).todos.at(-1)
  const moved = moveTodo(demo, added.id, -1).todos
  assert.deepEqual(moved.map(item => item.id), ['review', added.id, 'file', 'practice'])
  assert.equal(isArchivedTodo(moved[3], Date.now()), true)

  const completed = saveTodo(demo, { id: 'review', done: true }).todos[0]
  assert.equal(isArchivedTodo(completed, completed.completedAt + 2999), false)
  assert.equal(isArchivedTodo(completed, completed.completedAt + 3000), true)
  const reopened = saveTodo(demo, { id: 'review', done: false }).todos[0]
  assert.equal(isArchivedTodo(reopened, completed.completedAt + 3000), false)
  assert.equal(reopened.completedAt, undefined)
})

test('returning to the home spotlight delays completion until confirmation', async () => {
  uni.setStorageSync('CampusAI-UsageGuide-Seen', 6)
  assert.equal(needsUsageGuide(), true)
  queueUsageGuideHomeStep(3)
  assert.equal(usageGuideHomeStep(), 3)
  assert.equal(needsUsageGuide(), true)
  markUsageGuideSeen()
  assert.equal(usageGuideHomeStep(), 0)
  assert.equal(needsUsageGuide(), false)
  const restarted = await import('../src/utils/study-ui.js?restart')
  assert.equal(restarted.needsUsageGuide(), false)
})
