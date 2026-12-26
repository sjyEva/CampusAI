import { materialUrl } from '../api/study.js'

const usageGuideKey = 'CampusAI-UsageGuide-Seen'
const usageGuideVersion = 7
let guideSeenInSession = false
let guideHomeStep = 0

export const rehearsalModules = [
  { id: 'join', name: '添加课程', start: 'catalog', total: 3 },
  { id: 'materials', name: '资料与收藏', start: 'materials', total: 2 },
  { id: 'assistant', name: '问答与引用', start: 'launcher', total: 3 },
  { id: 'practice', name: '练习与错题', start: 'quiz', total: 3 },
  { id: 'feedback', name: '教师反馈', start: 'feedbackTab', total: 2 }
]

export const courseTabs = [
  { id: 'materials', name: '课程资料' },
  { id: 'practice', name: '课后练习' },
  { id: 'feedback', name: '教师反馈' }
]

export const practiceRecordTabs = [
  { id: 'practice', name: '作答记录' },
  { id: 'wrong', name: '课后错题' }
]

export function needsUsageGuide() {
  if (guideSeenInSession) return false
  try { return uni.getStorageSync(usageGuideKey) !== usageGuideVersion }
  catch { return true }
}

export function usageGuideHomeStep() {
  return guideHomeStep
}

export function queueUsageGuideHomeStep(step) {
  if (needsUsageGuide()) guideHomeStep = step
}

export function markUsageGuideSeen() {
  guideSeenInSession = true
  guideHomeStep = 0
  try { uni.setStorageSync(usageGuideKey, usageGuideVersion) }
  catch { /* A storage error should still allow dismissal for this session. */ }
}

export function tell(error) {
  const title = typeof error === 'string' ? error : error?.message || '操作未完成，请重试'
  if (title === '已取消选择') return
  uni.showToast({ title, icon: 'none' })
}

export function navigate(url, success) {
  uni.navigateTo({ url, success, fail: () => tell('无法打开页面，请返回后再试') })
}

const homeUrl = '/pages/courses/index'

export function backToPrevious(fallback = homeUrl) {
  uni.navigateBack({ delta: 1, fail: () => replacePage(fallback) })
}

function replacePage(url) {
  if (url === homeUrl) uni.reLaunch({ url })
  else uni.redirectTo({ url, fail: () => uni.reLaunch({ url }) })
}

function pageRoute(page) {
  return String(page.route || page.$page?.route || '').replace(/^\//, '')
}

function pageCourseId(page) {
  const id = page.options?.id ?? page.$page?.options?.id
  if (id != null) return String(id)
  return String(page.$page?.fullPath || '').match(/[?&]id=([^&#]+)/)?.[1] || ''
}

export function returnToCoursePractice(courseId, pages = getCurrentPages()) {
  const url = '/pages/courses/detail?id=' + encodeURIComponent(courseId) + '&tab=practice'
  // A practice record opened from an existing course should reveal that exact page.
  const previous = pages[pages.length - 2]
  if (previous && pageRoute(previous) === 'pages/courses/detail' && pageCourseId(previous) === String(courseId)) {
    backToPrevious(url)
  } else replacePage(url)
}

export function returnToStudyHome(pages = getCurrentPages()) {
  const home = pages.findIndex(page => pageRoute(page) === 'pages/courses/index')
  const delta = pages.length - 1 - home
  if (home >= 0 && delta > 0) uni.navigateBack({ delta, fail: () => replacePage(homeUrl) })
  else if (home < 0) replacePage(homeUrl)
}

export function readEntry(entry, chunkId) {
  navigate(materialUrl(entry, chunkId))
}

export function editEntry(entry) {
  navigate('/pages/library/edit?id=' + encodeURIComponent(entry.id))
}

export function newEntry(kind, courseId) {
  navigate('/pages/library/edit?kind=' + kind + (courseId ? '&courseId=' + encodeURIComponent(courseId) : ''))
}

export function courseFilterOptions(courses, entries, pinned = null) {
  const fallback = id => id ? '课程 ' + id : '未归入课程'
  const names = new Map()
  for (const entry of entries) {
    const id = String(entry.courseId ?? '')
    if (!names.has(id)) names.set(id, entry.courseName || fallback(id))
  }
  if (pinned !== null && !names.has(pinned)) names.set(pinned, fallback(pinned))
  for (const course of courses) names.set(String(course.id), course.name)
  return [{ id: null, name: '全部课程' }, ...Array.from(names, ([id, name]) => ({ id, name }))]
}

export function navigationMetrics() {
  // #ifdef MP-WEIXIN
  let status = 20
  let rowHeight = 46
  try {
    const info = typeof wx.getWindowInfo === 'function' ? wx.getWindowInfo() : wx.getSystemInfoSync()
    if (Number.isFinite(info?.statusBarHeight) && info.statusBarHeight >= 0) status = info.statusBarHeight
    const capsule = wx.getMenuButtonBoundingClientRect?.()
    if (capsule?.height > 0 && capsule.top >= status && capsule.bottom > capsule.top) {
      rowHeight = Math.max(rowHeight, capsule.height + 2 * Math.max(4, capsule.top - status))
    }
  } catch {
    // Keep the device-safe defaults when the simulator omits window metrics.
  }
  return { status, rowHeight }
  // #endif
  // #ifndef MP-WEIXIN
  return { status: 0, rowHeight: 46 }
  // #endif
}
