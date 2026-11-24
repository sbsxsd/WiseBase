import { reactive, ref } from 'vue'
import { defineStore } from 'pinia'
import {
  askSSE,
  createSession,
  deleteSession,
  listMessages,
  listSessions,
  sendFeedback
} from '@/api/chat'
import type { ChatMsg, ChatSession } from '@/api/chat'

/**
 * 对话仓库：
 * - sessions      左侧会话列表
 * - messages      当前会话消息（历史 + 流式增量共用一个数组）
 * - streaming     是否正在接收 SSE 流（控制输入框与停止按钮）
 * 发送流程（对应后端事件协议）：
 *   发送即 push USER 气泡与空的 ASSISTANT 占位气泡
 *   → start 记录 userMessageId
 *   → refs 填充占位气泡的引用列表（先渲染溯源骨架）
 *   → delta* 逐段追加 content（打字机）
 *   → done 写回消息 id/模型/指标，结束 streaming
 *   → error 标记占位气泡为错误文案
 */
export const useChatStore = defineStore('chat', () => {
  const sessions = ref<ChatSession[]>([])
  const currentSessionId = ref<number | null>(null)
  const messages = ref<ChatMsg[]>([])
  const streaming = ref(false)

  let abortController: AbortController | null = null
  // 请求序号：切换会话后丢弃过期的历史响应，防止旧会话消息覆盖新会话（CHAT-02）
  let loadSeq = 0

  async function loadSessions() {
    const body = await listSessions()
    sessions.value = body.data
  }

  async function newSession(kbId: number) {
    const body = await createSession(kbId)
    await loadSessions()
    currentSessionId.value = body.data.id
    loadSeq++
    messages.value = []
    return body.data
  }

  async function removeSession(id: number) {
    await deleteSession(id)
    if (currentSessionId.value === id) {
      currentSessionId.value = null
      loadSeq++
      messages.value = []
    }
    await loadSessions()
  }

  async function loadMessages(sessionId: number) {
    const seq = ++loadSeq
    currentSessionId.value = sessionId
    const body = await listMessages(sessionId)
    if (seq !== loadSeq) return // 期间已切换会话/重置列表，丢弃过期响应
    messages.value = body.data
  }

  /** 中断当前生成（SSE abort） */
  function stopStreaming() {
    abortController?.abort()
    abortController = null
  }

  async function send(question: string) {
    if (!currentSessionId.value || streaming.value) return
    const sessionId = currentSessionId.value

    // 1. 本地先渲染用户气泡 + 助手占位气泡
    messages.value.push({ role: 'USER', content: question })
    // CHAT-01：占位气泡必须是 reactive 代理——直接修改原始对象会绕过依赖收集，
    // 流式增量（content/refs）不会触发视图更新
    const placeholder = reactive<ChatMsg>({ role: 'ASSISTANT', content: '', streaming: true, refs: [] })
    messages.value.push(placeholder)

    streaming.value = true
    abortController = new AbortController()
    let failed = false

    try {
      await askSSE(
        sessionId,
        question,
        {
          onStart(info) {
            // 后端已落库 USER 消息，回填 id 便于对账（可选）
            const lastUser = [...messages.value].reverse().find((m) => m.role === 'USER')
            if (lastUser) lastUser.id = info.userMessageId
            // W6：记录实际检索查询，与原话不同说明 Query 改写生效
            if (info.searchQuery && info.searchQuery !== question) {
              placeholder.searchQuery = info.searchQuery
            }
          },
          onRefs(refs) {
            placeholder.refs = refs
          },
          onDelta(text) {
            placeholder.content += text
          },
          onDone(info) {
            placeholder.streaming = false
            placeholder.id = info.messageId
            placeholder.model = info.model
            placeholder.inputTokens = info.inputTokens
            placeholder.outputTokens = info.outputTokens
            placeholder.latencyMs = info.latencyMs
            placeholder.firstTokenMs = info.firstTokenMs
            placeholder.feedback = null
          },
          onError(message) {
            failed = true
            placeholder.streaming = false
            placeholder.content = message
          }
        },
        abortController.signal
      )
    } catch (err) {
      // AbortError = 用户主动停止；其余为网络/服务异常。
      // S3#29：后端前置拒绝（配额/参数/权限等）现走 HTTP 错误体，onopen 会抛出带真实原因的 Error，直接展示
      const aborted = err instanceof DOMException && err.name === 'AbortError'
      const reason = err instanceof Error && err.message ? err.message : ''
      placeholder.streaming = false
      if (aborted) {
        placeholder.content = placeholder.content || '（已停止生成）'
      } else if (!failed) {
        placeholder.content = placeholder.content || reason || '网络异常，请稍后重试'
      }
    } finally {
      streaming.value = false
      abortController = null
      // 刷新会话列表（标题/消息数/更新时间可能变化）
      loadSessions().catch(() => undefined)
    }
  }

  async function feedback(messageId: number, value: 1 | -1) {
    await sendFeedback(messageId, value)
    const msg = messages.value.find((m) => m.id === messageId)
    if (msg) msg.feedback = value
  }

  return {
    sessions,
    currentSessionId,
    messages,
    streaming,
    loadSessions,
    newSession,
    removeSession,
    loadMessages,
    send,
    stopStreaming,
    feedback
  }
})
