<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { askLessonSSE, listLessonMessages, sendLessonFeedback, supplementLesson } from '@/api/teach'
import type { TeachQaMessage } from '@/api/teach'
import { renderMarkdown } from '@/utils/markdown'
import { CaretBottom, CaretTop } from '@element-plus/icons-vue'

/**
 * 课中问答面板（「不懂就问」）：
 * - 就当前文档提问，上下文由后端组装（当前章节正文 + 本文档已引用来源 + 最近 3 轮）
 * - SSE 流式渲染回答（start → refs → delta* → done / error，协议与 chat 一致）
 * - 回答可点赞/点踩，可「沉淀为补充章节」（文档末尾追加 SUPPLEMENT 章节，版本 +1）
 */
const props = defineProps<{
  lessonId: number
  /** 当前阅读到的章节 seq，随提问一并提交作为上下文 */
  activeSeq?: number | null
  /** 正文生成完成后才允许提问 */
  canAsk: boolean
}>()

const emit = defineEmits<{ supplemented: [] }>()

const messages = ref<TeachQaMessage[]>([])
const input = ref('')
const sending = ref(false)
const listEl = ref<HTMLElement | null>(null)
/** 流式回答的节流 HTML（打字机效果，300ms 重绘一次） */
const streamingHtml = ref('')
let renderTimer: number | undefined
let abortController: AbortController | null = null
let disposed = false

async function loadHistory() {
  try {
    const body = await listLessonMessages(props.lessonId)
    if (disposed) return
    messages.value = body.data || []
    await nextTick()
    scrollBottom()
  } catch {
    // 历史加载失败不打断阅读，输入区仍可用
  }
}

function rendered(content: string): string {
  return renderMarkdown(content)
}

function scrollBottom() {
  const el = listEl.value
  if (el) el.scrollTop = el.scrollHeight
}

/** 流式 delta 节流重绘：避免每个 token 都做一次 markdown 渲染 */
function scheduleStreamRender(text: string) {
  if (renderTimer) {
    window.clearTimeout(renderTimer)
  }
  renderTimer = window.setTimeout(() => {
    renderTimer = undefined
    streamingHtml.value = renderMarkdown(text)
    scrollBottom()
  }, 300)
}

async function send() {
  const question = input.value.trim()
  if (!props.canAsk || !question || sending.value) return
  input.value = ''
  sending.value = true
  messages.value.push({ role: 'USER', content: question })
  const assistant: TeachQaMessage = { role: 'ASSISTANT', content: '', streaming: true, refs: [] }
  messages.value.push(assistant)
  streamingHtml.value = ''
  await nextTick()
  scrollBottom()

  abortController = new AbortController()
  try {
    await askLessonSSE(
      props.lessonId,
      { question, sectionSeq: props.activeSeq ?? null },
      {
        onRefs(refs) {
          assistant.refs = refs
        },
        onDelta(text) {
          assistant.content += text
          scheduleStreamRender(assistant.content)
        },
        onDone(info) {
          assistant.id = info.messageId
          assistant.model = info.model
          assistant.streaming = false
        },
        onError(message) {
          assistant.streaming = false
          assistant.error = message
        }
      },
      abortController.signal
    )
  } catch (e) {
    // 主动停止与网络错误都落到这里；后端会兜底落库已生成的部分回答
    assistant.streaming = false
    if (!assistant.error && e instanceof Error && e.name !== 'AbortError') {
      assistant.error = e.message || '问答失败，请稍后重试'
    }
  } finally {
    sending.value = false
    abortController = null
    if (renderTimer) {
      window.clearTimeout(renderTimer)
      renderTimer = undefined
    }
    streamingHtml.value = ''
    scrollBottom()
  }
}

function stop() {
  abortController?.abort()
}

async function onFeedback(msg: TeachQaMessage, value: 1 | -1) {
  if (!msg.id) return
  try {
    await sendLessonFeedback(props.lessonId, msg.id, value)
    // 再次点击同一反馈视为取消
    msg.feedback = msg.feedback === value ? null : value
  } catch {
    // 失败提示由 axios 拦截器统一弹出
  }
}

async function onSupplement(msg: TeachQaMessage) {
  if (!msg.id || msg.supplemented) return
  const ok = await ElMessageBox.confirm(
    '确定把这条回答沉淀为补充章节？将在文档末尾追加一个「补充」章节并创建新版本。',
    '沉淀为补充章节',
    { type: 'info', confirmButtonText: '沉淀', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return
  try {
    await supplementLesson(props.lessonId, msg.id)
    msg.supplemented = true
    ElMessage.success('已沉淀为补充章节')
    emit('supplemented')
  } catch {
    // 失败提示由 axios 拦截器统一弹出
  }
}

onMounted(loadHistory)

onBeforeUnmount(() => {
  disposed = true
  abortController?.abort()
  if (renderTimer) window.clearTimeout(renderTimer)
})
</script>

<template>
  <aside class="qa-panel">
    <div v-if="!canAsk" class="qa-disabled">正文生成完成后即可提问</div>
    <template v-else>
      <div ref="listEl" class="qa-messages">
        <el-empty
          v-if="!messages.length"
          description="有问题随时问，例如：这一章的代码示例能再讲细一点吗？"
          :image-size="60"
        />
        <div
          v-for="(msg, i) in messages"
          :key="i"
          class="qa-msg"
          :class="msg.role === 'USER' ? 'is-user' : 'is-ai'"
        >
          <div v-if="msg.role === 'USER'" class="qa-bubble user-bubble">{{ msg.content }}</div>
          <div v-else class="qa-bubble ai-bubble">
            <div
              v-if="msg.streaming"
              class="ai-html"
              v-html="streamingHtml || '<p>思考中…</p>'"
            />
            <div v-else-if="msg.error" class="ai-error">{{ msg.error }}</div>
            <div v-else class="ai-html" v-html="rendered(msg.content)" />
            <div v-if="msg.refs?.length" class="ai-refs">
              <span
                v-for="r in msg.refs"
                :key="r.index"
                class="ref-chip"
                :title="r.docName || ''"
              >
                [S{{ r.index }}] {{ r.docName || '来源' }}
              </span>
            </div>
            <div v-if="!msg.streaming && msg.id && !msg.error" class="ai-actions">
              <button
                class="action-btn"
                :class="{ on: msg.feedback === 1 }"
                title="有帮助"
                @click="onFeedback(msg, 1)"
              >
                <el-icon><CaretTop /></el-icon>赞
              </button>
              <button
                class="action-btn"
                :class="{ on: msg.feedback === -1 }"
                title="没帮助"
                @click="onFeedback(msg, -1)"
              >
                <el-icon><CaretBottom /></el-icon>踩
              </button>
              <span class="action-divider" />
              <button
                class="action-btn supplement"
                :disabled="msg.supplemented"
                :title="msg.supplemented ? '已沉淀为补充章节' : '把这条回答追加为文档末尾的补充章节'"
                @click="onSupplement(msg)"
              >
                {{ msg.supplemented ? '已沉淀' : '沉淀为补充章节' }}
              </button>
            </div>
          </div>
        </div>
      </div>
      <div class="qa-input">
        <el-input
          v-model="input"
          type="textarea"
          :rows="2"
          resize="none"
          :disabled="sending"
          placeholder="针对本章内容提问，Ctrl+Enter 发送"
          @keydown.enter.ctrl="send"
        />
        <div class="input-actions">
          <span class="input-hint">回答基于本章正文与文档引用来源</span>
          <el-button v-if="sending" size="small" @click="stop">停止</el-button>
          <el-button v-else size="small" type="primary" :disabled="!input.trim()" @click="send">
            发送
          </el-button>
        </div>
      </div>
    </template>
  </aside>
</template>

<style scoped>
.qa-panel {
  display: flex;
  flex-direction: column;
  background: #fff;
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius-lg);
  box-shadow: var(--wb-shadow-xs);
  padding: 12px;
  gap: 10px;
}
.qa-disabled {
  padding: 24px 12px;
  text-align: center;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.qa-messages {
  flex: 1;
  min-height: 200px;
  max-height: 520px;
  overflow: auto;
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding-right: 2px;
}
.qa-msg {
  display: flex;
}
.qa-msg.is-user {
  justify-content: flex-end;
}
.qa-msg.is-ai {
  justify-content: flex-start;
}
.qa-bubble {
  max-width: 92%;
  border-radius: 10px;
  font-size: 13px;
  line-height: 1.7;
}
.user-bubble {
  padding: 8px 12px;
  background: var(--wb-gradient);
  color: #fff;
  white-space: pre-wrap;
  word-break: break-word;
}
.ai-bubble {
  padding: 10px 12px;
  background: var(--el-fill-color-lighter);
  color: var(--el-text-color-primary);
  word-break: break-word;
}
.ai-html :deep(p) {
  margin: 6px 0;
}
.ai-html :deep(p:first-child) {
  margin-top: 0;
}
.ai-html :deep(p:last-child) {
  margin-bottom: 0;
}
.ai-html :deep(ul),
.ai-html :deep(ol) {
  margin: 6px 0;
  padding-left: 20px;
}
.ai-html :deep(code) {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 12px;
  padding: 1px 5px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary-dark-2);
  border-radius: 4px;
}
.ai-html :deep(pre) {
  margin: 8px 0;
  padding: 10px 12px;
  background: #1e293b;
  color: #e2e8f0;
  border-radius: 8px;
  overflow: auto;
  font-size: 12px;
}
.ai-html :deep(pre code) {
  padding: 0;
  background: transparent;
  color: inherit;
}
.ai-error {
  color: var(--el-color-danger);
  font-size: 12px;
}
.ai-refs {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 8px;
}
.ref-chip {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding: 1px 8px;
  border-radius: 10px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  font-size: 11px;
}
.ai-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}
.action-btn {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  border: none;
  background: transparent;
  padding: 2px 6px;
  border-radius: 6px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  cursor: pointer;
  transition: background 0.15s, color 0.15s;
}
.action-btn:hover {
  background: var(--el-fill-color);
  color: var(--el-text-color-primary);
}
.action-btn.on {
  color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
}
.action-btn.supplement {
  color: var(--el-color-primary);
  font-weight: 500;
}
.action-btn:disabled {
  color: var(--el-text-color-placeholder);
  cursor: not-allowed;
}
.action-divider {
  width: 1px;
  height: 14px;
  background: var(--el-border-color-lighter);
}
.qa-input {
  border-top: 1px solid var(--el-border-color-lighter);
  padding-top: 10px;
}
.input-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 8px;
}
.input-hint {
  font-size: 11px;
  color: var(--el-text-color-placeholder);
}
</style>
