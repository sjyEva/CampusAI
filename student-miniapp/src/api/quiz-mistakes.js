import { getToken } from '../utils/auth.js'
import { newId } from '../utils/files.js'
import { scoreQuiz } from './review.js'
import { demoCourseList, studySource } from './study.js'
import { getWorkspace } from './workspace.js'

// This book is local practice, independent of both grades and opt-in learning memory.
const limit = 50
export const mistakeCauses = Object.freeze(['概念混淆', '漏看条件', '记不清', '审题失误'])

function storageKey(session, course) {
  if (session?.mode === 'demo' && session.owner === 'demo' && !session.token && !getToken()) {
    const id = course?.id
    if (!['string', 'number'].includes(typeof id) ||
        !demoCourseList(getWorkspace(session)).some(item => String(item.id) === String(id))) {
      throw new Error('课程不存在或无访问权限')
    }
    return 'CampusAI-DemoQuizMistakes-v1:' + id
  }
  if (session?.mode !== 'live' || !session.owner || !session.token || session.token !== getToken() || !course?.id) {
    throw Object.assign(new Error('登录状态已变化，请重新进入课程'), { code: 401 })
  }
  return 'CampusAI-QuizMistakes-v1:' + session.owner + ':' + course.id
}

function read(session, course) {
  const rows = uni.getStorageSync(storageKey(session, course)) || []
  if (!Array.isArray(rows)) throw new Error('无法读取本机自测错题')
  return rows.filter(row => row?.id && row.source?.chunkId && row.source.materialId && row.source.version &&
    String(row.source.courseId) === String(course.id) && typeof row.prompt === 'string' &&
    Array.isArray(row.options) && typeof row.options[row.selected] === 'string' &&
    typeof row.options[row.correct] === 'string' && row.selected !== row.correct)
    // An existing v1 entry represents at least one missed question.
    .map(row => ({
      ...row,
      wrongCount: Number.isSafeInteger(row.wrongCount) && row.wrongCount > 0 ? row.wrongCount : 1,
      cause: mistakeCauses.includes(row.cause) ? row.cause : ''
    }))
}

function write(session, course, rows) {
  const key = storageKey(session, course)
  try {
    uni.setStorageSync(key, rows.slice(0, limit))
  } catch {
    throw new Error('本机自测错题未更新，请检查可用空间')
  }
}

// Never use an option's position as identity: the backend shuffles the choices.
function sameExercise(a, b) {
  return a.source.chunkId === b.source.chunkId && a.source.materialId === b.source.materialId &&
    a.source.version === b.source.version && a.prompt === b.prompt
}

export function saveQuizAttempts(session, course, questions, picks) {
  if (scoreQuiz(questions, picks) === null) throw new Error('请先完成全部自测题')
  let rows = read(session, course)
  const before = rows.length
  let corrected = 0
  for (const [index, q] of questions.entries()) {
    const { chunkId, courseId, materialId, version } = q.source
    if (!chunkId || !materialId || !version || String(courseId) !== String(course.id)) {
      throw new Error('该题的出处不属于当前课程')
    }
    const previous = rows.find(row => sameExercise(row, q))
    const latest = rows.filter(row => !sameExercise(row, q))
    if (picks[index] !== q.correct) {
      latest.unshift({
        id: newId(), prompt: q.prompt, options: [...q.options], selected: picks[index],
        correct: q.correct, explanation: q.explanation, quote: q.quote,
        source: { chunkId, courseId, materialId, version },
        wrongCount: (previous?.wrongCount || 0) + 1, cause: previous?.cause || ''
      })
    } else if (rows.length !== latest.length) corrected++
    rows = latest
  }
  if (rows.length || before) write(session, course, rows)
  return corrected
}

export function quizMistakeIds(session, course, { repeatedOnly = false } = {}) {
  return read(session, course).filter(item => !repeatedOnly || item.wrongCount >= 2).map(item => item.id)
}

// The overview exposes counts and fixed labels only. Question text needs a current source check.
export function quizMistakeStats(session, course) {
  const rows = read(session, course)
  let topCause = '', topCount = 0
  for (const cause of mistakeCauses) {
    const count = rows.filter(item => item.cause === cause).length
    if (count > topCount) {
      topCause = cause
      topCount = count
    }
  }
  return { total: rows.length, repeated: rows.filter(item => item.wrongCount >= 2).length, topCause, topCount }
}

function current(rows, id) {
  const row = rows.find(item => item.id === id)
  if (!row) throw new Error('本机错题已变更，请刷新')
  return row
}

export function setQuizCause(session, course, id, cause) {
  if (cause !== '' && !mistakeCauses.includes(cause)) throw new Error('请选择有效的错因')
  const rows = read(session, course)
  current(rows, id).cause = cause
  write(session, course, rows)
  return cause
}

// Only the outcome of free recall is stored. Keep the original choices for later comparison.
export function gradeRecall(session, course, id, correct) {
  if (typeof correct !== 'boolean') throw new Error('请先核对本次作答')
  const rows = read(session, course)
  const row = current(rows, id)
  if (correct) {
    write(session, course, rows.filter(item => item.id !== id))
    return 0
  }
  row.wrongCount++
  write(session, course, rows)
  return row.wrongCount
}

export async function loadQuizMistake(session, course, id) {
  const row = current(read(session, course), id)
  // Show only item numbers until studySource confirms enrollment and the current version.
  const source = await studySource(session, course, row.source.chunkId, row.source)
  if (row.quote && !source.text?.includes(row.quote)) {
    throw Object.assign(new Error('引用内容已变化'), { code: 409 })
  }
  const { cause, wrongCount } = current(read(session, course), id)
  return { ...row, source, cause, wrongCount }
}

export function removeQuizMistake(session, course, id) {
  write(session, course, read(session, course).filter(item => item.id !== id))
}
