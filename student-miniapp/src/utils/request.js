// Adapted from RuoYi-App utils/request.js (MIT). See LICENSE-RuoYi-App.
import config from '../config.js'
import { expireToken, getToken, removeToken } from './auth.js'

function responsePayload(data) {
  if (typeof data !== 'string') return data
  try { return JSON.parse(data) } catch { return null }
}

const pendingReads = new Map()

export default function request(options) {
  const token = getToken()
  const header = { Accept: 'application/json' }
  const needsToken = options.headers?.isToken !== false
  if (token && needsToken) {
    header.Authorization = 'Bearer ' + token
  }

  const method = options.method || 'GET'
  const timeout = options.timeout || 10000
  // Share concurrent reads only; permissions and content are checked again on the next request.
  const key = options.dedupe && method === 'GET' && !options.onTask
    ? JSON.stringify([config.baseUrl, token || '', needsToken, options.url, options.data, timeout, options.redirectOnUnauthorized])
    : null
  if (key && pendingReads.has(key)) return pendingReads.get(key)
  const pending = new Promise((resolve, reject) => {
    const task = uni.request({
      url: config.baseUrl + options.url,
      method,
      data: options.data,
      header,
      timeout,
      success(response) {
        const payload = responsePayload(response.data)
        const failedHttp = response.statusCode < 200 || response.statusCode >= 300
        const code = failedHttp ? response.statusCode : payload?.code
        if (!failedHttp && code === 200) {
          resolve(payload)
          return
        }

        if (needsToken && code === 401 && token && getToken() === token) {
          if (options.redirectOnUnauthorized === false) removeToken()
          else expireToken(token)
        }
        const message = payload?.msg || ([502, 503, 504].includes(code)
          ? '后端暂不可用（HTTP ' + code + '），请确认共享地址后重试'
          : '后端返回了无法处理的响应')
        const error = new Error(message)
        error.code = code
        error.retryable = code === 408 || code === 429 || (code >= 500 && code < 600)
        reject(error)
      },
      fail(error) {
        if (error?.errMsg?.includes('abort')) {
          reject(Object.assign(new Error('请求已取消'), { cancelled: true }))
          return
        }
        const failure = new Error(error?.errMsg?.includes('timeout')
          ? '等待后端响应超时，请重试'
          : '无法连接后端，请检查服务地址后重试')
        failure.retryable = true
        reject(failure)
      }
    })
    options.onTask?.(task)
  })
  if (key) {
    pendingReads.set(key, pending)
    const clear = () => { if (pendingReads.get(key) === pending) pendingReads.delete(key) }
    pending.then(clear, clear)
  }
  return pending
}
