<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete, Promotion, Plus, VideoPause } from '@element-plus/icons-vue'
import { useChatStore } from '@/stores/chat'
import { listKb } from '@/api/kb'
import type { KnowledgeBase } from '@/api/kb'
import MsgBubble from '@/components/MsgBubble.vue'
import RefPanel from '@/components/RefPanel.vue'
import FeedbackBar from '@/components/FeedbackBar.vue'

/**
 * 智能问答页：
 * 左栏：知识库选择 → 新建会话 → 会话列表（最近活跃在前）
 * 右栏：消息流（SSE 打字机）+ 引用溯源面板 + 反馈 + 输入框
 * 指标条在回答完成后展示：模型 / 首 token / 总耗时 / tokens
 */
const route = useRoute()
const store = useChatStore()

const kbs = ref<KnowledgeBase[]>([])
const selectedKbId = ref<number | null>(null)
const creating = ref(false)
const draft = ref('')
const highlightRef = ref<number | null>(null)
const msgListEl = ref<HTMLElement | null>(null)

const currentSession = computed(() => store.sessions.find((s) => s.id === store.currentSessionId))

async function loadKbs() {
  const body = await listKb({ pageNum: 1, pageSize: 100 })
  kbs.value = body.data
  if (kbs.value.length) selectedKbId.value = kbs.value[0].id
}

async function onCreateSession() {
  if (!selectedKbId.value) {
    ElMessage.warning('请先选择知识库')
    return
  }
  creating.value = true
  try {
    await store.newSession(selectedKbId.value)
  } finally {
    creating.value = false
  }
}

async function onSelectSession(id: number) {
  if (store.streaming) {
    ElMessage.warning('正在生成回答，请先停止')
    return
  }
  highlightRef.value = null
  await store.loadMessages(id)
  scrollToBottom(false)
}

async function onDeleteSession(id: number) {
  const ok = await ElMessageBox.confirm('确定删除该会话？', '删除确认', {
    type: 'warning',
    confirmButtonText: '删除',
    cancelButtonText: '取消'
  }).catch(() => false)
  if (!ok) return
  await store.removeSession(id)
}

function scrollToBottom(smooth = true) {
  nextTick(() => {
    msgListEl.value?.scrollTo({ top: msgListEl.value.scrollHeight, behavior: smooth ? 'smooth' : 'auto' })
  })
}

async function onSend() {
  const q = draft.value.trim()
  if (!q || store.streaming) return
  if (!store.currentSessionId) {
    ElMessage.warning('请先新建或选择一个会话')
    return
  }
  if (q.length > 1000) {
    ElMessage.warning('问题最长 1000 字')
    return
  }
  draft.value = ''
  highlightRef.value = null
  await store.send(q)
}

function onStop() {
  store.stopStreaming()
}

// 流式期间内容增长持续滚底；新消息到达也滚底
watch(
  () => store.messages.map((m) => m.content.length).join(','),
  () => {
    if (store.streaming) scrollToBottom(false)
  }
)
watch(() => store.messages.length, () => scrollToBottom())

function onLocate(idx: number) {
  highlightRef.value = idx
}
function onHighlightDone() {
  highlightRef.value = null
}

function fmtMs(ms?: number) {
  if (!ms && ms !== 0) return '-'
  return ms >= 1000 ? `${(ms / 1000).toFixed(1)}s` : `${ms}ms`
}

onMounted(async () => {
  await loadKbs()
  await store.loadSessions()
  // 支持 /chat?sessionId=x 直接定位会话（从知识库详情页跳入）
  const sid = Number(route.query.sessionId)
  if (sid && store.sessions.some((s) => s.id === sid)) {
    await store.loadMessages(sid)
  }
})
</script>

<template>
  <div class="chat-page">
    <!-- 左栏：会话列表 -->
    <aside class="session-pane">
      <div class="pane-head">
        <span class="pane-title">会话</span>
        <span class="pane-count">{{ store.sessions.length }}</span>
      </div>
      <div class="new-session">
        <el-select v-model="selectedKbId" placeholder="选择知识库" size="default" class="kb-select">
          <el-option v-for="kb in kbs" :key="kb.id" :label="kb.name" :value="kb.id" />
        </el-select>
        <el-button type="primary" :icon="Plus" :loading="creating" @click="onCreateSession">新会话</el-button>
      </div>
      <div class="session-list">
        <div
          v-for="s in store.sessions"
          :key="s.id"
          class="session-item"
          :class="{ active: s.id === store.currentSessionId }"
          @click="onSelectSession(s.id)"
        >
          <div class="session-title">{{ s.title || '新会话' }}</div>
          <div class="session-meta" @click.stop>
            <span>{{ s.messageCount }} 条消息</span>
            <el-button link type="danger" size="small" :icon="Delete" @click="onDeleteSession(s.id)" />
          </div>
        </div>
        <el-empty v-if="store.sessions.length === 0" description="暂无会话" :image-size="60" />
      </div>
    </aside>

    <!-- 右栏：消息区 -->
    <section class="chat-pane">
      <div ref="msgListEl" class="msg-list">
        <el-empty
          v-if="!store.currentSessionId"
          description="选择左侧会话或新建一个会话开始提问"
        />
        <template v-else>
          <MsgBubble
            v-for="(m, i) in store.messages"
            :key="i"
            :msg="m"
            @locate="onLocate"
            @feedback="(v) => m.id && store.feedback(m.id, v)"
          >
            <template #refs>
              <RefPanel :refs="m.refs || []" :highlight-ref="highlightRef" @highlight-done="onHighlightDone" />
            </template>
            <template #footer>
              <FeedbackBar
                :message-id="m.id"
                :feedback="m.feedback ?? null"
                :disabled="m.streaming"
                @feedback="(v) => m.id && store.feedback(m.id, v)"
              />
              <div v-if="m.searchQuery" class="rewrite-hint">
                检索改写: {{ m.searchQuery }}
              </div>
              <div v-if="m.model" class="metrics">
                {{ m.model }} · 首 token {{ fmtMs(m.firstTokenMs) }} · 总耗时 {{ fmtMs(m.latencyMs) }} ·
                tokens {{ m.inputTokens }}+{{ m.outputTokens }}
              </div>
            </template>
          </MsgBubble>
        </template>
      </div>

      <div class="input-bar">
        <el-input
          v-model="draft"
          type="textarea"
          :rows="3"
          resize="none"
          :disabled="!store.currentSessionId || store.streaming"
          :placeholder="store.currentSessionId ? '输入问题，Enter 发送，Shift+Enter 换行' : '请先新建或选择会话'"
          @keydown.enter.exact.prevent="onSend"
        />
        <el-button
          v-if="!store.streaming"
          type="primary"
          :icon="Promotion"
          class="send-btn"
          :disabled="!draft.trim() || !store.currentSessionId"
          @click="onSend"
        >发送</el-button>
        <el-button v-else type="warning" :icon="VideoPause" class="send-btn" @click="onStop">停止</el-button>
      </div>
      <div v-if="currentSession" class="session-hint">
        当前会话绑定知识库 #{{ currentSession.kbId }}
      </div>
    </section>
  </div>
</template>

<style scoped>
.chat-page {
  display: flex;
  height: calc(100vh - var(--app-header-h));
  overflow: hidden;
}
.session-pane {
  width: 288px;
  flex: none;
  display: flex;
  flex-direction: column;
  border-right: 1px solid var(--wb-border);
  background: rgba(255, 255, 255, 0.72);
  backdrop-filter: blur(8px);
}
.pane-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px 16px 8px;
}
.pane-title {
  font-size: 14px;
  font-weight: 650;
  color: var(--wb-text);
}
.pane-count {
  min-width: 22px;
  height: 20px;
  padding: 0 7px;
  border-radius: 10px;
  background: var(--wb-primary-soft);
  color: var(--wb-primary);
  font-size: 12px;
  line-height: 20px;
  text-align: center;
}
.new-session {
  padding: 4px 12px 12px;
  display: flex;
  gap: 8px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.kb-select {
  flex: 1;
}
.session-list {
  flex: 1;
  overflow: auto;
  padding: 8px;
}
.session-item {
  position: relative;
  padding: 10px 12px;
  border: 1px solid transparent;
  border-radius: 10px;
  cursor: pointer;
  margin-bottom: 4px;
  transition: background 0.16s ease, border-color 0.16s ease;
}
.session-item:hover {
  background: var(--el-fill-color-light);
}
.session-item.active {
  background: var(--wb-primary-soft);
  border-color: var(--el-color-primary-light-8);
}
.session-item.active::before {
  content: '';
  position: absolute;
  left: 0;
  top: 12px;
  bottom: 12px;
  width: 3px;
  border-radius: 3px;
  background: var(--wb-gradient);
}
.session-title {
  font-size: 14px;
  font-weight: 500;
  color: var(--wb-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.session-meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  color: var(--wb-text-muted);
  font-size: 12px;
  margin-top: 4px;
}
.chat-pane {
  flex: 1;
  display: flex;
  flex-direction: column;
  min-width: 0;
}
.msg-list {
  flex: 1;
  overflow: auto;
  padding: 22px 26px;
}
.metrics {
  margin-top: 6px;
  color: var(--wb-text-muted);
  font-size: 12px;
}
.rewrite-hint {
  margin-top: 6px;
  padding: 2px 8px;
  display: inline-block;
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning-dark-2);
  border-radius: 5px;
  font-size: 12px;
}
.input-bar {
  display: flex;
  gap: 12px;
  margin: 0 24px 12px;
  padding: 12px;
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius-lg);
  background: #fff;
  box-shadow: var(--wb-shadow-sm);
  align-items: flex-end;
}
.input-bar :deep(.el-textarea__inner) {
  border-radius: 10px;
  box-shadow: none;
  padding: 8px 10px;
  background: var(--el-fill-color-lighter);
}
.send-btn {
  height: 60px;
  width: 86px;
  border-radius: 10px;
}
.session-hint {
  padding: 0 26px 12px;
  color: var(--wb-text-muted);
  font-size: 12px;
}
</style>
