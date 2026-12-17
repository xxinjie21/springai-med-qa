/**
 * 解析 text/event-stream。
 *
 * 服务端按 SSE 规范把一条事件拆成多行：`event:` 行给事件名，`data:` 行给载荷，
 * 空行表示一条事件结束。模型回答里的换行会被拆成多行 data，因此这里用
 * `\n` 重新拼回原文；以 `:` 开头的注释行（后端的心跳）直接丢弃。
 *
 * @param {(event: {event: string, data: string}) => void} onEvent 每解析出一条完整事件时回调
 * @returns {{push(text: string): void, flush(): void}}
 */
export function createSseParser(onEvent) {
  let buffer = ''
  let eventName = ''
  let dataLines = []

  const dispatch = () => {
    if (eventName || dataLines.length > 0) {
      onEvent({ event: eventName || 'message', data: dataLines.join('\n') })
    }
    eventName = ''
    dataLines = []
  }

  return {
    push(text) {
      buffer += text
      for (;;) {
        const newline = buffer.indexOf('\n')
        if (newline < 0) {
          break
        }
        let line = buffer.slice(0, newline)
        buffer = buffer.slice(newline + 1)
        if (line.endsWith('\r')) {
          line = line.slice(0, -1)
        }
        if (line === '') {
          dispatch()
          continue
        }
        if (line.startsWith(':')) {
          continue
        }
        const colon = line.indexOf(':')
        const field = colon === -1 ? line : line.slice(0, colon)
        let value = colon === -1 ? '' : line.slice(colon + 1)
        if (value.startsWith(' ')) {
          value = value.slice(1)
        }
        if (field === 'event') {
          eventName = value
        } else if (field === 'data') {
          dataLines.push(value)
        }
      }
    },
    flush() {
      buffer = ''
      dispatch()
    }
  }
}
