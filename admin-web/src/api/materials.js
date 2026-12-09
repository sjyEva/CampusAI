import request from './request.js'

function coursePath(courseId, path) {
  return `/campusai/courses/${encodeURIComponent(courseId)}/rag${path}`
}

export function listCourseMaterials(token, courseId, signal) {
  return request({ url: coursePath(courseId, '/materials'), token, signal })
}

export function uploadMaterial(token, courseId, file, chapterId) {
  const body = new FormData()
  body.append('file', file)
  const chapter = encodeURIComponent(chapterId)
  return request({
    url: coursePath(courseId, `/materials?chapterId=${chapter}`),
    method: 'post',
    token,
    body,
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

export function replaceMaterial(token, courseId, material, file) {
  const body = new FormData()
  body.append('file', file)
  const version = encodeURIComponent(material.version)
  return request({
    url: coursePath(courseId, `/materials/${encodeURIComponent(material.id)}?version=${version}`),
    method: 'put',
    token,
    body,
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

export async function downloadMaterial(token, courseId, material) {
  const version = encodeURIComponent(material.version)
  const blob = await request({
    url: coursePath(courseId, `/materials/${encodeURIComponent(material.id)}/file?version=${version}`),
    token,
    responseType: 'blob',
  })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = material.filename
  link.click()
  URL.revokeObjectURL(url)
}
