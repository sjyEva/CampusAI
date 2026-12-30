import request, { ApiError } from './request.js'
import { locationOf } from './lesson.js'

function base(courseId) {
  if (!/^[1-9]\d*$/.test(String(courseId))) throw new ApiError('请选择一门负责课程', 400)
  return `/campusai/courses/${courseId}/rag`
}

export async function generateWeekly(token, courseId, signal) {
  const url = base(courseId)
  if (!token?.trim()) throw new ApiError('请先登录', 401)
  const { data } = await request({
    url: `${url}/teaching-weekly`, method: 'post', data: {}, token, signal, timeoutMs: 45000,
  })
  if (!Array.isArray(data?.topics) || !Number.isInteger(data.minPeople) || data.minPeople < 3 ||
    data.topics.some(t => !t?.title?.trim?.() || !Number.isInteger(t.people) || t.people < data.minPeople)) {
    throw new ApiError('共性问题数据不完整，请刷新选题。', 502)
  }
  return data
}

export function describeLocation(source) {
  if (!source) return '未定位到可核对的资料'
  return locationOf({ ...source, pageNumber: source.page, slideNumber: source.slide,
    sheetName: source.sheet, paragraphStart: source.paragraph })
}
