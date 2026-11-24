import { fetchEventSource } from '@microsoft/fetch-event-source'
import request, { gotoLogin } from './request'

// ============ 类型 ============
export interface ChatSession {
  id: number
  kbId: number
  title?: string
  messageCount: number
  createTime: string
  updateTime: string
}

/** 引用溯源条目（refs 事件与消息历史中的结构一致） */
export interface ChatRef {
  chunkId: number
  docId: number
  docName: string
  seq: number
  content: string
  score: number
}

/** done 事件携带的延迟指标 */
export interface DoneInfo {
  messageId: number
  model: string
  inputTokens: number
  outputTokens: number
  latencyMs: number
  firstTokenMs: number
}

export interface ChatMsg {
  /** ASSISTANT 消息落库后的 id（done 事件或历史返回） */
  id?: number
  role: 'USER' | 'ASSISTANT'
  content: string
  refs?: ChatRef[]
  model?: string
  inputTokens?: number
  outputTokens?: number
  latencyMs?: number
  firstTokenMs?: number
  feedback?: number | null
  /** W6：实际送检索的改写查询（与用户原话不同时前端展示，便于观察 Query 改写效果） */
  searchQuery?: string
  /** 前端临时标记：该条助手消息正在流式生成 */
  streaming?: boolean
}

// ============ 会话 CRUD ============
export function createSession(kbId: number) {
  return request.post<ChatSession>('/api/chat/sessions', { kbId })
}

/** 会话列表（分页；侧边栏一次取 100 条，超出由后端 total 兜底，S4#44） */
export function listSessions(pageNum = 1, pageSize = 100) {
  return request.get<ChatSession[]>('/api/chat/sessions', { params: { pageNum, pageSize } })
}

export function deleteSession(id: number) {
  return request.delete(`/api/chat/sessions/${id}`)
}

export function listMessages(sessionId: number) {
  return request.get<ChatMsg[]>(`/api/chat/sessions/${sessionId}/messages`)
}

export function sendFeedback(messageId: number, feedback: 1 | -1) {
  return request.post(`/api/chat/messages/${messageId}/feedback`, { feedback })
}

// ============ SSE 流式问答 ============
/** start 事件数据：userMessageId + W6 新增的实际检索查询 */
export interface AskStartInfo {
  userMessageId: number
  searchQuery?: string
}

export interface AskHandlers {
  onStart?(info: AskStartInfo): void
  onRefs?(refs: ChatRef[]): void
  onDelta?(text: string): void
  onDone?(info: DoneInfo): void
  onError?(message: string): void
}

/**
 * RAG 流式问答（POST + SSE）。
 * 浏览器原生 EventSource 只支持 GET 且不能带 Authorization 头，
 * 因此用 @microsoft/fetch-event-source（基于 fetch）：
 * - 事件协议与后端一一对应：start → refs → delta* → done / error
 * - signal 由调用方持有，用于中断生成
 * - onerror 抛出异常以禁止组件库自动重连（问答场景重连会重复提问）
 */
export async function askSSE(sessionId: number, question: string, handlers: AskHandlers, signal: AbortSignal) {
  await fetchEventSource(`/api/chat/sessions/${sessionId}/messages`, {
    method: 'POST',
    // Q-01：JWT 走 HttpOnly Cookie，同源 fetch 自动携带，无需 Authorization 头
    headers: {
      'Content-Type': 'application/json'
    },
    body: JSON.stringify({ question }),
    signal,
    openWhenHidden: true,
    async onopen(resp) {
      if (resp.ok && resp.headers.get('content-type')?.includes('text/event-stream')) return
      // S3#29：与 axios 拦截器统一——HTTP 401 = 登录过期，清凭据跳登录
      if (resp.status === 401) {
        gotoLogin()
        throw new Error('登录已过期，请重新登录')
      }
      // 非 SSE 响应（配额不足/参数错误/服务异常等），读取后端标准错误体提示
      let message = `请求失败（HTTP ${resp.status}）`
      try {
        const body = await resp.json()
        if (body?.message) message = body.message
      } catch { /* ignore */ }
      throw new Error(message)
    },
    onmessage(ev) {
      let data: Record<string, unknown> | unknown[] | null = null
      try {
        data = ev.data ? JSON.parse(ev.data) : null
      } catch {
        return
      }
      switch (ev.event) {
        case 'start': {
          const info = (data ?? {}) as unknown as AskStartInfo
          handlers.onStart?.({ userMessageId: info.userMessageId ?? 0, searchQuery: info.searchQuery })
          break
        }
        case 'refs':
          handlers.onRefs?.(data as ChatRef[])
          break
        case 'delta':
          handlers.onDelta?.((data as { text: string })?.text ?? '')
          break
        case 'done':
          handlers.onDone?.(data as unknown as DoneInfo)
          break
        case 'error':
          handlers.onError?.((data as { message: string })?.message || '问答失败，请稍后重试')
          break
      }
    },
    onerror(err) {
      // 抛出让 fetchEventSource 停止内置重试，错误由调用方 catch 处理
      throw err
    }
  })
}
