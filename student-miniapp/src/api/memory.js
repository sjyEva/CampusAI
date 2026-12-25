import { reactive, watch, onBeforeUnmount } from 'vue'
import { studentRequest } from './session.js'
import { getToken } from '../utils/auth.js'

export const memoryKey = Symbol('courseMemory')
export const kinds = [
  { id: 'goal', label: '课程目标', hint: '例如，能独立画出用例图' },
  { id: 'minutes', label: '每日时长', hint: '每天 10 至 240 分钟' },
  { id: 'exam', label: '考试日期' },
  { id: 'preference', label: '讲解偏好', hint: '例如，先给例子，再解释概念' },
  { id: 'difficulty', label: '学习难点', hint: '例如，分不清包含关系和扩展关系' }
]

// Course dates are defined in China Standard Time, including when the device
// is travelling or the mini-program runs in a different time zone.
export function dateText() {
  const date = new Date(Date.now() + 8 * 3600000)
  const pad = n => String(n).padStart(2, '0')
  return [date.getUTCFullYear(), pad(date.getUTCMonth() + 1), pad(date.getUTCDate())].join('-')
}

export function memoryText(kind, value) {
  const text = String(value ?? '').trim().replace(/[\t\r\n]+/g, ' ')
  const limit = kind === 'goal' ? 100 : 120
  if (!text || text.length > limit) throw new Error('请填写 1 至 ' + limit + ' 个字')
  if (kind === 'minutes' && (!/^[1-9]\d{1,2}$/.test(text) || Number(text) > 240)) {
    throw new Error('每天可安排 10 至 240 分钟，请填写整数')
  }
  if (kind === 'exam') {
    if (!/^\d{4}-\d{2}-\d{2}$/.test(text) || text < dateText() || !Number.isFinite(Date.parse(text)) ||
        new Date(text).toISOString().slice(0, 10) !== text) throw new Error('请选择今天或以后的日期')
  }
  return text
}

export function planDefaults(memory, today = dateText()) {
  const active = memory?.enabled ? memory : null
  const until = (Date.parse(active?.examDate) - Date.parse(today)) / 86400000
  return {
    days: String(until >= 0 ? Math.max(1, Math.min(14, until)) : 7),
    minutes: String(active?.minutesPerDay || 30),
    goal: (active?.goal || '').slice(0, 100)
  }
}

function suggestionKey({ kind, text }) {
  // The same preference can arrive as a whole turn or a shorter quotation
  // from a regular question. Match MemorySuggestions.equivalent on the server.
  const value = kind === 'preference'
    ? text.replace(/[\s，。！、,.!]+/g, '').replace(/^(?:我|本人)(?:也|还是|还|一直|总是)?/, '').toLowerCase()
    : text.trim().replace(/\s+/g, ' ')
  return kind + ':' + value
}

// Keep each fact once. A confirmation is a deliberate choice; a newer suggestion
// for a single-value field still needs consent before it replaces a saved value.
export function mergeSuggestions(saved, proposed, previous) {
  const seen = new Set(saved.map(suggestionKey))
  return [...proposed, ...previous].filter(row => {
    const key = suggestionKey(row)
    if (seen.has(key)) return false
    seen.add(key)
    return true
  }).slice(0, 12)
}

export function memoryOverview(snapshot, today = dateText()) {
  if (!snapshot?.enabled) return []
  const lines = []
  const date = snapshot.examDate
  if (date && date >= today) {
    const days = Math.round((Date.parse(date) - Date.parse(today)) / 86400000)
    lines.push('考试日期 ' + date + (days === 0 ? ' · 今天考试' : ' · 还有 ' + days + ' 天'))
  }
  if (snapshot.minutesPerDay) lines.push('每天复习 ' + snapshot.minutesPerDay + ' 分钟')
  // The compact chat preview is independent of the full list used for recall and editing.
  for (const kind of ['difficulty', 'goal', 'preference']) {
    if (lines.length >= 3) break
    const fact = snapshot.items.find(row => row.kind === kind && row.state !== 'verified')
    if (fact) lines.push(kinds.find(entry => entry.id === kind).label + ' · ' + fact.text)
  }
  return lines
}

export function quizTopic(question) {
  const prompt = (question.prompt || question.topic || '').replace(/\s+/g, ' ').trim()
  // Include the tested term so two blanks near the end of one long passage
  // do not share an identical, truncated topic.
  const topic = prompt.includes('____') ? question.options[question.correct] + ' · ' + prompt.replace(/^按原文填空：/, '') : prompt
  return Array.from(topic).slice(0, 60).join('')
}

export function quizMemoryFields(question, correct, chapterId) {
  const chunkId = question.source?.chunkId
  const prompt = question.prompt
  const fields = { topic: quizTopic(question), correct }
  // Real sources have a UUID. The course filter is not the source's chapter:
  // submitting the same question from "all chapters" must update the same item.
  if (/^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(chunkId) && prompt?.trim()) {
    if (prompt.length > 2000) throw new Error('自测题干超过 2000 字，请重新生成题目。')
    return { ...fields, chunkId, prompt }
  }
  if (chapterId != null) fields.chapterId = Number(chapterId)
  return fields
}

async function requestMemory(session, courseId, data) {
  const { data: result } = await studentRequest(session, {
    url: '/campusai/courses/' + encodeURIComponent(courseId) + '/rag/study/memory', method: 'POST', data,
    timeout: data.action === 'extract' ? 75000 : 10000
  })
  const valid = item => kinds.some(kind => item?.kind === kind.id) && typeof item.text === 'string'
  if (typeof result?.enabled !== 'boolean' || !Number.isSafeInteger(result.revision) ||
      !Array.isArray(result.items) || !result.items.every(item => valid(item) && item.id) ||
      !Array.isArray(result.suggestions) || !result.suggestions.every(item => valid(item) && item.questionId) ||
      !Array.isArray(result.recommendations) || !result.recommendations.every(row => typeof row === 'string')) {
    throw new Error('学习记忆格式有误，请重新读取')
  }
  return result
}

// One instance per course page. Only the current, visible session owns a snapshot.
// Suggestions are ephemeral: confirming one should not discard its siblings.
export function useCourseMemory(session, course, active) {
  const state = reactive({ data: null, busy: false, extracting: 0, error: '', suggestions: [], run, dismiss, confirm, offerPreference })
  let generation = 0
  function reset() {
    generation++
    state.data = null
    state.busy = false
    state.extracting = 0
    state.error = ''
    state.suggestions = []
  }
  function dismiss(item) {
    state.suggestions = state.suggestions.filter(s => s !== item)
  }
  // Standalone preferences never get a shared QA record. The local turn ID
  // anchors their prompt in the conversation and never leaves this client.
  function offerPreference(text, turnId) {
    const item = { kind: 'preference', text, turnId }
    state.suggestions = mergeSuggestions(state.data.items, [item], state.suggestions)
    return item
  }
  async function confirm(item) {
    if (!state.data?.enabled || !state.suggestions.includes(item)) return false
    const { kind, text, questionId } = item
    const saved = item.turnId
      ? await run('confirmPreference', { text })
      : await run('save', { kind, text, questionId })
    if (saved) dismiss(item)
    return saved
  }
  async function run(action, fields = {}) {
    const owner = session()
    const courseId = course()?.id
    if (state.busy || !active() || owner?.mode !== 'live' || !courseId || !owner.token || owner.token !== getToken()) return false
    if (action !== 'read' && !state.data) return false
    const id = generation
    const current = () => id === generation && active() && owner.token === getToken() &&
      owner.token === session()?.token && owner.owner === session()?.owner && courseId === course()?.id
    const extracting = action === 'extract'
    if (extracting) state.extracting++
    else state.busy = true
    state.error = ''
    const payload = action === 'read' ? { action } : { ...fields, action, revision: state.data.revision }
    try {
      const next = await requestMemory(owner, courseId, payload)
      if (!current()) return false
      if (extracting) {
        // A slow model must never re-enable a paused course, restore cleared
        // suggestions, or interfere with a newer edit.
        if (!next.enabled || !state.data?.enabled || payload.revision !== state.data.revision) return false
        const earlier = state.suggestions.filter(item => item.questionId !== fields.questionId)
        // A delayed extraction must not displace an inline confirmation.
        const direct = new Set(earlier.filter(item => item.turnId).map(suggestionKey))
        state.suggestions = mergeSuggestions(state.data.items, next.suggestions.filter(item =>
          item.questionId === fields.questionId && !direct.has(suggestionKey(item))), earlier)
        return true
      }
      // An explicit refresh for a new chat retains outstanding proposals only
      // when no other session has paused, cleared or changed the snapshot.
      if (!next.enabled || action === 'clear' || (action === 'read' && state.data?.revision !== next.revision)) {
        state.suggestions = []
      } else {
        state.suggestions = mergeSuggestions(next.items, [], state.suggestions)
      }
      state.data = next
      return true
    } catch (error) {
      if (!current()) return false
      if (extracting && (state.busy || payload.revision !== state.data?.revision)) return false
      if (action === 'quiz' && [401, 403, 404, 410].includes(error.code)) {
        // A source may have been withdrawn between the preflight and the write.
        // Let the review panel discard its stale questions and refresh materials.
        reset()
        if (error.code === 404 || error.code === 410) void run('read')
        throw error
      }
      if (error.code === 409 && action !== 'read') {
        state.busy = false
        reset()
        const reloaded = await run('read')
        if (reloaded) state.error = '记忆已在其他地方更新，请核对后重试。'
      } else {
        if (action === 'read' || [401, 403, 404].includes(error.code)) reset()
        state.error = error.message
      }
      return false
    } finally {
      if (id === generation) {
        if (!current()) reset()
        else if (extracting) state.extracting--
        else state.busy = false
      }
    }
  }
  watch([() => session()?.token, () => session()?.owner, () => course()?.id, active], () => {
    reset()
    if (active()) void run('read')
  }, { immediate: true })
  onBeforeUnmount(reset)
  return state
}
