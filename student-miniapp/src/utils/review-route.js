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
  return reviewUrl(id, reviewTool(options))
}

function reviewUrl(id, tool) {
  const tail = tool === 'mistakes' ? '&book=quiz' : '&tool=' + tool
  return '/pages/courses/detail?id=' + id + '&tab=review' + tail
}

// uni-app page options describe how a page opened. Track later tab choices
// on that page only, including an explicit exit from a review deep link.
const selections = new WeakMap()

function courseOptions(page) {
  const route = page?.route || page?.$page?.route
  const options = page?.options ?? page?.$page?.options
  if (route?.replace(/^\//, '') === 'pages/courses/detail' && /^[1-9]\d*$/.test(options?.id)) return options
}

export function syncReviewRoute(courseId, tab, tool, pages = getCurrentPages()) {
  const page = pages[pages.length - 1]
  const options = courseOptions(page)
  if (!options || String(options.id) !== String(courseId)) return
  const selection = tab === 'review' ? reviewTool({ tool }) : null
  selections.set(page, selection)

  // #ifdef H5
  // RouterHistory.replace keeps uni-app's page id and back stack intact,
  // without remounting the course or scrolling away from the selected tool.
  const history = page.$router?.options?.history
  if (history) {
    const url = selection ? reviewUrl(options.id, selection)
      : '/pages/courses/detail?id=' + options.id + (tab === 'practice' ? '&tab=practice' : '')
    if (history.location !== url) history.replace(url)
  }
  // #endif
}

export function expiredLoginUrl(pages) {
  const login = '/pages/login/index?expired=1'
  const page = pages?.[pages.length - 1]
  const options = courseOptions(page)
  if (!options) return login
  const selection = selections.has(page) ? selections.get(page) : options.tab === 'review' && reviewTool(options)
  return selection ? login + '&reviewCourse=' + options.id + '&tool=' + selection : login
}
