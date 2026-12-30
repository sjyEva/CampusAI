import { studentRequest } from './session.js'
import { demoReviewSources, sourceLocation, studySource } from './study.js'
import { listWrongQuestions } from './learning.js'
import { demoReview } from './demo-review.js'
import { savePersonalEntry } from './workspace.js'

const actions = ['outline', 'notes', 'quiz', 'plan', 'mistakes', 'mistake']
const nonempty = value => typeof value === 'string' && !!value.trim()

export function planOptions(days, minutes, goal = '') {
  const number = Number(days)
  const minutesPerDay = Number(minutes)
  if (!Number.isInteger(number) || number < 1 || number > 14) throw new Error('复习天数需为 1 至 14 的整数')
  if (!Number.isInteger(minutesPerDay) || minutesPerDay < 10 || minutesPerDay > 240) {
    throw new Error('每日时长需为 10 至 240 分钟的整数')
  }
  if (goal.trim().length > 100) throw new Error('复习目标最多 100 字')
  return { days: number, minutesPerDay, ...(goal.trim() ? { goal: goal.trim() } : {}) }
}

async function localReview(session, course, action, data) {
  const sources = demoReviewSources(session, course.id, data)
  if (action === 'outline' || action === 'quiz') return demoReview(action, sources)
  if (action !== 'mistakes' && action !== 'mistake') throw new Error('请登录学生账号使用此功能')
  const rows = await listWrongQuestions(session, course.id)
  if (action === 'mistakes') {
    return { status: rows.length ? 'personalized' : 'no_evidence', items: rows.map(({ key, item }) => ({ key, prompt: item.prompt })) }
  }
  const item = rows.find(row => row.key === data.key)?.item
  if (!item) throw Object.assign(new Error('错题记录已更新'), { code: 409 })
  return {
    status: 'no_evidence', prompt: item.prompt, selected: item.options[item.selected],
    correct: item.options[item.correct], analysis: item.explanation
  }
}

export async function requestReview(session, course, action, data = {}, onTask) {
  if (!actions.includes(action) || !['live', 'demo'].includes(session.mode)) throw new Error('当前复习功能不可用')
  const result = session.mode === 'demo' ? await localReview(session, course, action, data)
    : (await studentRequest(session, {
      url: '/campusai/courses/' + encodeURIComponent(course.id) + '/rag/study/' + action,
      method: 'POST', data, timeout: 75000, onTask
    })).data
  validateReview(course, action, result)
  return result
}

function validateReview(course, action, result) {
  const invalid = () => { throw new Error('复习内容格式有误，请重试') }
  if (!result || !['generated', 'extractive', 'personalized', 'no_evidence'].includes(result.status)) invalid()
  const check = source => {
    if (!source?.chunkId || !source.materialId || !source.version || !source.filename ||
        String(source.courseId) !== String(course.id)) invalid()
  }
  if (action === 'mistake') {
    if (!nonempty(result.prompt)) invalid()
    if (result.source) check(result.source)
    return
  }
  if (result.status === 'no_evidence') return
  const field = { outline: 'topics', notes: 'notes', quiz: 'questions', plan: 'days', mistakes: 'items' }[action]
  const rows = result[field]
  if (!Array.isArray(rows) || (!rows.length && action !== 'mistakes')) invalid()
  for (const row of rows) {
    if (!row) invalid()
    if (action === 'plan') {
      if (!row.day || !Array.isArray(row.tasks) || row.tasks.some(task => !task?.title || !(task.minutes > 0))) invalid()
    } else if (action === 'mistakes') {
      if (!row.key || !nonempty(row.prompt)) invalid()
    } else {
      check(row.source)
      if (action === 'quiz') {
        if (!nonempty(row.prompt) || !Array.isArray(row.options) || row.options.length < 2 || row.options.length > 4 ||
            !row.options.every(nonempty) || !Number.isInteger(row.correct) ||
            row.correct < 0 || row.correct >= row.options.length) invalid()
      } else if (!nonempty(row.title) || !nonempty(row.summary)) invalid()
    }
  }
}

export function outlineRows(topics) {
  const groups = new Map()
  for (const item of topics) {
    const chapter = item.chapterTitle?.trim()
    const key = chapter ? 'chapter:' + chapter : 'material:' + item.source.materialId
    if (!groups.has(key)) groups.set(key, [])
    const rows = groups.get(key)
    rows.push({ ...item, group: rows.length ? '' : chapter || item.source.filename })
  }
  return [...groups.values()].flat()
}

// A clipped title such as “其中 1 和 14” needs a complete clause when folded.
// Use only wording already present in the card.
function noteHeading({ title, summary }) {
  if (/^(其中|例如|比如|此时|此处)/.test(title)) {
    const lead = summary.split(/[，。；！？]/, 1)[0].trim()
    if (lead && lead.length <= 32) return lead
  }
  if (title.length <= 3 && summary.startsWith(title)) {
    const subject = summary.match(/^([^，。；！？]{3,16}?)(?:应当|应记录|应包含|需要|包括|是指|用于|通过|必须)/)?.[1]
    if (subject) return subject
  }
  return title
}

// Material outlines and question notes have the same card format. Keep one
// ordered draft for both rendering and saving, independent of folded sections.
export function reviewNoteDraft(data, scope) {
  return {
    status: data.status, partial: data.partial,
    title: data.title || scope + ' · 复习笔记',
    notes: outlineRows(data.topics || data.notes).map(item => ({ ...item, title: noteHeading(item) }))
  }
}

export function scoreQuiz(questions, selections) {
  if (!questions.length || !questions.every((question, i) =>
    Number.isInteger(selections[i]) && selections[i] >= 0 && selections[i] < question.options.length)) return null
  return questions.filter((question, i) => question.correct === selections[i]).length
}

// Check every cited chunk before restoring a hidden panel or persisting a draft.
// No cached text is rendered while the account, publication or version is uncertain.
export async function verifyReviewSources(session, course, result) {
  const rows = result.topics || result.notes || result.questions || [result]
  const sources = new Map()
  for (const { source } of rows) {
    if (!source?.chunkId || String(source.courseId) !== String(course.id)) throw new Error('引用不属于当前课程')
    const key = JSON.stringify([source.chunkId, source.materialId, source.version])
    sources.set(key, source)
  }
  if (!sources.size) throw new Error('引用已失效')
  await Promise.all([...sources.values()].map(async source => {
    const fresh = await studySource(session, course, source.chunkId, source)
    if (source.text !== fresh.text || source.filename !== fresh.filename) {
      throw Object.assign(new Error('引用内容已变化'), { code: 409 })
    }
  }))
}

export async function saveReviewNotes(session, course, result, current) {
  await verifyReviewSources(session, course, result)
  if (!current()) return
  const text = result.notes.map(({ group, title, summary, quote, source }, i) => [
    group && '【' + group + '】',
    (i + 1) + '. ' + title, summary, quote && quote !== summary ? '「' + quote + '」' : '',
    '来源 · ' + source.filename + ' · ' + sourceLocation(source) + ' · 版本 ' + source.version
  ].filter(Boolean).join('\n')).join('\n\n')
  return savePersonalEntry(session, {
    kind: 'note', category: '复习笔记', courseId: course.id, courseName: course.name,
    name: (result.title || course.name + '复习笔记').slice(0, 100), text
  })
}
