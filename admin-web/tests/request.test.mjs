import assert from 'node:assert/strict'
import { test } from 'node:test'
import { setTimeout } from 'node:timers/promises'
import request from '../src/api/request.js'

function mockStalledBody(t, responseInit) {
  const { promise: readingBody, resolve: onRead } = Promise.withResolvers()
  t.mock.method(globalThis, 'fetch', async (_url, { signal }) => {
    const body = new ReadableStream({
      async pull(controller) {
        onRead()
        try {
          await setTimeout(500, undefined, { signal })
          controller.close()
        } catch {
          controller.error(new DOMException('The operation was aborted.', 'AbortError'))
        }
      },
    }, { highWaterMark: 0 })
    return new Response(body, responseInit)
  })
  return readingBody
}

test('a delete request that reaches its deadline reports a response timeout', async (t) => {
  t.mock.method(globalThis, 'fetch', async (_url, { signal }) => {
    await setTimeout(50, undefined, { signal })
    return new Response('{"code":200}')
  })

  await assert.rejects(
    request({ url: '/campusai/courses/2/rag/materials/sample?version=1', method: 'delete', timeoutMs: 10 }),
    { name: 'ApiError', code: 408, message: '等待 CampusAI 后端响应超时，请刷新后确认操作结果。' },
  )
})

test('a fetch connection failure still reports a connection error', async (t) => {
  t.mock.method(globalThis, 'fetch', async () => {
    throw new TypeError('fetch failed')
  })

  await assert.rejects(
    request({ url: '/readyz' }),
    { name: 'ApiError', code: 0 },
  )
})

test('a PDF preview that times out while reading the body reports a response timeout', async (t) => {
  mockStalledBody(t, { headers: { 'Content-Type': 'application/pdf' } })

  await assert.rejects(
    request({ url: '/campusai/courses/2/rag/materials/sample/file?version=1', responseType: 'blob', timeoutMs: 20 }),
    { name: 'ApiError', code: 408 },
  )
})

test('a publication response that times out while reading JSON reports a response timeout', async (t) => {
  mockStalledBody(t, { headers: { 'Content-Type': 'application/json' } })

  await assert.rejects(
    request({ url: '/campusai/courses/2/rag/materials/sample/publication', method: 'patch', timeoutMs: 20 }),
    { name: 'ApiError', code: 408 },
  )
})

test('an error response that times out while reading JSON for a preview reports a response timeout', async (t) => {
  mockStalledBody(t, { status: 409, headers: { 'Content-Type': 'application/json' } })

  await assert.rejects(
    request({ url: '/campusai/courses/2/rag/materials/sample/file?version=1', responseType: 'blob', timeoutMs: 20 }),
    { name: 'ApiError', code: 408 },
  )
})

test('cancelling while reading a JSON response preserves the caller abort', async (t) => {
  const readingBody = mockStalledBody(t, { headers: { 'Content-Type': 'application/json' } })
  const controller = new AbortController()
  const pending = request({ url: '/readyz', signal: controller.signal })

  await readingBody
  controller.abort()

  await assert.rejects(pending, { name: 'AbortError' })
})

test('a JSON business error returned for a preview keeps its code and message', async (t) => {
  t.mock.method(globalThis, 'fetch', async () => Response.json({ code: 409, msg: '资料已更新' }))

  await assert.rejects(
    request({ url: '/campusai/courses/2/rag/materials/sample/file?version=1', responseType: 'blob' }),
    { name: 'ApiError', code: 409, message: '资料已更新' },
  )
})
