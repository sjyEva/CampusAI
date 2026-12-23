import request, { ApiError } from './request.js'

function base(courseId) {
  if (!/^[1-9]\d*$/.test(String(courseId))) throw new ApiError('请选择一门负责课程', 400)
  return `/campusai/courses/${courseId}/rag`
}

export async function generateWeekly(token, courseId, signal) {
  const url = base(courseId)
  const capabilities = await request({ url: `${url}/capabilities`, token, signal, timeoutMs: 30000 })
  if (capabilities.data?.studyTools !== true) {
    throw new ApiError('本环境未启用学习工具。可先在学习统计页查看课程数据。', 400)
  }
  const { data } = await request({
    url: `${url}/teaching-weekly`, method: 'post', data: {}, token, signal, timeoutMs: 45000,
  })
  if (!data || !Array.isArray(data.topics)) throw new ApiError('周报数据不完整，请重新生成', 502)
  return data
}

export function describeLocation(source) {
  if (!source) return '未定位到可核对的资料'
  const places = []
  if (source.page) places.push(`第 ${source.page} 页`)
  if (source.slide) places.push(`第 ${source.slide} 张幻灯片`)
  if (source.sheet) places.push(source.sheet)
  if (source.paragraph) places.push(`第 ${source.paragraph} 段`)
  return [source.filename, `版本 ${source.version}`, ...places].join(' · ')
}
