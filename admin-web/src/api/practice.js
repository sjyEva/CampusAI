import request, { courseRead } from './request.js'

const timeoutMs = 45000

function coursePath(courseId, path) {
  return `/campusai/courses/${encodeURIComponent(courseId)}${path}`
}

export function listQuestions(token, courseId, signal) {
  return courseRead({ url: coursePath(courseId, '/questions'), token, signal, timeoutMs })
}

export function saveQuestion(token, courseId, id, form) {
  return request({
    url: id
      ? coursePath(courseId, `/questions/${encodeURIComponent(id)}`)
      : coursePath(courseId, '/questions'),
    method: id ? 'put' : 'post',
    token,
    data: form,
    timeoutMs,
  })
}

export function deleteQuestion(token, courseId, id) {
  return request({
    url: coursePath(courseId, `/questions/${encodeURIComponent(id)}`),
    method: 'delete',
    token,
    timeoutMs,
  })
}

export function listPracticeAttempts(token, courseId, signal) {
  return courseRead({
    url: coursePath(courseId, '/practice-attempts'),
    token,
    signal,
    timeoutMs,
  })
}
