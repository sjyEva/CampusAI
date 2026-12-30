import request, { ApiError, courseRead } from './request.js'

const uuid = /^[\da-f]{8}(?:-[\da-f]{4}){3}-[\da-f]{12}$/i
const nonblank = value => typeof value === 'string' && value.trim().length > 0
const stale = () => new ApiError('引用资料已更新或下架，请重新备课。', 409)

function coursePath(token, courseId) {
  if (!nonblank(token)) throw new ApiError('请先登录', 401)
  if (!/^[1-9]\d*$/.test(String(courseId))) throw new ApiError('请选择一门负责课程', 400)
  return `/campusai/courses/${courseId}/rag`
}

export function locationOf(source) {
  if (!source) return '未定位到可核对的资料'
  const { filename, version, pageNumber, slideNumber, paragraphStart, paragraphEnd, sheetName, cellRange } = source
  let place = '原文片段'
  if (slideNumber) place = `第 ${slideNumber} 张幻灯片`
  else if (sheetName) place = `工作表「${sheetName}」${cellRange ? ' · ' + cellRange : ''}`
  else if (pageNumber) place = `第 ${pageNumber} 页`
  else if (paragraphStart) {
    const end = paragraphEnd > paragraphStart ? '–' + paragraphEnd : ''
    place = `第 ${paragraphStart}${end} ${/\.txt$/i.test(filename) ? '行' : '段'}`
  }
  return `${filename} · 版本 ${version} · ${place}`
}

function validSource(source, courseId) {
  return String(source?.courseId) === String(courseId) &&
    uuid.test(source.chunkId) && uuid.test(source.materialId) &&
    Number.isSafeInteger(source.version) && source.version > 0 &&
    nonblank(source.filename) && nonblank(source.text)
}

function sameSource(a, b) {
  return a.chunkId === b.chunkId && a.materialId === b.materialId && a.version === b.version &&
    a.text === b.text && a.filename === b.filename && locationOf(a) === locationOf(b)
}

// Java substring and JS slice both use half-open UTF-16 offsets. Only claims
// with a matching citation and a verbatim excerpt may enter the lesson.
function pointFor(claim, citations, evidence) {
  if (!Number.isInteger(claim?.citationNumber) || !nonblank(claim.text)) return null
  const source = citations[claim.citationNumber - 1]
  const { quote, quoteStart, quoteEnd } = claim
  if (!source || source.chunkId !== claim.chunkId || !evidence.some(item => sameSource(source, item)) ||
      !nonblank(quote) || Array.from(quote.trim()).length < 4 || /^[\uDC00-\uDFFF]|[\uD800-\uDBFF]$/.test(quote) ||
      source.text.indexOf(quote) !== quoteStart || quoteStart < 0 || quoteStart + quote.length !== quoteEnd) return null
  return { text: claim.text, quote, source }
}

export async function askLesson(token, courseId, question, signal) {
  const path = coursePath(token, courseId)
  if (!nonblank(question) || question.trim().length > 500) throw new ApiError('请填写 1 至 500 个字符的备课问题', 400)
  const { data } = await request({
    url: `${path}/ask`, method: 'post', data: { question: question.trim() }, token, signal, timeoutMs: 75000,
  })
  if (data?.status === 'sources_changed') throw stale()
  if (data?.status === 'no_evidence') {
    return { mode: 'empty', reason: '已发布资料中没有找到足够的依据。请换用课件中的术语，或先补充本课资料。', points: [] }
  }
  if (!['generated', 'retrieval_only'].includes(data?.status) || !Array.isArray(data.evidence)) {
    throw new ApiError('备课结果格式有误，请重新生成。', 502)
  }
  const evidence = data.evidence.map(hit => hit?.source).filter(source => validSource(source, courseId))
  if (!evidence.length) throw new ApiError('没有可核对的本课原文，请重新生成。', 502)
  if (data.status === 'generated' && Array.isArray(data.claims) && Array.isArray(data.citations)) {
    const points = data.claims.map(claim => pointFor(claim, data.citations, evidence))
    if (points.length && points.every(point => point && validSource(point.source, courseId))) {
      return { mode: 'ai', reason: '', points }
    }
  }

  // If one claim fails verification, discard the entire generated answer.
  const message = data.status === 'generated' || data.reason === 'invalid_citation' ? '引用未通过核对'
    : data.reason === 'timeout' ? '模型响应超时' : data.reason === 'unconfigured' ? '模型未配置' : '模型未完成生成'
  return {
    mode: 'source', reason: `${message}，以下是检索到的课程原文，请核对后再使用。`,
    points: evidence.map(source => ({ text: source.text, quote: source.text, source })),
  }
}

export async function verifyLessonSources(token, courseId, sources, signal) {
  const path = coursePath(token, courseId)
  if (!Array.isArray(sources) || !sources.length) throw stale()
  const unique = new Map()
  for (const source of sources) {
    if (!validSource(source, courseId)) throw stale()
    const previous = unique.get(source.chunkId)
    if (previous && !sameSource(previous, source)) throw stale()
    unique.set(source.chunkId, source)
  }
  await Promise.all(Array.from(unique.values(), async source => {
    const { data } = await courseRead({ url: `${path}/sources/${source.chunkId}`, token, signal, timeoutMs: 30000 })
    if (!validSource(data, courseId) || !sameSource(data, source)) throw stale()
  }))
}
