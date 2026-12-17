<script setup>
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import ChatMessage from '../components/ChatMessage.vue'
import SessionList from '../components/SessionList.vue'
import { streamChat } from '../api/chat'
import { createSession, listSessions, readTranscript } from '../api/sessions'
import { loadSettings, saveSettings } from '../utils/storage'

const settings = reactive(loadSettings())
const sessions = ref([])
const currentSession = ref(null)
const messages = ref([])
const draft = ref('')
const streaming = ref(false)
const loadingSessions = ref(false)
const loadingTranscript = ref(false)
const sessionError = ref('')
const transcriptError = ref('')
const messageList = ref(null)

let abortController = null
let transcriptToken = 0
let localId = 0
// 页面内缓存每个会话的消息，切走再切回时不必重新请求轨迹。
const historyCache = new Map()

const currentSessionId = computed(() => currentSession.value?.sessionId || '')
const scopeReady = computed(() => Boolean(settings.tenantId.trim() && settings.deptId.trim()))
const sessionWritable = computed(() => !currentSession.value || currentSession.value.status === 'ACTIVE')
const canSend = computed(
  () => Boolean(currentSessionId.value && draft.value.trim() && !streaming.value && sessionWritable.value)
)

function nextLocalId() {
  localId += 1
  return `local-${localId}`
}

function persistSettings() {
  saveSettings({ ...settings })
}

function onScopeChange() {
  persistSettings()
  transcriptToken += 1
  currentSession.value = null
  messages.value = []
  sessions.value = []
  sessionError.value = ''
  transcriptError.value = ''
  loadingTranscript.value = false
  if (scopeReady.value) {
    reloadSessions()
  }
}

async function reloadSessions() {
  if (!scopeReady.value) {
    sessionError.value = '先填写租户与科室'
    return
  }
  loadingSessions.value = true
  sessionError.value = ''
  try {
    const page = await listSessions({
      apiKey: settings.apiKey,
      tenantId: settings.tenantId.trim(),
      deptId: settings.deptId.trim(),
      patientId: settings.patientId.trim() || undefined
    })
    sessions.value = page?.records || []
  } catch (error) {
    sessionError.value = error.message
  } finally {
    loadingSessions.value = false
  }
}

async function createNewSession() {
  if (streaming.value) {
    return
  }
  const tenantId = settings.tenantId.trim()
  const deptId = settings.deptId.trim()
  const patientId = settings.patientId.trim()
  if (!tenantId || !deptId || !patientId) {
    sessionError.value = '新建会话需要填写租户、科室与患者'
    return
  }
  sessionError.value = ''
  try {
    const session = await createSession({
      apiKey: settings.apiKey,
      tenantId,
      deptId,
      patientId,
      title: `问诊 ${new Date().toLocaleString('zh-CN', { hour12: false })}`
    })
    sessions.value = [session, ...sessions.value.filter((item) => item.sessionId !== session.sessionId)]
    selectSession(session)
  } catch (error) {
    sessionError.value = error.message
  }
}

function mapTranscript(transcript) {
  const list = transcript?.messages || []
  return list
    .filter((message) => message.role !== 'SYSTEM')
    .map((message) => ({
      id: message.messageId || nextLocalId(),
      role: message.role === 'ASSISTANT' ? 'assistant' : 'user',
      content: message.content || '',
      sources: [],
      streaming: false,
      stopped: false,
      error: ''
    }))
}

async function selectSession(session) {
  if (streaming.value) {
    return
  }
  const token = ++transcriptToken
  currentSession.value = session
  transcriptError.value = ''
  const cached = historyCache.get(session.sessionId)
  if (cached) {
    loadingTranscript.value = false
    messages.value = cached
    scrollToBottom()
    return
  }
  messages.value = []
  if (!scopeReady.value) {
    loadingTranscript.value = false
    return
  }
  loadingTranscript.value = true
  try {
    const transcript = await readTranscript({
      apiKey: settings.apiKey,
      sessionId: session.sessionId,
      tenantId: settings.tenantId.trim(),
      deptId: settings.deptId.trim()
    })
    if (token !== transcriptToken) {
      return
    }
    const restored = mapTranscript(transcript)
    historyCache.set(session.sessionId, restored)
    messages.value = restored
    scrollToBottom()
  } catch (error) {
    if (token === transcriptToken) {
      transcriptError.value = error.message
    }
  } finally {
    if (token === transcriptToken) {
      loadingTranscript.value = false
    }
  }
}

function parseSources(raw) {
  if (!raw) {
    return []
  }
  try {
    const parsed = JSON.parse(raw)
    if (Array.isArray(parsed)) {
      return parsed
    }
    if (Array.isArray(parsed?.sources)) {
      return parsed.sources
    }
    return [parsed]
  } catch {
    return [raw]
  }
}

function onEnter(event) {
  if (event.isComposing) {
    return
  }
  event.preventDefault()
  send()
}

async function send() {
  if (!canSend.value) {
    return
  }
  const question = draft.value.trim()
  draft.value = ''
  messages.value.push(
    {
      id: nextLocalId(),
      role: 'user',
      content: question,
      sources: [],
      streaming: false,
      stopped: false,
      error: ''
    },
    {
      id: nextLocalId(),
      role: 'assistant',
      content: '',
      sources: [],
      streaming: true,
      stopped: false,
      error: ''
    }
  )
  // 取回数组里的响应式代理，后续增量修改才能触发渲染。
  const assistant = messages.value[messages.value.length - 1]
  const controller = new AbortController()
  abortController = controller
  streaming.value = true
  scrollToBottom()
  try {
    await streamChat({
      apiKey: settings.apiKey,
      payload: {
        session: currentSessionId.value,
        message: question,
        tenant: settings.tenantId.trim() || undefined,
        dept: settings.deptId.trim() || undefined,
        patientId: settings.patientId.trim() || undefined
      },
      signal: controller.signal,
      onEvent: (event) => {
        if (event.event === 'message') {
          assistant.content += event.data
          scrollToBottom()
        } else if (event.event === 'done') {
          if (event.data) {
            assistant.content = event.data
          }
        } else if (event.event === 'sources') {
          assistant.sources = parseSources(event.data)
        } else if (event.event === 'error') {
          assistant.error = event.data || '问诊失败'
        }
      }
    })
  } catch (error) {
    if (error.name === 'AbortError') {
      assistant.stopped = true
    } else {
      assistant.error = error.message
    }
  } finally {
    assistant.streaming = false
    streaming.value = false
    abortController = null
    scrollToBottom()
  }
}

function stop() {
  abortController?.abort()
}

function scrollToBottom() {
  nextTick(() => {
    const element = messageList.value
    if (element) {
      element.scrollTop = element.scrollHeight
    }
  })
}

onMounted(() => {
  if (scopeReady.value) {
    reloadSessions()
  }
})
</script>

<template>
  <div class="app-shell">
    <aside class="sidebar">
      <div class="brand">
        <h1>Med-QA 问诊台</h1>
        <p class="muted">流式问诊 · 会话轨迹</p>
      </div>
      <button type="button" class="primary block" :disabled="streaming" @click="createNewSession">
        ＋ 新建会话
      </button>
      <SessionList
        :sessions="sessions"
        :current-session-id="currentSessionId"
        :loading="loadingSessions"
        :error="sessionError"
        :disabled="streaming"
        @select="selectSession"
        @refresh="reloadSessions"
      />
    </aside>

    <main class="chat-panel">
      <header class="settings">
        <label class="field">
          <span>API Key</span>
          <input
            v-model="settings.apiKey"
            type="password"
            autocomplete="off"
            placeholder="X-API-Key"
            @change="persistSettings"
          />
        </label>
        <label class="field">
          <span>租户</span>
          <input v-model="settings.tenantId" placeholder="tenantId" @change="onScopeChange" />
        </label>
        <label class="field">
          <span>科室</span>
          <input v-model="settings.deptId" placeholder="deptId" @change="onScopeChange" />
        </label>
        <label class="field">
          <span>患者</span>
          <input v-model="settings.patientId" placeholder="patientId" @change="onScopeChange" />
        </label>
      </header>

      <section ref="messageList" class="message-list">
        <p v-if="transcriptError" class="error">{{ transcriptError }}</p>
        <p v-if="loadingTranscript" class="muted">加载会话记录…</p>
        <ChatMessage v-for="message in messages" :key="message.id" :message="message" />
        <p v-if="!messages.length && !loadingTranscript" class="empty">
          选择左侧会话，或新建一个会话后输入问题。
        </p>
      </section>

      <form class="composer" @submit.prevent="send">
        <textarea
          v-model="draft"
          rows="3"
          placeholder="请输入问题（Enter 发送，Shift+Enter 换行）"
          :disabled="!currentSessionId || streaming || !sessionWritable"
          @keydown.enter.exact="onEnter"
        ></textarea>
        <div class="composer-actions">
          <span v-if="!currentSessionId" class="muted">先新建或选择一个会话</span>
          <span v-else-if="!sessionWritable" class="muted">当前会话已 {{ currentSession.status }}，不能再提问</span>
          <button v-if="streaming" type="button" class="danger" @click="stop">停止</button>
          <button v-else type="submit" class="primary" :disabled="!canSend">发送</button>
        </div>
      </form>
    </main>
  </div>
</template>
