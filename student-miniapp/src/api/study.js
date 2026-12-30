import { getCourses, getCourse, getChapters } from './courses.js'
import { demoCourses, demoJoinCourses } from './demo-data.js'
import { studentRequest } from './session.js'
import { getWorkspace } from './workspace.js'
import { getToken } from '../utils/auth.js'
import { extensionOf } from '../utils/files.js'

const coursePath = id => '/campusai/courses/' + encodeURIComponent(id) + '/rag'
const materialPath = (id, material) => coursePath(id) + '/materials/' + encodeURIComponent(material)
const citationPrompt = '课件里怎样核对引用？'
const demoRecoveryPrompt = '演示模型超时'
const catalogLifetime = 15000
const capabilitiesLifetime = 60000
let catalog
let capabilityToken
const capabilities = new Map()

export function demoCourseList(workspace) {
  const joined = (workspace?.joinedCourseIds || []).map(id => demoJoinCourses.find(item => item.course.id === id)?.course)
  return [...joined.filter(Boolean), ...demoCourses]
}

function demoCourse(session, id) {
  const course = demoCourseList(getWorkspace(session)).find(item => String(item.id) === String(id))
  if (!course) throw new Error('课程不存在或无访问权限')
  return course
}

function assertStudentToken(session) {
  if (!session.token || session.token !== getToken()) throw new Error('登录状态已变化，请重新登录')
}

export async function studyCourses(session, { fresh = false } = {}) {
  if (session.mode === 'demo') return demoCourseList(getWorkspace(session))
  assertStudentToken(session)
  if (fresh || catalog?.token !== session.token) catalog = { token: session.token, expiresAt: 0 }
  const current = catalog
  if (current.pending) return current.pending
  if (current.data && current.expiresAt > Date.now()) return current.data
  current.pending = getCourses(!fresh).then(({ data }) => {
    assertStudentToken(session)
    if (!Array.isArray(data)) throw new Error('课程列表格式有误')
    current.data = data
    current.expiresAt = Date.now() + catalogLifetime
    return data
  }).finally(() => { current.pending = null })
  return current.pending
}

export async function studyCourse(session, id, visitId) {
  if (session.mode === 'demo') return demoCourse(session, id)
  assertStudentToken(session)
  const { data } = await getCourse(id, visitId)
  assertStudentToken(session)
  if (!data?.name) throw new Error('课程详情格式有误')
  return data
}

export async function studyChapters(session, course) {
  if (session.mode === 'demo') {
    const titles = new Set(demoCourse(session, course.id).notes.map(([, location]) => location))
    return [...titles].map(title => ({ id: title, title }))
  }
  assertStudentToken(session)
  const { data } = await getChapters(course.id)
  assertStudentToken(session)
  if (!Array.isArray(data)) throw new Error('章节列表格式有误')
  return data
}

function materialsForDemo(course) {
  const notes = course.notes.map(([filename, location, text], index) => ({
    id: 'note-' + index, filename, name: filename, chapterId: location, location, text, category: '讲义'
  }))
  const documents = [
    ['pdf', '课程讲义', '讲义'],
    ['pptx', '课堂课件', '课件'],
    ['ppt', '课件兼容版', '课件'],
    ['docx', '练习文档', '习题']
  ].map(([ext, name, category]) => ({
    id: ext, name, filename: course.name + ' · ' + name + '（格式样例）.' + ext,
    category, location: '格式样例'
  }))
  return [...notes, ...documents].map(item => ({
    ...item, origin: 'demo', courseId: String(course.id), courseName: course.name, version: 1
  }))
}

function publishedEntry(course, item) {
  return {
    origin: 'live', id: item.id, version: item.version, courseId: String(course.id), courseName: course.name,
    chapterId: item.chapterId ?? null,
    filename: item.filename, name: item.filename, category: '发布资料', location: '已发布 · 版本 ' + item.version
  }
}

export async function studyMaterials(session, course, chapterId = null, onTask) {
  if (session.mode === 'demo') {
    const items = materialsForDemo(demoCourse(session, course.id))
    return chapterId === null ? items : items.filter(item => item.chapterId === chapterId)
  }
  const query = chapterId === null ? '' : '?chapterId=' + encodeURIComponent(chapterId)
  const { data } = await studentRequest(session, { url: coursePath(course.id) + '/materials' + query, onTask })
  if (!Array.isArray(data)) throw new Error('资料列表格式有误')
  return data.filter(item => item.published && item.parseStatus === 'READY').map(item => publishedEntry(course, item))
}

export async function studyMaterial(session, course, id, version) {
  if (session.mode === 'demo') {
    const material = materialsForDemo(demoCourse(session, course.id)).find(item => item.id === id && item.version === version)
    if (!material) throw new Error('演示资料不可用')
    return material
  }
  const { data } = await studentRequest(session, { url: materialPath(course.id, id) })
  if (!data?.published || data.parseStatus !== 'READY') {
    throw Object.assign(new Error('资料尚未发布或已下架'), { code: 404 })
  }
  if (data.version !== version) {
    throw Object.assign(new Error('资料已更新，请重新打开最新版本'), { code: 409 })
  }
  return publishedEntry(course, data)
}

export function sourceLocation(source) {
  if (source.slideNumber) return '第 ' + source.slideNumber + ' 张幻灯片'
  if (source.sheetName) return source.sheetName + (source.cellRange ? ' · ' + source.cellRange : '')
  if (source.pageNumber) return '第 ' + source.pageNumber + ' 页'
  if (source.paragraphStart) {
    const end = source.paragraphEnd
    const unit = extensionOf(source.filename || '') === 'txt' ? '行' : '段'
    return (source.heading ? source.heading + ' · ' : '') + '第 ' + source.paragraphStart
      + (end && end !== source.paragraphStart ? '–' + end : '') + ' ' + unit
  }
  return source.location || '原文片段'
}

function demoSources(course) {
  const files = materialsForDemo(course)
  const slides = files.find(item => item.id === 'pptx')
  const notes = files.filter(item => item.text).map((item, index) => ({
    ...item, chunkId: index === 0 ? 'demo-note' : 'demo-' + item.id, materialId: item.id, paragraphStart: 1
  }))
  notes.push({ ...slides, chunkId: 'demo-slides', materialId: slides.id, slideNumber: 2,
    text: '引用定位保留资料名与原文位置，支持核对检索依据。' })
  return notes
}

// Use the same source IDs and versions as the demo reader. File format previews
// have no course text and must not be used to generate study questions.
export function demoReviewSources(session, courseId, { chapterId, materialId } = {}) {
  if (session.mode !== 'demo' || session.owner !== 'demo' || session.token || getToken()) {
    throw new Error('登录状态已变化，请重新进入课程')
  }
  return demoSources(demoCourse(session, courseId)).filter(source => source.chapterId &&
    (chapterId == null || source.chapterId === chapterId) &&
    (materialId == null || source.materialId === materialId))
}

export function exampleQuestions(session, course) {
  if (session.mode !== 'demo') return []
  return [demoCourse(session, course.id).prompt, citationPrompt, demoRecoveryPrompt]
}

export async function searchCourseMaterials(session, course, keyword) {
  if (session.mode === 'demo') {
    const terms = keyword.toLowerCase().split(/[\s，。；、?？]+/).filter(Boolean)
    const sources = demoSources(demoCourse(session, course.id)).filter(source => {
      const content = [source.filename, source.location, source.text].join(' ').toLowerCase()
      return terms.some(term => content.includes(term))
    })
    return { status: sources.length ? 'ok' : 'no_evidence', sources }
  }
  const { data } = await studentRequest(session, { url: coursePath(course.id) + '/search?q=' + encodeURIComponent(keyword) })
  if (!Array.isArray(data?.hits)) throw new Error('检索结果格式有误')
  return { status: data.status, sources: data.hits.map(hit => hit.source).filter(source => source?.chunkId) }
}

export function answerStatusLabel({ status, reason }) {
  if (status === 'personal_memory') return '来自本课学习记忆 · 仅自己可见'
  if (status === 'retrieval_only') {
    const reasons = { unconfigured: '模型未配置', timeout: '模型响应超时', provider_error: '模型服务异常', interrupted: '模型响应中断',
      invalid_response: '模型响应未通过校验', invalid_citation: '模型引用未通过校验' }
    return (reasons[reason] ? reasons[reason] + ' · ' : '') + '仅展示相关原文'
  }
  return ({ demo: '模拟回答', generated: '已生成回答', no_evidence: '未找到依据', sources_changed: '资料已变更' })[status] || '课程问答'
}

export async function studyAnswer(session, course, question, requestId, parentQuestionId, useMemory = false) {
  if (session.mode === 'demo') {
    const sample = demoCourse(session, course.id)
    const sources = demoSources(sample)
    const note = sources[0]
    const slides = sources.find(item => item.chunkId === 'demo-slides')
    const normalize = value => value.replace(/[\s?？。！!]/g, '')
    if (normalize(question) === normalize(sample.prompt)) {
      return { status: 'demo', answer: sample.answer, sources: [note] }
    }
    if (normalize(question) === normalize(citationPrompt)) {
      return { status: 'demo', answer: '可通过资料名和引用位置打开课件，核对对应页面。[1]', sources: [slides] }
    }
    if (normalize(question) === normalize(demoRecoveryPrompt)) {
      return { status: 'retrieval_only', reason: 'timeout', answer: '本次模拟模型超时，可继续查看匹配的课程原文。', sources: [note] }
    }
    return { status: 'no_evidence', answer: '演示资料未找到相关依据，可尝试示例问题。', sources: [] }
  }
  const path = coursePath(course.id)
  const { timeout, studyTools } = await studyCapabilities(session, course.id)
  if (parentQuestionId && !studyTools) throw new Error('当前服务不支持追问，请取消追问后重新提问')
  const body = { question, requestId }
  if (studyTools && useMemory === true) body.useMemory = true
  if (parentQuestionId) body.parentQuestionId = parentQuestionId
  const { data } = await studentRequest(session, { url: path + '/ask', method: 'POST', data: body, timeout })
  return normalizeStudyAnswer(data)
}

export async function studyCapabilities(session, courseId, { fresh = false } = {}) {
  const defaults = { timeout: 75000, studyTools: false, capabilitiesLoaded: false }
  if (session.mode !== 'live') return defaults
  if (!session.token || session.token !== getToken()) throw new Error('登录状态已变化，请重新登录')
  if (capabilityToken !== session.token) {
    capabilityToken = session.token
    capabilities.clear()
  }
  const key = String(courseId)
  const cached = capabilities.get(key)
  if (!fresh && cached && cached.expiresAt > Date.now()) return cached
  try {
    const { data } = await studentRequest(session, { url: coursePath(courseId) + '/capabilities', timeout: 5000, dedupe: true })
    // Older servers and servers with the feature disabled both omit studyTools.
    // A failed request must not be mistaken for a valid response from either.
    if (typeof data?.studyTools !== 'boolean' && typeof data?.generationConfigured !== 'boolean' &&
        !Number.isFinite(data?.answerTimeoutSeconds)) return defaults
    const timeout = Number.isFinite(data?.answerTimeoutSeconds) && data.answerTimeoutSeconds > 0
      ? data.answerTimeoutSeconds * 1000 : defaults.timeout
    const result = { timeout, studyTools: data.studyTools === true, capabilitiesLoaded: true, expiresAt: Date.now() + capabilitiesLifetime }
    if (capabilityToken === session.token) capabilities.set(key, result)
    return result
  } catch (error) {
    if (error.code === 401 || error.code === 403) throw error
  }
  return defaults
}

export function normalizeStudyAnswer(data) {
  if (typeof data?.answer !== 'string') throw new Error('问答响应格式有误')
  const evidence = Array.isArray(data.evidence) ? data.evidence : []
  const citations = Array.isArray(data.citations) && data.citations.length ? data.citations : evidence.map(item => item.source)
  return { ...data, sources: citations.filter(source => source?.chunkId) }
}

export async function studySource(session, course, chunkId, expected) {
  let source
  if (session.mode === 'demo') source = demoSources(demoCourse(session, course.id)).find(item => item.chunkId === chunkId)
  else ({ data: source } = await studentRequest(session, { url: coursePath(course.id) + '/sources/' + encodeURIComponent(chunkId) }))
  if (!source || source.chunkId !== chunkId || String(source.courseId) !== String(course.id) ||
      (expected && (expected.materialId !== source.materialId || expected.version !== source.version))) {
    throw Object.assign(new Error('引用已失效，请返回后重新查询'), { code: 404 })
  }
  return source
}

export async function studyPreview(session, entry, offset = 0, eventId, onTask) {
  const query = '?version=' + entry.version + '&offset=' + offset + (eventId ? '&eventId=' + encodeURIComponent(eventId) : '')
  const { data } = await studentRequest(session, { url: materialPath(entry.courseId, entry.id) + '/preview' + query, onTask })
  if (!Array.isArray(data?.sources) ||
      (data.nextOffset !== null && (!Number.isSafeInteger(data.nextOffset) || data.nextOffset <= offset))) {
    throw new Error('资料预览响应格式有误')
  }
  return data
}

export function materialUrl(entry, chunkId) {
  const pairs = [['origin', entry.origin], ['id', entry.id], ['courseId', entry.courseId], ['version', entry.version], ['chunk', chunkId]]
  return '/pages/library/reader?' + pairs.filter(([, value]) => value != null && value !== '')
    .map(([key, value]) => key + '=' + encodeURIComponent(value)).join('&')
}
