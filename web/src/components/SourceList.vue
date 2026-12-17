<script setup>
/**
 * 引用来源的展示。
 *
 * 后端在 RAG 检索命中时于流里下发 sources 事件（JSON 数组），每项形如
 * { id, title, source, score, snippet }，没有命中就没有该事件。字段可能缺失，
 * 因此按 title → source → snippet 逐级回退；字符串项与旧式对象（name / content）
 * 仍然兼容。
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
  const title = source?.title || source?.name || ''
  const origin = source?.source || ''
  const snippet = source?.snippet || source?.content || ''
  let text = title || origin || snippet
  if (title && origin) {
    text = `${title} · ${origin}`
  }
  if (text.length > 160) {
    text = `${text.slice(0, 160)}…`
  }
  const score = typeof source?.score === 'number' ? `（相似度 ${source.score.toFixed(3)}）` : ''
  if (!text) {
    return `${source?.id || JSON.stringify(source)}${score}`
  }
  return `${text}${score}`
}
</script>

<template>
  <div class="sources">
    <span class="sources-label">引用</span>
    <ul v-if="sources.length">
      <li v-for="(source, index) in sources" :key="source?.id || index">{{ sourceLabel(source) }}</li>
    </ul>
    <span v-else class="muted">无引用</span>
  </div>
</template>
