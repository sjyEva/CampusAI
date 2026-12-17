import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { test } from 'node:test'
import { changePassword, createTeacher, resetUserPassword } from '../src/api/accounts.js'
import { canManageAccount, credentialError } from '../src/utils/credentials.js'

test('account actions require an administrator and a different managed account', () => {
  const actor = { role: 'admin', userId: 8, userName: 'owner' }
  const target = { userId: 9, userName: 'staff', managed: true, enabled: false }
  assert.equal(canManageAccount(actor, target), true)
  assert.equal(canManageAccount(actor, { ...target, managed: false }), false)
  assert.equal(canManageAccount(actor, { ...actor, managed: true }), false)
  assert.equal(canManageAccount({ ...actor, role: 'teacher' }, target), false)
  assert.equal(canManageAccount(null, target), false)
})

test('all password forms check confirmation, blanks and the UTF-8 byte boundary without trimming', () => {
  const form = { username: 'new_teacher', nickName: '教师', oldPassword: randomUUID() }
  for (const mode of ['create', 'change', 'reset']) {
    const problem = (newPassword, confirmation = newPassword) =>
      credentialError(mode, { ...form, newPassword, confirmation })
    assert.equal(problem('字'.repeat(24)), '')
    assert.match(problem('字'.repeat(24) + 'a'), /72/)
    assert.match(problem(' '.repeat(10)), /空白/)
    assert.match(problem('a'.repeat(7)), /至少/)
    assert.equal(problem('a'.repeat(7) + ' '), '')
    assert.match(problem('a'.repeat(7) + ' ', 'a'.repeat(7)), /不一致/)
  }
})

test('only self changes require a distinct current password and only teacher creation requires identity fields', () => {
  const next = randomUUID()
  const form = { oldPassword: '', newPassword: next, confirmation: next }
  assert.equal(credentialError('reset', form), '')
  assert.match(credentialError('change', form), /当前密码/)
  assert.match(credentialError('change', { ...form, oldPassword: next }), /相同/)
  const creating = (username, nickName) => credentialError('create', { ...form, username, nickName })
  assert.equal(creating(' New_Teacher ', '新教师'), '')
  assert.match(creating('x-', '教师'), /教师账号/)
  assert.match(creating('x'.repeat(33), '教师'), /教师账号/)
  assert.match(creating('new_teacher', '  '), /昵称/)
  assert.match(creating('new_teacher', '字'.repeat(21)), /昵称/)
})

test('credential writes send the expected authenticated method and only the required JSON fields', async (t) => {
  const token = randomUUID()
  const oldPassword = randomUUID()
  const newPassword = randomUUID()
  const calls = []
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    calls.push([url, options])
    return Response.json({ code: 200 })
  })
  await changePassword(token, oldPassword, newPassword)
  await createTeacher(token, 'new_teacher', '教师', newPassword)
  await resetUserPassword(token, 19, newPassword)
  for (const [, { headers }] of calls) {
    assert.equal(headers.Authorization, `Bearer ${token}`)
    assert.equal(headers['Content-Type'], 'application/json')
  }
  assert.deepEqual(calls.map(([url, options]) => [url, options.method, JSON.parse(options.body)]), [
    ['/api/campusai/profile/password', 'PUT', { oldPassword, newPassword }],
    ['/api/campusai/admin/teachers', 'POST', { username: 'new_teacher', nickName: '教师', password: newPassword }],
    ['/api/campusai/admin/users/19/password', 'PUT', { newPassword }],
  ])
})

test('rejected credential writes propagate business and HTTP codes without retrying', async (t) => {
  const token = randomUUID()
  const calls = t.mock.method(globalThis, 'fetch', async () => Response.json({ code: 409 }))
  await assert.rejects(createTeacher(token, 'new_teacher', '教师', randomUUID()), { code: 409 })
  calls.mock.mockImplementation(async () => Response.json({ code: 403 }))
  await assert.rejects(resetUserPassword(token, 19, randomUUID()), { code: 403 })
  calls.mock.mockImplementation(async () => Response.json({ code: 429 }, { status: 429 }))
  await assert.rejects(changePassword(token, randomUUID(), randomUUID()), { code: 429 })
  assert.equal(calls.mock.callCount(), 3)
})
