<script setup>
import SourceList from './SourceList.vue'

defineProps({
  message: {
    type: Object,
    required: true
  }
})
</script>

<template>
  <article :class="['message', message.role]">
    <div class="message-role">{{ message.role === 'assistant' ? '助手' : '提问' }}</div>
    <div class="bubble">
      <p class="message-content">{{ message.content }}<span v-if="message.streaming" class="caret">▌</span></p>
      <p v-if="message.stopped" class="muted">已停止</p>
      <p v-if="message.error" class="error">{{ message.error }}</p>
      <SourceList v-if="message.role === 'assistant'" :sources="message.sources || []" />
    </div>
  </article>
</template>
