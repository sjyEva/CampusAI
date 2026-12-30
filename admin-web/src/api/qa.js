import request, { courseRead } from './request.js'

const timeoutMs = 45000

function recordsPath(courseId, questionId) {
  const base = `/campusai/courses/${encodeURIComponent(courseId)}/qa/records`
  return questionId ? `${base}/${encodeURIComponent(questionId)}` : base
}

export function listQaRecords(token, courseId, { page = 1, pageSize = 20, status, feedback } = {}, signal) {
  const params = new URLSearchParams({ page: String(page), pageSize: String(pageSize) })
  if (status) params.set('status', status)
  if (feedback) params.set('feedback', feedback)
  return courseRead({ url: `${recordsPath(courseId)}?${params}`, token, signal, timeoutMs })
}

export function getQaRecord(token, courseId, questionId, signal) {
  return request({ url: recordsPath(courseId, questionId), token, signal, timeoutMs })
}
