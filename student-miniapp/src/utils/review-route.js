// Login may carry an in-app review destination, never a raw redirect URL.
export function reviewTool(options) {
  if (options?.book === 'quiz') return 'mistakes'
  return ['quiz', 'mistakes', 'plan'].includes(options?.tool) ? options.tool : 'notes'
}

export function reviewLoginUrl(courseId, tool) {
  return '/pages/login/index?reviewCourse=' + encodeURIComponent(courseId) + '&tool=' + reviewTool({ tool })
}

export function reviewDestination(options, courses) {
  const id = String(options?.reviewCourse ?? '')
  if (!/^[1-9]\d*$/.test(id) || !courses.some(course => String(course.id) === id)) return '/pages/courses/index'
  const tool = reviewTool(options)
  const tail = tool === 'mistakes' ? '&book=quiz' : '&tool=' + tool
  return '/pages/courses/detail?id=' + id + '&tab=review' + tail
}

export function expiredLoginUrl(pages) {
  const login = '/pages/login/index?expired=1'
  const page = pages?.[pages.length - 1]
  const route = page?.route || page?.$page?.route
  const options = page?.options ?? page?.$page?.options
  if (route !== 'pages/courses/detail' || options?.tab !== 'review' || !/^[1-9]\d*$/.test(options.id)) return login
  return login + '&reviewCourse=' + options.id + '&tool=' + reviewTool(options)
}
