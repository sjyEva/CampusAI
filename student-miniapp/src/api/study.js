import config from '../config.js'
import { getCourses, getCourse, getChapters } from './courses.js'
import { demoCourses, demoJoinCourses } from './demo-data.js'
import { demoFiles } from './demo-files.js'
import { studentRequest } from './session.js'
import { getWorkspace } from './workspace.js'
import { expireToken, getToken } from '../utils/auth.js'
import { extensionOf, makeFile } from '../utils/files.js'
import request from '../utils/request.js'

const coursePath = id => '/campusai/courses/' + encodeURIComponent(id) + '/rag'
const materialPath = (id, material) => coursePath(id) + '/materials/' + encodeURIComponent(material)
const citationPrompt = '课件里怎样核对引用？'
const demoRecoveryPrompt = '演示模型超时'

export function demoCourseList(workspace) {
  const joined = (workspace?.joinedCourseIds || []).map(id => demoJoinCourses.find(item => item.course.id === id)?.course)
  return [...joined.filter(Boolean), ...demoCourses]
}

function demoCourse(session, id) {
  const course = demoCourseList(getWorkspace(session)).find(item => String(item.id) === String(id))
  if (!course) throw new Error('课程不存在或无访问权限')
  return course
}

export async function studyCourses(session) {
  if (session.mode === 'demo') return demoCourseList(getWorkspace(session))
  const { data } = await getCourses()
  if (!Array.isArray(data)) throw new Error('课程列表格式有误')
  return data
}

export async function studyCourse(session, id, visitId) {
  if (session.mode === 'demo') return demoCourse(session, id)
  const { data } = await getCourse(id, visitId)
  if (!data?.name) throw new Error('课程详情格式有误')
  return data
}

export async function studyChapters(session, course) {
  if (session.mode === 'demo') {
    const titles = new Set(demoCourse(session, course.id).notes.map(([, location]) => location))
    return [...titles].map(title => ({ id: title, title }))
  }
  const { data } = await getChapters(course.id)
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

export async function studyMaterials(session, course, chapterId = null) {
  if (session.mode === 'demo') {
    const items = materialsForDemo(demoCourse(session, course.id))
    return chapterId === null ? items : items.filter(item => item.chapterId === chapterId)
  }
  const query = chapterId === null ? '' : '?chapterId=' + encodeURIComponent(chapterId)
  const { data } = await request({ url: coursePath(course.id) + '/materials' + query })
  if (!Array.isArray(data)) throw new Error('资料列表格式有误')
  return data.filter(item => item.published && item.parseStatus === 'READY').map(item => publishedEntry(course, item))
}

export async function studyMaterial(session, course, id, version) {
  if (session.mode === 'demo') {
    const material = materialsForDemo(demoCourse(session, course.id)).find(item => item.id === id && item.version === version)
    if (!material) throw new Error('演示资料不可用')
    return material
  }
  const { data } = await request({ url: materialPath(course.id, id) })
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
  const { data } = await request({ url: coursePath(course.id) + '/search?q=' + encodeURIComponent(keyword) })
  if (!Array.isArray(data?.hits)) throw new Error('检索结果格式有误')
  return { status: data.status, sources: data.hits.map(hit => hit.source).filter(source => source?.chunkId) }
}

export function answerStatusLabel({ status, reason }) {
  if (status === 'retrieval_only') {
    const reasons = { unconfigured: '模型未配置', timeout: '模型响应超时', provider_error: '模型服务异常', interrupted: '模型响应中断',
      invalid_response: '模型响应未通过校验', invalid_citation: '模型引用未通过校验' }
    return (reasons[reason] ? reasons[reason] + ' · ' : '') + '仅展示相关原文'
  }
  return ({ demo: '模拟回答', generated: '已生成回答', no_evidence: '未找到依据', sources_changed: '资料已变更' })[status] || '课程问答'
}

export async function studyAnswer(session, course, question, requestId) {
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
  let timeout = 75000
  try {
    const { data } = await studentRequest(session, { url: path + '/capabilities', timeout: 5000 })
    if (Number.isFinite(data?.answerTimeoutSeconds) && data.answerTimeoutSeconds > 0) timeout = data.answerTimeoutSeconds * 1000
  } catch (error) {
    if (error.code === 401 || error.code === 403) throw error
  }
  const { data } = await studentRequest(session, { url: path + '/ask', method: 'POST', data: { question, requestId }, timeout })
  return normalizeStudyAnswer(data)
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

export async function studyPreview(session, entry, offset = 0, eventId) {
  const query = '?version=' + entry.version + '&offset=' + offset + (eventId ? '&eventId=' + encodeURIComponent(eventId) : '')
  const { data } = await studentRequest(session, { url: materialPath(entry.courseId, entry.id) + '/preview' + query })
  if (!Array.isArray(data?.sources) ||
      (data.nextOffset !== null && (!Number.isSafeInteger(data.nextOffset) || data.nextOffset <= offset))) {
    throw new Error('资料预览响应格式有误')
  }
  return data
}

export function demoPreview(entry) {
  const format = extensionOf(entry.filename)
  if (format === 'txt' && entry.text) return [{ text: entry.text, label: '第 1 页' }]
  if (format === 'docx') return [{
    label: '第 1 页',
    text: [
      '资料解析演示样例',
      '本文件由 CampusAI 开发阶段自编，用于核对 DOCX 的标题、正文和表格提取。',
      '片段与来源\n解析后保留知识片段原文及来源位置。',
      '资料状态\n解析成功且已发布：允许有课程访问权限的学生检索。\n解析失败：显示失败原因，不能发布。\n已下架：立即失去检索与来源访问资格。',
      '故障回退\n模型服务超时或返回不合法引用时，系统返回检索原文与来源，并标记为检索回退。'
    ].join('\n\n')
  }]
  if (!['pdf', 'ppt', 'pptx'].includes(format)) return []
  return [1, 2].map(page => {
    const imageFormat = format === 'pptx' && page === 1 ? 'ppt' : format
    return {
      image: '/static/study-preview/' + imageFormat + '-' + page + '.jpg',
      label: '第 ' + page + ' 页'
    }
  })
}

export function materialUrl(entry, chunkId) {
  const pairs = [['origin', entry.origin], ['id', entry.id], ['courseId', entry.courseId], ['version', entry.version], ['chunk', chunkId]]
  return '/pages/library/reader?' + pairs.filter(([, value]) => value != null && value !== '')
    .map(([key, value]) => key + '=' + encodeURIComponent(value)).join('&')
}

export function hasPdfPreview(entry) {
  return entry.origin === 'live' && ['pdf', 'docx', 'ppt', 'pptx'].includes(extensionOf(entry.filename))
}

function requestMaterialFile(entry, session, route, eventId) {
  const url = config.baseUrl + materialPath(entry.courseId, entry.id) + route + '?version=' + entry.version
    + (eventId ? '&eventId=' + encodeURIComponent(eventId) : '')
  const pageRequest = route.startsWith('/pdf-pages/')
  const expectedMime = pageRequest ? 'image/jpeg' : 'application/octet-stream'
  const operation = pageRequest ? '预览' : '读取'
  if (getToken() !== session.token) return Promise.reject(Object.assign(new Error('登录状态已变化，请重新打开资料'), { code: 401 }))
  return new Promise((resolve, reject) => {
    uni.request({
      url, header: { Authorization: 'Bearer ' + session.token }, responseType: 'arraybuffer',
      timeout: pageRequest ? 45000 : 25000,
      success(response) {
        if (getToken() !== session.token) {
          return reject(Object.assign(new Error('登录状态已变化，请重新打开资料'), { code: 401 }))
        }
        const headers = Object.fromEntries(Object.entries(response.header || {}).map(([name, value]) => [name.toLowerCase(), value]))
        const mime = headers['content-type'] || ''
        if (response.statusCode === 200 && mime.toLowerCase().split(';')[0].trim() === expectedMime &&
            response.data instanceof ArrayBuffer && response.data.byteLength > 0) {
          return resolve({ bytes: response.data, headers })
        }
        let error
        try {
          const bytes = new Uint8Array(response.data).slice(0, 2048)
          const encoded = Array.from(bytes, char => '%' + char.toString(16).padStart(2, '0')).join('')
          error = JSON.parse(decodeURIComponent(encoded))
        } catch {}
        const code = response.statusCode === 200 ? error?.code : response.statusCode
        if (pageRequest && response.statusCode === 404) {
          return reject(new Error('页内 PDF 预览暂不可用'))
        }
        if (code === 401) expireToken(session.token)
        reject(Object.assign(new Error(error?.msg || '无法' + operation + '当前版本的资料'), { code }))
      },
      fail() { reject(new Error(operation + '请求未完成，请检查连接后重试')) }
    })
  })
}

export async function pdfPage(entry, session, page, eventId) {
  const { bytes, headers } = await requestMaterialFile(entry, session, '/pdf-pages/' + page, eventId)
  const total = Number(headers['x-pdf-page-count'])
  if (!Number.isSafeInteger(total) || total < page || total > 200 ||
      Number(headers['x-material-version']) !== entry.version) throw new Error('PDF 预览响应格式有误')
  return { total, path: await makeFile('preview-page.jpg', bytes) }
}

export async function originalFile(entry, session, eventId) {
  if (entry.file) return { path: entry.file, owned: false }
  if (entry.origin === 'live') {
    const { bytes } = await requestMaterialFile(entry, session, '/file', eventId)
    return { path: await makeFile(entry.filename, bytes), owned: true }
  }
  const fixture = entry.origin === 'demo' ? demoFiles[entry.id] : null
  const path = fixture ? await makeFile(entry.filename, fixture.base64, 'base64')
    : await makeFile(entry.filename, entry.text || '', 'utf8')
  return { path, owned: true }
}
