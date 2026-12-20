import config from '../../config.js'
import { demoFiles } from './demo-files.js'
import { expireToken, getToken } from '../../utils/auth.js'
import { extensionOf, makeFile } from '../../utils/files.js'

const materialPath = (id, material) => '/campusai/courses/' + encodeURIComponent(id) + '/rag/materials/' + encodeURIComponent(material)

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
      image: '/pages/library/static/study-preview/' + imageFormat + '-' + page + '.jpg',
      label: '第 ' + page + ' 页'
    }
  })
}

export function hasPdfPreview(entry) {
  return entry.origin === 'live' && ['pdf', 'docx', 'ppt', 'pptx'].includes(extensionOf(entry.filename))
}

function requestMaterialFile(entry, session, route, eventId, onTask) {
  const url = config.baseUrl + materialPath(entry.courseId, entry.id) + route + '?version=' + entry.version
    + (eventId ? '&eventId=' + encodeURIComponent(eventId) : '')
  const pageRequest = route.startsWith('/pdf-pages/')
  const expectedMime = pageRequest ? 'image/jpeg' : 'application/octet-stream'
  const operation = pageRequest ? '预览' : '读取'
  if (getToken() !== session.token) return Promise.reject(Object.assign(new Error('登录状态已变化，请重新打开资料'), { code: 401 }))
  return new Promise((resolve, reject) => {
    const task = uni.request({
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
      fail(error) {
        if (error?.errMsg?.includes('abort')) reject(Object.assign(new Error('请求已取消'), { cancelled: true }))
        else reject(new Error(operation + '请求未完成，请检查连接后重试'))
      }
    })
    onTask?.(task)
  })
}

export async function pdfPage(entry, session, page, eventId, onTask) {
  const { bytes, headers } = await requestMaterialFile(entry, session, '/pdf-pages/' + page, eventId, onTask)
  const total = Number(headers['x-pdf-page-count'])
  if (!Number.isSafeInteger(total) || total < page || total > 200 ||
      Number(headers['x-material-version']) !== entry.version) throw new Error('PDF 预览响应格式有误')
  // #ifdef H5
  return { total, src: URL.createObjectURL(new Blob([bytes], { type: 'image/jpeg' })) }
  // #endif
  // #ifndef H5
  return { total, path: await makeFile('preview-page.jpg', bytes) }
  // #endif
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
