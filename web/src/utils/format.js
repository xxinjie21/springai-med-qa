/**
 * 统一的时间展示：后端时间戳是 epoch 毫秒。
 */
export function formatTime(epochMillis) {
  if (!epochMillis) {
    return ''
  }
  return new Date(epochMillis).toLocaleString('zh-CN', { hour12: false })
}
