import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readPdf, fetchOfficePreview, fetchPreviewText, fetchMaterialFile, materialPreviewKind, uploadMaterial, replaceMaterial } from '../src/api/materials.js'

const row = { courseId: 7, id: 'abc', version: 3 }
const headers = { 'Content-Type': 'application/pdf', 'X-Material-Version': '3' }
const range = { begin: 0, end: 262144 }
const first = () => readPdf('token', row, undefined, 'event', range)

test('上传和替换在发请求前拒绝 DOC，并允许同名 DOCX', async t => {
  const fetch = t.mock.method(globalThis, 'fetch', () => Response.json({ code: 200 }))
  for (const send of [file => uploadMaterial('token', 7, file, 1), file => replaceMaterial('token', 7, row, file)]) {
    const previous = fetch.mock.callCount()
    for (const ext of ['doc', 'DOC', 'DoC']) {
      await assert.rejects(send(new File(['sample'], `实验报告.${ext}`)), { code: 400, message: /另存为 .docx/ })
    }
    assert.equal(fetch.mock.callCount(), previous)
    await send(new File(['sample'], '实验报告.DOCX'))
    assert.equal(fetch.mock.callCount(), previous + 1)
  }
})

test('旧版 Word 和电子表格分别提示下载，DOCX 支持 PDF 预览', () => {
  const doc = materialPreviewKind('实验报告模板(1).DOC')
  assert.match(doc.note, /旧版 Word/)
  assert.equal(doc.downloadable, true)
  for (const ext of ['xls', 'xlsx']) {
    assert.match(materialPreviewKind('成绩单.' + ext).note, /电子表格/)
  }
  assert.equal(materialPreviewKind('实验报告模板(1).docx').kind, 'office-pdf')
})

test('转换繁忙时按当前版本和服务端游标取正文，换版错误保留业务码', async t => {
  const responses = [
    Response.json({ code: 503, msg: 'Office 预览繁忙，请稍后重试' }),
    Response.json({ code: 200, data: { sources: [], nextOffset: 17 } }),
    Response.json({ code: 409, msg: '资料版本已更新' }),
  ]
  const mock = t.mock.method(globalThis, 'fetch', async () => responses.shift())
  await assert.rejects(fetchOfficePreview('token', 7, row), { code: 503 })
  const { data } = await fetchPreviewText('token', row, 0)
  await assert.rejects(fetchPreviewText('token', row, data.nextOffset), { code: 409 })
  const [url, options] = mock.mock.calls[2].arguments
  assert.equal(url, '/api/campusai/courses/7/rag/materials/abc/preview?version=3&offset=17&limit=12')
  assert.equal(options.headers.Authorization, 'Bearer token')
})

test('Office 预览读取 PDF，下载保留原件', async t => {
  for (const ext of ['DOCX', 'ppt', 'pptx']) assert.equal(materialPreviewKind('a.' + ext).kind, 'office-pdf')
  for (const ext of ['PPT', 'pptx']) assert.equal(materialPreviewKind('a.' + ext).slides, true)
  assert.equal(materialPreviewKind('a.docx').slides, false)
  const mock = t.mock.method(globalThis, 'fetch', async () => new Response('pdf', { headers }))
  await fetchOfficePreview('token', 7, row)
  await fetchMaterialFile('token', 7, row)
  assert.match(mock.mock.calls[0].arguments[0], /\/file-preview\?version=3$/)
  assert.match(mock.mock.calls[1].arguments[0], /\/file\?version=3$/)
  mock.mock.mockImplementation(async () => new Response('html'))
  await assert.rejects(fetchOfficePreview('token', 7, row), { code: 502 })
})

test('首页 JPEG、历史资料 204 和末尾不足一段的 206', async t => {
  const replies = [
    new Response('jpg', { headers: { 'Content-Type': 'image/jpeg' } }),
    new Response(null, { status: 204 }),
    new Response('abc', { status: 206, headers: { ...headers, 'Content-Range': 'bytes 0-2/3' } }),
  ]
  const mock = t.mock.method(globalThis, 'fetch', async () => replies.shift())
  assert.equal((await readPdf('token', row, undefined, 'a')).type, 'image/jpeg')
  assert.equal(await readPdf('token', row, undefined, 'event'), null)
  assert.equal((await first()).total, 3)
  const [url, options] = mock.mock.calls[2].arguments
  assert.equal(url, '/api/campusai/courses/7/rag/materials/abc/file?version=3&eventId=event')
  assert.equal(options.headers.Range, 'bytes=0-262143')
  assert.equal(options.headers.Authorization, 'Bearer token')
})

test('拒绝错误版本、范围、字节数和 JSON 错误，停止整件传输', async t => {
  let cancelled = false
  const partial = extra => new Response('abc', { status: 206, headers: { ...headers, ...extra } })
  const replies = [
    partial({ 'X-Material-Version': '2' }),
    partial({ 'Content-Range': 'bytes 1-3/4' }),
    partial({ 'Content-Range': 'bytes 0-3/4' }),
    Response.json({ code: 401, msg: '已过期' }),
    new Response(null, { status: 416, headers: { 'Content-Range': 'bytes */5' } }),
    new Response(new ReadableStream({ cancel() { cancelled = true } })),
  ]
  t.mock.method(globalThis, 'fetch', async () => replies.shift())
  for (const code of [409, 502, 502, 401, 416, 502]) await assert.rejects(first(), { code })
  assert.ok(cancelled)
})
