/**
 * REST 调用的公共部分：API Key 请求头与统一响应信封的解析。
 *
 * 后端约定 `{ code, message, data }`，code 为 0 才算成功；业务拒绝多数仍以
 * HTTP 200 返回，所以不能只看状态行。
 */
export const API_KEY_HEADER = 'X-API-Key'

export class ApiError extends Error {
  constructor(message, { status, code } = {}) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.code = code
  }
}

export function authHeaders(apiKey, extra = {}) {
  const headers = { ...extra }
  if (apiKey) {
    headers[API_KEY_HEADER] = apiKey
  }
  return headers
}

export async function readApiResult(response) {
  const text = await response.text()
  let payload = null
  if (text) {
    try {
      payload = JSON.parse(text)
    } catch {
      throw new ApiError(`响应不是 JSON（HTTP ${response.status}）`, { status: response.status })
    }
  }
  if (!response.ok) {
    throw new ApiError(payload?.message || `请求失败（HTTP ${response.status}）`, {
      status: response.status,
      code: payload?.code
    })
  }
  if (!payload || typeof payload !== 'object') {
    throw new ApiError('响应缺少统一信封', { status: response.status })
  }
  if (payload.code !== 0) {
    throw new ApiError(payload.message || `业务错误 ${payload.code}`, {
      status: response.status,
      code: payload.code
    })
  }
  return payload.data
}

/**
 * 发起一次带 API Key 的 JSON 请求，并把查询参数里空值略掉。
 */
export async function requestJson(path, { apiKey, method = 'GET', body, query } = {}) {
  const url = new URL(path, window.location.origin)
  if (query) {
    Object.entries(query).forEach(([key, value]) => {
      if (value !== undefined && value !== null && value !== '') {
        url.searchParams.set(key, value)
      }
    })
  }
  const headers = authHeaders(apiKey)
  if (body !== undefined) {
    headers['Content-Type'] = 'application/json'
  }
  const response = await fetch(url, {
    method,
    headers,
    body: body === undefined ? undefined : JSON.stringify(body)
  })
  return readApiResult(response)
}
