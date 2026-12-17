import { requestJson } from './http'

/**
 * 会话相关接口的封装。
 *
 * 列表、详情和轨迹都按租户/科室定位；后端身份来自 API Key，这里的 scope
 * 参数是查询坐标与一致性声明。
 */
export function listSessions({ apiKey, tenantId, deptId, patientId, page = 1, size = 50 }) {
  return requestJson('/api/sessions', {
    apiKey,
    query: { tenantId, deptId, patientId, page, size }
  })
}

export function createSession({ apiKey, tenantId, deptId, patientId, title }) {
  return requestJson('/api/sessions', {
    apiKey,
    method: 'POST',
    body: { tenantId, deptId, patientId, title }
  })
}

export function readTranscript({ apiKey, sessionId, tenantId, deptId }) {
  return requestJson(`/api/sessions/${encodeURIComponent(sessionId)}/transcript`, {
    apiKey,
    query: { tenantId, deptId }
  })
}
