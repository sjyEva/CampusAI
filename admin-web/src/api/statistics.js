import request from './request.js'

const timeoutMs = 45000

export function getCourseStatistics(token, courseId, from, until, signal) {
  const params = new URLSearchParams({ from, until })
  return request({
    url: `/campusai/courses/${encodeURIComponent(courseId)}/statistics?${params}`,
    token,
    signal,
    timeoutMs,
  })
}

export function listMaterialStatistics(token, courseId, signal) {
  return request({
    url: `/campusai/courses/${encodeURIComponent(courseId)}/materials/statistics`,
    token,
    signal,
    timeoutMs,
  })
}
