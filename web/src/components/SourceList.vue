<script setup>
/**
 * 引用来源的展示。
 *
 * 后端当前的 SSE 只有 message / done / error 三种事件，没有引用载荷；这里仍然
 * 支持一个 sources 事件（JSON 数组），有就列出，没有就明确写「无引用」。
 * 引用项可能是字符串，也可能是带 title / content 的对象。
 */
defineProps({
  sources: {
    type: Array,
    default: () => []
  }
})

function sourceLabel(source) {
  if (typeof source === 'string') {
    return source
  }
  const text = source?.title || source?.name || source?.content || ''
  if (text.length > 160) {
    return `${text.slice(0, 160)}…`
  }
  return text || JSON.stringify(source)
}
</script>

<template>
  <div class="sources">
    <span class="sources-label">引用</span>
    <ul v-if="sources.length">
      <li v-for="(source, index) in sources" :key="index">{{ sourceLabel(source) }}</li>
    </ul>
    <span v-else class="muted">无引用</span>
  </div>
</template>
