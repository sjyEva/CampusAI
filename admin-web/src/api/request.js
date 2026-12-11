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

  const timeout = AbortSignal.timeout(timeoutMs)
  const requestSignal = signal ? AbortSignal.any([signal, timeout]) : timeout
  let response
  let json
  try {
    response = await fetch(`/api${url}`, {
      method: method.toUpperCase(),
      headers,
      body: payload,
      signal: requestSignal,
    })
    if (responseType === 'blob' && response.ok) {
      const type = response.headers.get('content-type') || ''
      if (!type.includes('json')) return await response.blob()
    }
    json = await response.json().catch((error) => {
      if (requestSignal.aborted) throw error
      return null
    })
  } catch (error) {
    if (timeout.aborted && requestSignal.reason === timeout.reason) {
      throw new ApiError('等待 CampusAI 后端响应超时，请刷新后确认操作结果。', 408)
    }
    if (signal?.aborted) throw error
    throw new ApiError('无法连接 CampusAI 后端，请确认服务已启动。', 0)
  }

  const code = response.ok ? json?.code : response.status
  if (responseType === 'blob') {
    throw new ApiError(json?.msg || '下载失败，请刷新资料后再试', code ?? response.status)
  }
  if (!response.ok || json?.code !== 200) {
    throw new ApiError(json?.msg || `后端请求失败（HTTP ${response.status}）`, code)
  }
  return json
}
