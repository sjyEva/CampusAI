import assert from 'node:assert/strict'
import { beforeEach, test } from 'node:test'
import { expireToken, setToken } from '../src/utils/auth.js'
import { reviewDestination, reviewLoginUrl, reviewTool, expiredLoginUrl, syncReviewRoute } from '../src/utils/review-route.js'
import { studentSession } from '../src/api/session.js'
import { studyCapabilities, studyCourse, studyChapters } from '../src/api/study.js'
import { requestReview, reviewNoteDraft, saveReviewNotes } from '../src/api/review.js'
import { getPractice, submitPractice, listAttempts } from '../src/api/learning.js'
import { loadQuizMistake, saveQuizAttempts, quizMistakeIds, gradeRecall } from '../src/api/quiz-mistakes.js'

beforeEach(() => {
  const storage = new Map()
  globalThis.uni = {
    getStorageSync: key => storage.get(key),
    setStorageSync: (key, value) => storage.set(key, value),
    request: () => assert.fail('local review must not contact the student backend')
  }
})

test('the signed-out SE101 course can review its own notes and self-tests with no remote privileges', async () => {
  const guest = await studentSession()
  const course = await studyCourse(guest, '2')
  const chapters = await studyChapters(guest, course)
  assert.equal((await studyCapabilities(guest, course.id)).studyTools, false)
  const notes = await requestReview(guest, course, 'outline', { chapterId: chapters[0].id })
  assert.equal(notes.topics.length, 3)
  const saved = await saveReviewNotes(guest, course, reviewNoteDraft(notes, course.name), () => true)
  assert.match(saved.text, /需求分析讲义/)
  assert.doesNotMatch(saved.text, /测试方法速查/)
  const { questions } = await requestReview(guest, course, 'quiz', { chapterId: chapters[1].id })
  assert.equal(questions.length, 2)
  assert.ok(questions.every(q => q.source.filename === '测试方法速查.txt'))
  assert.equal((await requestReview(guest, course, 'quiz', { materialId: 'pdf' })).status, 'no_evidence')
  const [q] = questions
  saveQuizAttempts(guest, course, [q], [(q.correct + 1) % q.options.length])
  const [id] = quizMistakeIds(guest, course)
  assert.equal((await loadQuizMistake(guest, course, id)).quote, q.quote)
  gradeRecall(guest, course, id, true)
  assert.deepEqual(quizMistakeIds(guest, course), [])
  await assert.rejects(requestReview(guest, course, 'plan'), /登录/)
  await assert.rejects(requestReview(guest, course, 'notes', { questionId: 'private' }), /登录/)
  setToken('new-session')
  await assert.rejects(requestReview(guest, course, 'quiz'), /登录状态/)
})

test('demo homework contrast reads only existing demo attempts and never changes the score', async () => {
  const guest = await studentSession()
  const course = await studyCourse(guest, '2')
  const practice = await getPractice(guest, course)
  const answers = Object.fromEntries(practice.questions.map(q => [q.id, 0]))
  await submitPractice(guest, course, practice, answers)
  const previous = structuredClone(await listAttempts(guest, course.id))
  const { items } = await requestReview(guest, course, 'mistakes')
  assert.ok(items.length > 0)
  const detail = await requestReview(guest, course, 'mistake', { key: items[0].key })
  assert.notEqual(detail.correct, detail.selected)
  assert.ok(detail.analysis)
  assert.deepEqual(await listAttempts(guest, course.id), previous)
  assert.deepEqual(quizMistakeIds(guest, course), [])
  await assert.rejects(requestReview(guest, course, 'mistake', { key: 'missing' }), e => e.code === 409)
})

test('login only restores a supported review tab inside the enrolled course list', () => {
  const course = { id: '2', tab: 'review', book: 'quiz' }
  assert.equal(reviewTool(course), 'mistakes')
  assert.equal(reviewLoginUrl('2', 'quiz'), '/pages/login/index?reviewCourse=2&tool=quiz')
  const url = expiredLoginUrl([{ route: 'pages/courses/detail', options: course }])
  assert.equal(url, '/pages/login/index?expired=1&reviewCourse=2&tool=mistakes')
  const options = Object.fromEntries(new URLSearchParams(url.split('?')[1]))
  assert.equal(reviewDestination(options, [{ id: 2 }]), '/pages/courses/detail?id=2&tab=review&book=quiz')
  assert.equal(reviewDestination(options, [{ id: 1 }]), '/pages/courses/index')
  assert.equal(reviewDestination({ reviewCourse: '2&next=elsewhere' }, [{ id: 2 }]), '/pages/courses/index')
  assert.equal(reviewDestination({ reviewCourse: '2', tool: '//other' }, [{ id: 2 }]),
    '/pages/courses/detail?id=2&tab=review&tool=notes')
  assert.equal(expiredLoginUrl([]), '/pages/login/index?expired=1')
})

test('switching review tools replaces the current H5 route and resumes the visible tool after a 401 or refresh', t => {
  const replaced = []
  const history = {
    location: '/pages/courses/detail?id=2',
    replace(url) { this.location = url; replaced.push(url) }
  }
  const page = { route: 'pages/courses/detail', options: { id: '2' }, $router: { options: { history } } }
  globalThis.getCurrentPages = () => [page]
  t.after(() => { delete globalThis.getCurrentPages })
  syncReviewRoute(2, 'review', 'notes')
  syncReviewRoute(2, 'review', 'quiz')
  syncReviewRoute(2, 'review', 'quiz')
  assert.deepEqual(replaced, ['/pages/courses/detail?id=2&tab=review&tool=notes', '/pages/courses/detail?id=2&tab=review&tool=quiz'])
  const query = url => Object.fromEntries(new URLSearchParams(url.split('?')[1]))
  assert.equal(reviewTool(query(history.location)), 'quiz')
  let redirected
  uni.removeStorageSync = key => uni.setStorageSync(key, '')
  uni.reLaunch = ({ url }) => { redirected = url }
  setToken('old')
  expireToken('old')
  assert.equal(redirected, '/pages/login/index?expired=1&reviewCourse=2&tool=quiz')
  assert.equal(reviewDestination(query(redirected), [{ id: 2 }]), history.location)
  assert.equal(reviewDestination(query(redirected), [{ id: 3 }]), '/pages/courses/index')
  syncReviewRoute(2, 'review', 'mistakes')
  assert.equal(history.location, '/pages/courses/detail?id=2&tab=review&book=quiz')
  syncReviewRoute(2, 'practice')
  assert.equal(history.location, '/pages/courses/detail?id=2&tab=practice')
  assert.equal(expiredLoginUrl([page]), '/pages/login/index?expired=1')
})

test('a review deep link can change or exit without a web router, scoped to the current page', () => {
  const options = Object.freeze({ id: '5', tab: 'review', book: 'quiz' })
  const page = { $page: { route: '/pages/courses/detail', options } }
  const pages = [page]
  syncReviewRoute(5, 'review', 'plan', pages)
  assert.equal(expiredLoginUrl(pages), '/pages/login/index?expired=1&reviewCourse=5&tool=plan')
  assert.equal(expiredLoginUrl([{ ...page }]), '/pages/login/index?expired=1&reviewCourse=5&tool=mistakes')
  assert.equal(expiredLoginUrl([page, { route: 'pages/library/reader' }]), '/pages/login/index?expired=1')
  syncReviewRoute(5, 'materials', undefined, pages)
  syncReviewRoute(6, 'review', 'quiz', pages)
  assert.equal(expiredLoginUrl(pages), '/pages/login/index?expired=1')
  syncReviewRoute(5, 'review', 'quiz&text=private', pages)
  assert.equal(expiredLoginUrl(pages), '/pages/login/index?expired=1&reviewCourse=5&tool=notes')
})

test('reconnect can recover immediately after an unavailable course capability', async () => {
  const user = { mode: 'live', token: 'retry', owner: 'student:3' }
  setToken(user.token)
  let calls = 0
  uni.request = options => options.success({ statusCode: 200, data: { code: 200, data: { studyTools: ++calls > 1 } } })
  assert.equal((await studyCapabilities(user, 2)).studyTools, false)
  assert.equal((await studyCapabilities(user, 2, { fresh: true })).studyTools, true)
  assert.equal((await studyCapabilities(user, 2)).studyTools, true)
  assert.equal(calls, 2)
})

test('a disabled or legacy review service is distinct from an unconfirmed connection', async () => {
  const user = { mode: 'live', token: 'capability-check', owner: 'student:3' }
  setToken(user.token)
  const responses = [
    { statusCode: 503 },
    { statusCode: 200, data: { code: 200, data: {} } },
    { statusCode: 200, data: { code: 200, data: { generationConfigured: true, answerTimeoutSeconds: 45 } } },
    { statusCode: 200, data: { code: 200, data: { studyTools: false } } }
  ]
  uni.request = options => {
    assert.ok(options.url.endsWith('/campusai/courses/2/rag/capabilities'))
    assert.equal(options.header.Authorization, 'Bearer ' + user.token)
    options.success(responses.shift())
  }
  assert.equal((await studyCapabilities(user, 2)).capabilitiesLoaded, false)
  assert.equal((await studyCapabilities(user, 2)).capabilitiesLoaded, false)
  const legacy = await studyCapabilities(user, 2)
  assert.equal(legacy.capabilitiesLoaded, true)
  assert.equal(legacy.studyTools, false)
  assert.equal(legacy.timeout, 45000)
  const disabled = await studyCapabilities(user, 2, { fresh: true })
  assert.equal(disabled.capabilitiesLoaded, true)
  assert.equal(disabled.studyTools, false)
  assert.equal(responses.length, 0)
})
