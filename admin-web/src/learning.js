import { listCourseMaterials } from './api/materials.js'
import { listPracticeAttempts } from './api/practice.js'
import { listQaRecords } from './api/qa.js'
import { getCourseStatistics, listMaterialStatistics } from './api/statistics.js'

const PAGE = 100
const MAX_PAGES = 20

export const answerStatusText = {
  generated: '已生成，附来源',
  retrieval_only: '仅返回原文',
  no_evidence: '未找到依据',
  sources_changed: '来源已变更',
}

const answerReasons = {
  unconfigured: '提问时尚未配置回答生成模型',
  timeout: '模型响应超时',
  provider_error: '模型服务异常',
  interrupted: '模型请求中断',
  invalid_request: '模型请求参数无效',
  invalid_response: '模型返回的内容未通过校验',
  invalid_citation: '模型回答中的引用未通过校验',
  insufficient_evidence: '检索到的原文不足以支持回答',
  no_evidence: '课程资料中未检索到有效依据',
  sources_changed: '来源资料的内容或可见状态已变更',
}

export function answerReasonLabel(reason) {
  return Object.hasOwn(answerReasons, reason) ? answerReasons[reason] : '暂无该原因的说明'
}

const feedbackText = {
  helpful: '有帮助',
  unhelpful: '没有帮助',
}

export function feedbackLabel(value) {
  if (!value) return '未反馈'
  return feedbackText[value] || value
}

export function periodStart(period, now = Date.now()) {
  if (!period || period === '全部') return null
  if (period === '近 7 天') return now - 7 * 86400000
  if (period === '近 30 天') return now - 30 * 86400000
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: 'numeric',
  }).formatToParts(new Date(now))
  const year = Number(parts.find((part) => part.type === 'year').value)
  const month = Number(parts.find((part) => part.type === 'month').value)
  if (month >= 9) return Date.parse(`${year}-09-01T00:00:00+08:00`)
  if (month >= 2) return Date.parse(`${year}-02-01T00:00:00+08:00`)
  return Date.parse(`${year - 1}-09-01T00:00:00+08:00`)
}

export function beijingDateTime(ms) {
  const parts = new Intl.DateTimeFormat('en-US', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(new Date(ms))
  const pick = (type) => parts.find((part) => part.type === type).value
  return `${pick('year')}-${pick('month')}-${pick('day')}T${pick('hour')}:${pick('minute')}:${pick('second')}`
}

export function periodRange(period, now = Date.now()) {
  const start = periodStart(period, now)
  return {
    from: beijingDateTime(start == null ? Date.parse('2020-01-01T00:00:00+08:00') : start),
    until: beijingDateTime(now),
  }
}

export function accuracyText(percent) {
  if (percent == null || Number.isNaN(Number(percent))) return '暂无数据'
  return `${Number(percent).toFixed(1)}%`
}

export function formatWhen(value) {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '—'
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    month: 'numeric',
    day: 'numeric',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).format(date)
}

export function sourceLabel(source) {
  if (!source) return '—'
  const parts = [source.filename]
  if (source.pageNumber) parts.push(`第 ${source.pageNumber} 页`)
  if (source.slideNumber) parts.push(`幻灯片 ${source.slideNumber}`)
  if (source.sheetName) parts.push(source.sheetName)
  if (source.cellRange) parts.push(source.cellRange)
  if (source.heading) parts.push(source.heading)
  if (source.paragraphStart) {
    parts.push(source.paragraphEnd && source.paragraphEnd !== source.paragraphStart
      ? `第 ${source.paragraphStart}–${source.paragraphEnd} 段`
      : `第 ${source.paragraphStart} 段`)
  }
  return parts.filter(Boolean).join(' · ') || '—'
}

function normalizeQuestion(text) {
  return (text || '').trim().replace(/\s+/g, ' ')
}

function percent(part, total) {
  if (!total) return 0
  return Math.round((part / total) * 100)
}

function inRange(time, start, end) {
  const value = typeof time === 'number' ? time : Date.parse(time)
  if (!Number.isFinite(value)) return false
  if (start != null && value < start) return false
  return value < end
}

async function listAllRecords(token, courseId, signal) {
  const items = []
  let page = 1
  let total = 0
  do {
    const result = await listQaRecords(token, courseId, { page, pageSize: PAGE }, signal)
    const data = result.data || {}
    const batch = Array.isArray(data.items) ? data.items : []
    total = Number(data.total) || 0
    items.push(...batch)
    page += 1
    if (batch.length === 0) break
  } while (items.length < total && page <= MAX_PAGES)
  return items
}

const tones = ['#161513', '#7a7266', '#d4cbb8']

export function presentOfficial(statistics, materials) {
  let visitCount = 0
  let submissionCount = 0
  let answeredCount = 0
  let correctCount = 0
  const hotMap = new Map()
  for (const row of statistics) {
    visitCount += Number(row.visitCount) || 0
    const practice = row.practice || {}
    submissionCount += Number(practice.submissionCount) || 0
    answeredCount += Number(practice.answeredCount) || 0
    correctCount += Number(practice.correctCount) || 0
    for (const item of row.hotQuestions || []) {
      const question = normalizeQuestion(item.question)
      if (!question) continue
      hotMap.set(question, (hotMap.get(question) || 0) + (Number(item.count) || 0))
    }
  }
  const hotTotal = [...hotMap.values()].reduce((sum, count) => sum + count, 0)
  const hot = [...hotMap.entries()]
    .map(([question, count]) => ({ question, count, share: percent(count, hotTotal) }))
    .sort((a, b) => b.count - a.count || a.question.localeCompare(b.question, 'zh'))
  const ranked = [...materials]
    .map((row) => ({
      ...row,
      visitCount: Number(row.visitCount) || 0,
      favoriteCount: Number(row.favoriteCount) || 0,
    }))
    .sort((a, b) => b.visitCount - a.visitCount
      || String(a.filename).localeCompare(String(b.filename), 'zh'))
  const visitTotal = ranked.reduce((sum, row) => sum + row.visitCount, 0)
  const decorate = (row, index) => ({
    ...row,
    share: percent(row.visitCount, visitTotal),
    tone: tones[index % tones.length],
  })
  const viewed = ranked.filter((row) => row.visitCount > 0)
  const materialRows = viewed.slice(0, 5).map(decorate)
  const allMaterials = ranked.map(decorate)
  return {
    visitCount,
    submissionCount,
    answeredCount,
    correctCount,
    accuracyPercent: answeredCount === 0 ? null : (100 * correctCount) / answeredCount,
    hot,
    materials: materialRows,
    allMaterials,
    materialVisits: visitTotal,
    hasMaterials: ranked.length > 0,
    lead: materialRows[0] || null,
  }
}

export function materialDonut(items) {
  const parts = (items || []).filter((item) => item.share > 0)
  if (!parts.length) return 'rgba(22, 21, 19, 0.06)'
  let cursor = 0
  const stops = parts.map((item) => {
    const start = cursor
    cursor += item.share
    return `${item.tone} ${start}% ${cursor}%`
  })
  if (cursor < 100) stops.push(`rgba(22, 21, 19, 0.06) ${cursor}% 100%`)
  return `conic-gradient(${stops.join(', ')})`
}

export async function loadLearning(token, courses, signal, period = '本学期') {
  const attempts = []
  const records = []
  const failedMaterials = []
  const statistics = []
  const materialUsage = []
  const failures = []
  const range = periodRange(period)
  await Promise.all(courses.map(async (course) => {
    try {
      const [practice, qa, materials, courseStats, usage] = await Promise.all([
        listPracticeAttempts(token, course.id, signal),
        listAllRecords(token, course.id, signal),
        listCourseMaterials(token, course.id, signal),
        getCourseStatistics(token, course.id, range.from, range.until, signal),
        listMaterialStatistics(token, course.id, signal),
      ])
      for (const attempt of Array.isArray(practice.data) ? practice.data : []) {
        attempts.push({ ...attempt, courseName: attempt.courseName || course.name })
      }
      for (const record of qa) {
        records.push({ ...record, courseId: course.id, courseName: course.name })
      }
      for (const material of Array.isArray(materials.data) ? materials.data : []) {
        if (material.parseStatus === 'FAILED') {
          failedMaterials.push({ ...material, courseId: course.id, courseName: course.name })
        }
      }
      if (courseStats.data) statistics.push({ ...courseStats.data, courseId: course.id, courseName: course.name })
      for (const row of Array.isArray(usage.data) ? usage.data : []) {
        materialUsage.push({ ...row, courseName: course.name })
      }
    } catch (error) {
      if (error.code === 401 || error.name === 'AbortError') throw error
      failures.push(error.message || '学习记录加载失败')
    }
  }))
  return { attempts, records, failedMaterials, statistics, materialUsage, failures, loadedPeriod: period }
}

export function summarizeLearning(bundle, period) {
  if (!bundle) return null
  const start = periodStart(period)
  const end = Date.now()
  const attempts = bundle.attempts.filter((item) => inRange(item.createdAt, start, end))
  const records = bundle.records.filter((item) => inRange(item.createdAt, start, end))

  const chapterMap = new Map()
  let correctSum = 0
  let totalSum = 0
  for (const attempt of attempts) {
    correctSum += attempt.correct || 0
    totalSum += attempt.total || 0
    const title = attempt.chapterTitle || '全部章节'
    const bucket = chapterMap.get(title) || { chapter: title, correct: 0, total: 0, attempts: 0 }
    bucket.correct += attempt.correct || 0
    bucket.total += attempt.total || 0
    bucket.attempts += 1
    chapterMap.set(title, bucket)
  }
  const mean = totalSum ? Math.round((100 * correctSum) / totalSum) : null
  const chapters = [...chapterMap.values()].map((row) => {
    const rate = row.total ? Math.round((100 * row.correct) / row.total) : 0
    return { chapter: row.chapter, rate, attempts: row.attempts, delta: mean == null ? 0 : rate - mean }
  }).sort((a, b) => a.rate - b.rate || a.chapter.localeCompare(b.chapter, 'zh'))
  const weak = chapters.length ? chapters[0] : null

  const counts = { generated: 0, retrieval_only: 0, no_evidence: 0, sources_changed: 0 }
  const hotMap = new Map()
  for (const record of records) {
    const status = record.originalStatus
    if (counts[status] != null) counts[status] += 1
    const question = normalizeQuestion(record.question)
    if (!question) continue
    const bucket = hotMap.get(question) || { question, count: 0, missing: 0, grounded: 0 }
    bucket.count += 1
    if (status === 'generated') bucket.grounded += 1
    if (status === 'no_evidence' || status === 'sources_changed') bucket.missing += 1
    hotMap.set(question, bucket)
  }
  const questionTotal = records.length
  const hot = [...hotMap.values()]
    .sort((a, b) => b.count - a.count || a.question.localeCompare(b.question, 'zh'))
    .slice(0, 4)
    .map((item) => ({
      question: item.question,
      count: item.count,
      share: percent(item.count, questionTotal),
      missing: item.missing > 0 && item.missing >= item.grounded,
    }))
  const hotCount = hot.reduce((sum, item) => sum + item.count, 0)
  const ungroundedCount = counts.no_evidence + counts.sources_changed

  const students = new Map()
  for (const attempt of attempts) {
    const name = attempt.studentUsername || '未知学生'
    const bucket = students.get(name) || { name, correct: 0, total: 0, latest: 0, recent: '', attempts: [] }
    bucket.correct += attempt.correct || 0
    bucket.total += attempt.total || 0
    bucket.attempts.push(attempt)
    if ((attempt.createdAt || 0) >= bucket.latest) {
      bucket.latest = attempt.createdAt || 0
      bucket.recent = `${attempt.chapterTitle || attempt.courseName || '练习'}，${formatWhen(attempt.createdAt)}`
    }
    students.set(name, bucket)
  }
  const studentRows = [...students.values()].map((row) => ({
    ...row,
    rateValue: row.total ? Math.round((100 * row.correct) / row.total) : 0,
    rate: row.total ? `${Math.round((100 * row.correct) / row.total)}%` : '暂无数据',
  })).sort((a, b) => a.rateValue - b.rateValue || a.name.localeCompare(b.name, 'zh'))

  return {
    accuracyKnown: totalSum > 0,
    mean,
    chapters,
    weak,
    exercises: attempts.length,
    questions: questionTotal,
    counts,
    groundedRate: percent(counts.generated, questionTotal),
    ungroundedCount,
    ungroundedRate: percent(ungroundedCount, questionTotal),
    retrievalCount: counts.retrieval_only,
    hot,
    hotShare: percent(hotCount, questionTotal),
    missingHot: hot.find((item) => item.missing) || null,
    students: studentRows,
    weakStudent: studentRows.length ? studentRows[0] : null,
    failedMaterials: bundle.failedMaterials,
    official: presentOfficial(bundle.statistics || [], bundle.materialUsage || []),
  }
}
