import assert from 'node:assert/strict'
import { beforeEach, test } from 'node:test'
import { listQuestionPage } from '../src/api/learning.js'
import { studyAnswer, studyCourses, studyMaterial, studyPreview } from '../src/api/study.js'
import { setToken } from '../src/utils/auth.js'
import request from '../src/utils/request.js'

let requests
let storage
const session = token => ({ mode: 'live', owner: token, token })
const course = { id: 1, name: '计算机导论' }

beforeEach(() => {
  requests = []
  storage = new Map()
  globalThis.uni = {
    getStorageSync: key => storage.get(key),
    setStorageSync: (key, value) => storage.set(key, value),
    removeStorageSync: key => storage.delete(key),
    request(options) {
      requests.push(options)
      return { abort: () => options.fail({ errMsg: 'request:fail abort' }) }
    }
  }
})

function reply(index, data) {
  requests[index].success({ statusCode: 200, data: { code: 200, data } })
}

test('only identical in-flight reads share a request, and tokens isolate reads', async () => {
  setToken('one')
  const first = request({ url: '/courses', dedupe: true })
  const duplicate = request({ url: '/courses', dedupe: true })
  assert.equal(first, duplicate)
  assert.equal(requests.length, 1)
  setToken('two')
  const second = request({ url: '/courses', dedupe: true })
  assert.equal(requests.length, 2)
  reply(0, ['one'])
  reply(1, ['two'])
  assert.deepEqual((await first).data, ['one'])
  assert.deepEqual((await second).data, ['two'])
  const fresh = request({ url: '/courses', dedupe: true })
  assert.equal(requests.length, 3)
  reply(2, [])
  await fresh
  const writeA = request({ url: '/courses', method: 'POST', dedupe: true })
  const writeB = request({ url: '/courses', method: 'POST', dedupe: true })
  assert.equal(requests.length, 5)
  reply(3, {})
  reply(4, {})
  await Promise.all([writeA, writeB])
})

test('course list is reused briefly but a join refresh and an account change fetch fresh data', async () => {
  setToken('catalog-student')
  const active = session('catalog-student')
  const first = studyCourses(active)
  const parallel = studyCourses(active)
  assert.equal(requests.length, 1)
  reply(0, [course])
  assert.deepEqual(await first, [course])
  assert.deepEqual(await parallel, [course])
  assert.deepEqual(await studyCourses(active), [course])
  assert.equal(requests.length, 1)
  const refresh = studyCourses(active, { fresh: true })
  assert.equal(requests.length, 2)
  reply(1, [course, { id: 2 }])
  assert.equal((await refresh).length, 2)
  setToken('new-student')
  const next = studyCourses(session('new-student'))
  assert.equal(requests.length, 3)
  reply(2, [])
  assert.deepEqual(await next, [])
  await assert.rejects(studyCourses(active), /登录状态已变化/)
})

test('question history requests a single page and an abandoned preview can be cancelled', async () => {
  setToken('paging-student')
  const active = session('paging-student')
  let task
  const first = listQuestionPage(active, course.id, 1, 20, value => { task = value })
  assert.match(requests[0].url, /page=1&pageSize=20$/)
  reply(0, { total: 45, items: [{ questionId: 'one', originalStatus: 'generated' }] })
  assert.deepEqual(await first, { total: 45, items: [{ questionId: 'one', originalStatus: 'generated', id: 'one', status: 'generated' }] })
  assert.equal(requests.length, 1)
  const preview = studyPreview(active, { courseId: 1, id: 'a', version: 1 }, 0, undefined, value => { task = value })
  task.abort()
  await assert.rejects(preview, error => error.cancelled === true)
  const retry = studyPreview(active, { courseId: 1, id: 'a', version: 1 })
  reply(2, { sources: [], nextOffset: null })
  assert.deepEqual(await retry, { sources: [], nextOffset: null })
})

test('RAG timeout configuration is reused while answers and material permission checks stay fresh', async () => {
  setToken('answer-student')
  const active = session('answer-student')
  const first = studyAnswer(active, course, '问题一', 'req-1')
  assert.match(requests[0].url, /\/capabilities$/)
  reply(0, { answerTimeoutSeconds: 30 })
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(requests[1].timeout, 30000)
  reply(1, { answer: '回答一', citations: [] })
  await first
  const second = studyAnswer(active, course, '问题二', 'req-2')
  await new Promise(resolve => setImmediate(resolve))
  assert.match(requests[2].url, /\/ask$/)
  assert.equal(requests[2].timeout, 30000)
  reply(2, { answer: '回答二', citations: [] })
  await second
  const material = studyMaterial(active, course, 'a', 1)
  reply(3, { id: 'a', version: 1, filename: 'a.pdf', published: true, parseStatus: 'READY' })
  await material
  const recheck = studyMaterial(active, course, 'a', 1)
  reply(4, { id: 'a', version: 2, filename: 'a.pdf', published: true, parseStatus: 'READY' })
  await assert.rejects(recheck, error => error.code === 409)
})
