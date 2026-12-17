<script setup>
import { formatTime } from '../utils/format'

defineProps({
  sessions: {
    type: Array,
    required: true
  },
  currentSessionId: {
    type: String,
    default: ''
  },
  loading: {
    type: Boolean,
    default: false
  },
  error: {
    type: String,
    default: ''
  },
  disabled: {
    type: Boolean,
    default: false
  }
})

const emit = defineEmits(['select', 'refresh'])
</script>

<template>
  <section class="session-list">
    <header class="session-list-header">
      <h2>会话</h2>
      <button type="button" class="ghost" :disabled="loading" @click="emit('refresh')">刷新</button>
    </header>
    <p v-if="loading" class="muted">加载中…</p>
    <p v-else-if="error" class="error">{{ error }}</p>
    <p v-else-if="sessions.length === 0" class="muted">还没有会话</p>
    <ul v-else>
      <li v-for="session in sessions" :key="session.sessionId">
        <button
          type="button"
          :class="['session-item', { active: session.sessionId === currentSessionId }]"
          :disabled="disabled"
          @click="emit('select', session)"
        >
          <span class="session-title">{{ session.title || '未命名会话' }}</span>
          <span class="session-meta">
            <span>{{ session.status }}</span>
            <span>{{ formatTime(session.updatedAt) }}</span>
          </span>
        </button>
      </li>
    </ul>
  </section>
</template>
