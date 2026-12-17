import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { beforeEach, test } from 'node:test'
import { changeStudentPassword, initialDemoPassword, signOut } from '../src/api/session.js'
import { getToken, setToken } from '../src/utils/auth.js'

let session, fields, redirects, storage

beforeEach(() => {
  storage = new Map()
  redirects = []
  globalThis.uni = {
    getStorageSync: key => storage.get(key),
    setStorageSync: (key, value) => storage.set(key, value),
    removeStorageSync: key => storage.delete(key),
    reLaunch: ({ url }) => redirects.push(url)
  }
  session = { mode: 'live', token: randomUUID() }
  setToken(session.token)
  const newPassword = ' ' + randomUUID() + ' '
  fields = { oldPassword: randomUUID(), newPassword, confirmPassword: newPassword }
})

test('live password change sends only the two original strings and drops the invalidated session', async () => {
  let calls = 0
  uni.request = request => {
    calls++
    assert.ok(request.url.endsWith('/campusai/profile/password'))
    assert.equal(request.method, 'PUT')
    assert.ok(request.header.Authorization === 'Bearer ' + session.token)
    assert.deepEqual(Object.keys(request.data).sort(), ['newPassword', 'oldPassword'])
    assert.ok(request.data.oldPassword === fields.oldPassword && request.data.newPassword === fields.newPassword)
    request.success({ statusCode: 200, data: { code: 200 } })
  }
  await changeStudentPassword(session, fields)
  assert.equal(calls, 1)
  assert.equal(storage.size, 0)
})

test('invalid input stays local, including multibyte values beyond the bcrypt limit', async () => {
  let calls = 0
  uni.request = () => { calls++ }
  for (const newPassword of ['', ' '.repeat(8), randomUUID().slice(0, 7), '汉'.repeat(25), '😀'.repeat(19), fields.oldPassword]) {
    await assert.rejects(changeStudentPassword(session, { ...fields, newPassword, confirmPassword: newPassword }), /新密码/)
  }
  await assert.rejects(changeStudentPassword(session, { ...fields, oldPassword: '' }), /当前密码/)
  await assert.rejects(changeStudentPassword(session, { ...fields, confirmPassword: '' }), /不一致/)
  assert.equal(calls, 0)
  assert.ok(getToken() === session.token)
})

test('live mode accepts exactly 72 UTF-8 bytes, including more than 64 ASCII characters', async () => {
  uni.request = request => request.success({ statusCode: 200, data: { code: 200 } })
  for (const newPassword of [randomUUID().repeat(2), '汉'.repeat(24), '😀'.repeat(18)]) {
    setToken(session.token)
    await changeStudentPassword(session, { ...fields, newPassword, confirmPassword: newPassword })
    assert.equal(storage.size, 0)
  }
})

test('business and transport errors preserve the session, expiry redirects, timeout is never retried', async () => {
  for (const [statusCode, code] of [[200, 400], [200, 409], [429, 429], [500, 200]]) {
    uni.request = request => request.success({ statusCode, data: { code, msg: '操作失败' } })
    await assert.rejects(changeStudentPassword(session, fields))
    assert.ok(getToken() === session.token)
  }
  let calls = 0
  uni.request = request => { calls++; request.fail({ errMsg: 'timeout' }) }
  await assert.rejects(changeStudentPassword(session, fields), /新密码/)
  assert.equal(calls, 1)
  assert.ok(getToken() === session.token)
  uni.request = request => request.success({ statusCode: 200, data: { code: 401 } })
  await assert.rejects(changeStudentPassword(session, fields), error => error.code === 401)
  assert.equal(storage.size, 0)
  assert.deepEqual(redirects, ['/pages/login/index?expired=1'])
})

test('late success cannot clear a newer session or submit again as that user', async () => {
  let pending, calls = 0
  uni.request = request => { calls++; pending = request }
  const response = changeStudentPassword(session, fields)
  const replacement = randomUUID()
  setToken(replacement)
  pending.success({ statusCode: 200, data: { code: 200 } })
  await assert.rejects(response, /登录状态/)
  await assert.rejects(changeStudentPassword(session, fields), /登录状态/)
  assert.equal(calls, 1)
  assert.ok(getToken() === replacement)
  assert.deepEqual(redirects, [])
})

test('demo password changes remain in memory and reset on sign out', async () => {
  storage.clear()
  const demo = { mode: 'demo' }
  const first = { ...fields, oldPassword: initialDemoPassword }
  await changeStudentPassword(demo, first)
  await assert.rejects(changeStudentPassword(demo, first), /演示密码/)
  await signOut()
  await changeStudentPassword(demo, first)
  await signOut()
  assert.equal(storage.size, 0)
})
