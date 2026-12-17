import { authHeaders } from './http'
import { createSseParser } from '../utils/sse'

/**
 * 调用流式问诊接口，把 SSE 事件逐条交给调用方。
 *
 * 后端在流里发送 `message`（增量文本）、`sources`（本轮命中的引用来源，JSON 数组）、
 * `done`（完整答案）和 `error`（失败原因）。同步拒绝时也会先给 HTTP 状态码，再在流里
 * 发一个 `error` 事件，所以状态码和事件都要看。`signal` 用来实现「停止」：中断后
 * fetch 会抛 AbortError。
 */
export async function streamChat({ apiKey, payload, signal, onEvent }) {
  const response = await fetch('/api/chat/stream', {
    method: 'POST',
    headers: authHeaders(apiKey, {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream'
    }),
    body: JSON.stringify(payload),
    signal
  })

  const contentType = response.headers.get('content-type') || ''
  if (!contentType.includes('text/event-stream')) {
    const text = await response.text()
    let message = text
    try {
      message = JSON.parse(text)?.message || text
    } catch {
      // 非 JSON 时保留原文。
    }
    throw new Error(message || `请求失败（HTTP ${response.status}）`)
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let sawError = false
  const parser = createSseParser((event) => {
    if (event.event === 'error') {
      sawError = true
    }
    onEvent(event)
  })

  try {
    for (;;) {
      const { value, done } = await reader.read()
      if (done) {
        break
      }
      parser.push(decoder.decode(value, { stream: true }))
    }
    parser.push(decoder.decode())
    parser.flush()
  } finally {
    reader.releaseLock()
  }

  if (!response.ok && !sawError) {
    throw new Error(`请求失败（HTTP ${response.status}）`)
  }
}
