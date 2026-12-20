import test from 'node:test'
import assert from 'node:assert/strict'
import { deleteChapter } from '../src/api/courses.js'

test('chapter deletion sends no body and surfaces business errors on HTTP 200', async (t) => {
  const calls = []
  t.mock.method(globalThis, 'fetch', async (url, { method, body }) => {
    calls.push({ url, method, body })
    return Response.json(calls.length === 1
      ? { code: 200 }
      : { code: 404, msg: '本课程没有这个章节' })
  })
  assert.equal((await deleteChapter('fixture', 7, 12)).code, 200)
  assert.deepEqual(calls, [{ url: '/api/campusai/courses/7/chapters/12', method: 'DELETE', body: undefined }])
  await assert.rejects(deleteChapter('fixture', 7, 12), { code: 404, message: '本课程没有这个章节' })
})
