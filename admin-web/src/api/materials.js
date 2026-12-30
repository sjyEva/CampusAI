import request, { ApiError, courseRead } from './request.js'

function coursePath(courseId, path) {
  return `/campusai/courses/${encodeURIComponent(courseId)}/rag${path}`
}

export function listCourseMaterials(token, courseId, signal) {
  return courseRead({ url: coursePath(courseId, '/materials'), token, signal })
}

export function materialUploadError(file) {
  return /\.doc$/i.test(file.name) ? '不支持上传旧版 Word（.doc），请用 Word 或 WPS 另存为 .docx 后再上传。' : ''
}

function materialFileBody(file) {
  const error = materialUploadError(file)
  if (error) throw new ApiError(error, 400)
  const body = new FormData()
  body.append('file', file)
  return body
}

export async function uploadMaterial(token, courseId, file, chapterId) {
  const chapter = encodeURIComponent(chapterId)
  return request({
    url: coursePath(courseId, `/materials?chapterId=${chapter}`),
    method: 'post',
    token,
    body: materialFileBody(file),
    timeoutMs: 120000,
  })
}

export function assignMaterialChapter(token, courseId, material, chapterId) {
  return request({
    url: coursePath(courseId, `/materials/${encodeURIComponent(material.id)}/chapter`),
    method: 'patch',
    token,
    data: { chapterId, expectedVersion: material.version },
  })
}

export async function replaceMaterial(token, courseId, material, file) {
  const version = encodeURIComponent(material.version)
  return request({
    url: coursePath(courseId, `/materials/${encodeURIComponent(material.id)}?version=${version}`),
    method: 'put',
    token,
    body: materialFileBody(file),
    timeoutMs: 120000,
  })
}

export function reprocessMaterial(token, courseId, material) {
  const version = encodeURIComponent(material.version)
  return request({
    url: coursePath(courseId, `/materials/${encodeURIComponent(material.id)}/reprocess?version=${version}`),
    method: 'post',
    token,
    timeoutMs: 120000,
  })
}

export function setMaterialPublished(token, courseId, material, published) {
  return request({
    url: coursePath(courseId, `/materials/${encodeURIComponent(material.id)}/publication`),
    method: 'patch',
    token,
    data: { published, expectedVersion: material.version },
  })
}

export function deleteMaterial(token, courseId, material) {
  const version = encodeURIComponent(material.version)
  return request({
    url: coursePath(courseId, `/materials/${encodeURIComponent(material.id)}?version=${version}`),
    method: 'delete',
    token,
  })
}

const imageTypes = {
  png: 'image/png',
  jpg: 'image/jpeg',
  jpeg: 'image/jpeg',
  gif: 'image/gif',
  webp: 'image/webp',
  bmp: 'image/bmp',
}

export function materialPreviewKind(filename) {
  const ext = String(filename || '').split('.').pop().toLowerCase()
  if (ext === 'txt') return { kind: 'text' }
  if (ext === 'pdf') return { kind: 'pdf', type: 'application/pdf' }
  if (imageTypes[ext]) return { kind: 'image', type: imageTypes[ext] }
  if (['docx', 'ppt', 'pptx'].includes(ext)) {
    return { kind: 'office-pdf', type: 'application/pdf', downloadable: true, slides: ext !== 'docx' }
  }
  if (ext === 'doc') {
    return { kind: 'office', downloadable: true, note: '这是旧版 Word 文档（.doc）。可下载原件查看，或用 Word、WPS 另存为 .docx 后上传预览。' }
  }
  if (['xls', 'xlsx'].includes(ext)) return { kind: 'office', downloadable: true, note: '这是电子表格，可下载原件查看。' }
  return { kind: 'unknown', downloadable: true }
}

export function fetchMaterialFile(token, courseId, material, signal) {
  const version = encodeURIComponent(material.version)
  return request({
    url: coursePath(courseId, `/materials/${encodeURIComponent(material.id)}/file?version=${version}`),
    token,
    responseType: 'blob',
    timeoutMs: 120000,
    signal,
  })
}

export function fetchPreviewText(token, material, offset, signal) {
  const query = new URLSearchParams({ version: material.version, offset, limit: 12 })
  return request({
    url: coursePath(material.courseId, `/materials/${encodeURIComponent(material.id)}/preview?${query}`),
    token, signal,
  })
}

export function fetchOfficePreview(token, courseId, material, signal) {
  const version = encodeURIComponent(material.version)
  return request({
    url: coursePath(courseId, `/materials/${encodeURIComponent(material.id)}/file-preview?version=${version}`),
    token,
    readBinary(response) {
      checkPreview(response, 200, 'application/pdf', material.version)
      return response.blob()
    },
    timeoutMs: 45000,
    signal,
  })
}

export async function downloadMaterial(token, courseId, material) {
  const blob = await fetchMaterialFile(token, courseId, material)
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = material.filename
  link.click()
  URL.revokeObjectURL(url)
}

function rejectPreview(response, message, code = 502) {
  response.body?.cancel().catch(() => {})
  throw new ApiError(message, code)
}

function checkPreview(response, status, type, version) {
  if (response.status !== status) {
    rejectPreview(response, '服务器未返回预期的预览内容，请下载原件查看。')
  }
  const actual = response.headers.get('X-Material-Version')
  if ((actual !== null || status === 206) && actual !== String(version)) {
    rejectPreview(response, '资料版本已变化，请刷新后重新打开。', 409)
  }
  if (response.headers.get('Content-Type')?.split(';')[0].trim().toLowerCase() !== type) {
    rejectPreview(response, '未收到预期的预览内容，请下载原件查看。')
  }
}

export const chunkSize = 256 * 1024

export function readPdf(token, row, signal, eventId, range) {
  const query = new URLSearchParams({ version: row.version })
  if (eventId) query.set('eventId', eventId)
  const endpoint = range ? 'file' : 'first-page'
  return request({
    url: coursePath(row.courseId, `/materials/${encodeURIComponent(row.id)}/${endpoint}?${query}`),
    token, signal, timeoutMs: 45000,
    range: range && `bytes=${range.begin}-${range.end - 1}`,
    async readBinary(response) {
      if (!range) {
        if (response.status === 204) return null
        checkPreview(response, 200, 'image/jpeg', row.version)
        return response.blob()
      }
      const header = response.headers.get('Content-Range') || ''
      if (response.status === 416) {
        const size = /^bytes \*\/(\d+)$/.exec(header)?.[1]
        rejectPreview(response, `读取范围无效（文件共 ${size || '未知'} 字节），请重新打开。`, 416)
      }
      checkPreview(response, 206, 'application/pdf', row.version)
      const [, start, last, total] = /^bytes (\d+)-(\d+)\/(\d+)$/.exec(header)?.map(Number) || []
      if (!Number.isSafeInteger(total) || start !== range.begin || last < start ||
          last !== Math.min(range.end, total) - 1 || (range.total != null && total !== range.total)) {
        rejectPreview(response, 'PDF 分段范围异常，请重新打开。')
      }
      const bytes = new Uint8Array(await response.arrayBuffer())
      if (bytes.length !== last - start + 1) throw new ApiError('PDF 分段不完整，请重新打开。', 502)
      return { bytes, total }
    },
  })
}
