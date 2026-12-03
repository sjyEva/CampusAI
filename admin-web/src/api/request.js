export class ApiError extends Error {
  constructor(message, code) {
    super(message)
    this.name = 'ApiError'
    this.code = code
  }
}

export default async function request({ url, method = 'get', data, body, token, signal, timeoutMs = 10000, responseType = 'json' }) {
  const headers = { Accept: responseType === 'blob' ? '*/*' : 'application/json' }
  if (token) headers.Authorization = `Bearer ${token}`
  let payload = body
  if (payload === undefined && data !== undefined) {
    headers['Content-Type'] = 'application/json'
    payload = JSON.stringify(data)
  }

  let response
  try {
    const timeout = AbortSignal.timeout(timeoutMs)
    response = await fetch(`/api${url}`, {
      method: method.toUpperCase(),
      headers,
      body: payload,
      signal: signal ? AbortSignal.any([signal, timeout]) : timeout,
    })
  } catch (error) {
    if (signal?.aborted) throw error
    throw new ApiError('无法连接 CampusAI 后端，请确认服务已启动。', 0)
  }

  if (responseType === 'blob') {
    const type = response.headers.get('content-type') || ''
    if (!response.ok || type.includes('json')) {
      const errBody = await response.json().catch(() => null)
      const code = response.ok ? errBody?.code : response.status
      throw new ApiError(errBody?.msg || '下载失败，请刷新资料后再试', code ?? response.status)
    }
    return response.blob()
  }

  const json = await response.json().catch(() => null)
  if (!response.ok || json?.code !== 200) {
    const code = response.ok ? json?.code : response.status
    throw new ApiError(json?.msg || `后端请求失败（HTTP ${response.status}）`, code)
  }
  return json
}
