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
  { id: 'wrong', name: '错题' }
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
    status = info?.statusBarHeight ?? status
    const capsule = wx.getMenuButtonBoundingClientRect?.()
    if (capsule?.height) rowHeight = Math.max(rowHeight, capsule.bottom - status + Math.max(4, capsule.top - status))
  } catch {
    // Keep the device-safe defaults when the simulator omits window metrics.
  }
  return { status, rowHeight }
  // #endif
  // #ifndef MP-WEIXIN
  return { status: 0, rowHeight: 46 }
  // #endif
}
