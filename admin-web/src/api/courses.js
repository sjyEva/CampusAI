import request, { courseRead } from './request.js'

export function listCourses(token, signal) {
  return request({ url: '/campusai/courses', token, signal })
}

export function getCourse(token, id, signal) {
  return request({ url: `/campusai/courses/${encodeURIComponent(id)}`, token, signal })
}

export function listChapters(token, id, signal) {
  return courseRead({ url: `/campusai/courses/${encodeURIComponent(id)}/chapters`, token, signal })
}

export function getCourseManagement(token, id, signal) {
  return courseRead({ url: `/campusai/courses/${encodeURIComponent(id)}/management`, token, signal })
}

export function createCourse(token, form) {
  return request({ url: '/campusai/courses', method: 'post', token, data: form })
}

export function updateCourse(token, id, form) {
  return request({ url: `/campusai/courses/${encodeURIComponent(id)}`, method: 'patch', token, data: form })
}

export function deleteCourse(token, id) {
  return request({ url: `/campusai/courses/${encodeURIComponent(id)}`, method: 'delete', token })
}

export function createChapter(token, courseId, form) {
  return request({
    url: `/campusai/courses/${encodeURIComponent(courseId)}/chapters`,
    method: 'post',
    token,
    data: form,
  })
}

export function updateChapter(token, courseId, chapterId, form) {
  return request({
    url: `/campusai/courses/${encodeURIComponent(courseId)}/chapters/${encodeURIComponent(chapterId)}`,
    method: 'patch',
    token,
    data: form,
  })
}

export function deleteChapter(token, courseId, chapterId) {
  return request({
    url: `/campusai/courses/${encodeURIComponent(courseId)}/chapters/${encodeURIComponent(chapterId)}`,
    method: 'delete',
    token,
  })
}

export function rotateJoinCode(token, courseId) {
  return request({
    url: `/campusai/courses/${encodeURIComponent(courseId)}/join-code`,
    method: 'post',
    token,
  })
}
