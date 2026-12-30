import request from '../utils/request.js'

export function getCourses(dedupe = true) {
  return request({ url: '/campusai/courses', dedupe })
}

export function getCourse(id, visitId) {
  if (visitId) {
    return request({ url: '/campusai/courses/' + encodeURIComponent(id) + '/visits/' + encodeURIComponent(visitId), method: 'PUT' })
  }
  return request({ url: '/campusai/courses/' + encodeURIComponent(id), dedupe: true })
}

export function getChapters(id) {
  return request({ url: '/campusai/courses/' + encodeURIComponent(id) + '/chapters', dedupe: true })
}

export async function joinCourse(code) {
  const joinCode = code.trim()
  if (!joinCode || joinCode.length > 32) throw new Error('请输入 1 至 32 位课程加入码')
  const { data } = await request({ url: '/campusai/courses/join', method: 'POST', data: { joinCode } })
  if (!data?.course?.name || typeof data.alreadyJoined !== 'boolean') throw new Error('加课响应格式有误')
  return data
}
