import { courseRead } from './request.js'

const timeoutMs = 45000

export function getCourseStatistics(token, courseId, from, until, signal) {
  const params = new URLSearchParams({ from, until })
  return courseRead({
    url: `/campusai/courses/${encodeURIComponent(courseId)}/statistics?${params}`,
    token,
    signal,
    timeoutMs,
  })
}

export function listMaterialStatistics(token, courseId, signal) {
  return courseRead({
    url: `/campusai/courses/${encodeURIComponent(courseId)}/materials/statistics`,
    token,
    signal,
    timeoutMs,
  })
}
