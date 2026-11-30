import request, { gotoLogin } from './request'
import { fetchEventSource } from '@microsoft/fetch-event-source'
import type { PageQuery } from './types'

/** 章节引用（与后端 CitationVO 对齐）：index 对应正文中的 [S1] */
export interface TeachCitation {
  /** 章节内引用序号，1 对应 [S1] */
  index: number
  sourceId: number
  kbId?: number | null
  chunkId?: number | null
  docId?: number | null
  docName?: string | null
  /** 命中的切片原文 */
  quote?: string | null
  /** 定位串，如 "xxx.md #3" */
  locator?: string | null
  /** Rerank 相关度 0~1，降级时为 null */
  relevance?: number | null
  authorityLevel?: number | null
  sourceType?: string | null
  /** 网页来源：原始链接、域名与发布时间（KB_CHUNK 为空） */
  url?: string | null
  domain?: string | null
  publishedAt?: string | null
  /** 原文快照对象 Key，存在时可申请预签名链接查看快照 */
  snapshotKey?: string | null
  /** 抓取时间 */
  fetchedAt?: string | null
}

export interface TeachSection {
  id: number
  seq: number
  title: string
  status: string
  version: number
  sectionType?: string
  objective?: string
  contentMd?: string
  /** 已渲染并替换 [S1] 为 <sup class="cite" data-source-id="..."> 的安全 HTML */
  contentHtml?: string
  /** 速读档要点摘要（Markdown，惰性生成），未生成为 null */
  summaryMd?: string | null
  citations?: TeachCitation[]
  error?: string | null
}

export interface TeachOutlineSection {
  seq: number
  title: string
  objective?: string
  sectionType?: string
  /** 后端大纲 planner 返回的知识点，保存时原样回传 */
  points?: string[] | null
  needResearch?: boolean | null
  estWords?: number | null
}

export interface TeachLesson {
  id: number
  goalId: number
  planItemId?: number
  title: string
  subtitle?: string
  status: string
  version: number
  outputFormat?: string
  outputLanguage?: string
  summary?: string
  sectionCount: number
  doneSectionCount: number
  sourceCount: number
  citationCount: number
  qualityScore?: number
  learnStatus?: string
  readProgress?: number
  outline?: TeachOutlineSection[]
  sections?: TeachSection[]
}

export function getLesson(id: number) {
  return request.get<TeachLesson>(`/api/teach/lessons/${id}`)
}

/** 学习中心：讲解文档列表条目（不含大纲与章节正文） */
export interface TeachLessonListItem {
  id: number
  goalId: number
  title: string
  subtitle?: string | null
  status: string
  version: number
  sectionCount: number
  doneSectionCount: number
  wordCount?: number | null
  qualityScore?: number | null
  learnStatus?: string | null
  readProgress?: number | null
  lastReadAt?: string | null
  updateTime: string
}

/** 当前用户的讲解文档列表（按更新时间倒序分页） */
export function listLessons(params?: PageQuery) {
  return request.get<TeachLessonListItem[]>('/api/teach/lessons', { params })
}

export function getLessonSections(id: number, version?: number) {
  return request.get<TeachSection[]>(`/api/teach/lessons/${id}/sections`, { params: { version } })
}

/** 获取来源原文快照的短时效预签名链接（仅限本文档引用过的网页来源） */
export function getSnapshotUrl(lessonId: number, sourceId: number) {
  return request.get<{ url: string }>(
    `/api/teach/lessons/${lessonId}/sources/${sourceId}/snapshot-url`
  )
}


export function reportProgress(id: number, body: { progress: number; completed?: boolean }) {
  return request.put<void>(`/api/teach/lessons/${id}/progress`, body)
}

// ============ 文档意图建议 ============

export interface IntentAction {
  key: 'EXPLAIN' | 'MATERIAL' | 'ARCHIVE' | string
  label: string
}

export interface IntentSuggest {
  docId?: number | null
  contentType?: string | null
  confidence?: number | null
  actions: IntentAction[]
  question?: string | null
}

export function suggestIntent(body: { docIds?: number[]; content?: string }) {
  return request.post<IntentSuggest>('/api/teach/intents/suggest', body)
}

// ============ 学习目标与澄清 ============

export interface ClarifyOption {
  label: string
  value: string
}

export interface ClarifyQuestion {
  key: string
  question: string
  options?: ClarifyOption[]
  allowSkip?: boolean
}

export type GoalStatus = 'DRAFT' | 'READY' | 'CONFIRMED' | 'ARCHIVED'

export interface TeachGoal {
  id: number
  title: string
  topic?: string | null
  subject?: string | null
  goalType: 'DOC_TO_LESSON' | 'TOPIC_TO_PATH' | 'CONTENT_TO_EXPLAIN' | string
  status: GoalStatus
  clarityScore: number
  learnerLevel?: string | null
  purpose?: string | null
  timeBudget?: string | null
  ready: boolean
  assumption?: string | null
  questions: ClarifyQuestion[]
  kbIds?: number[] | null
  docIds?: number[] | null
}

export interface CreateGoalRequest {
  title: string
  topic?: string
  subject?: string
  goalType?: string
  kbIds?: number[]
  docIds?: number[]
}

export function createGoal(body: CreateGoalRequest) {
  return request.post<TeachGoal>('/api/teach/goals', body)
}

export function getGoal(id: number) {
  return request.get<TeachGoal>(`/api/teach/goals/${id}`)
}

/** 学习中心：学习目标列表条目（不含澄清问题） */
export interface TeachGoalListItem {
  id: number
  title: string
  topic?: string | null
  subject?: string | null
  goalType: string
  status: GoalStatus
  clarityScore: number
  learnerLevel?: string | null
  purpose?: string | null
  createTime: string
  updateTime: string
}

/** 当前用户的学习目标列表（按更新时间倒序分页） */
export function listGoals(params?: PageQuery) {
  return request.get<TeachGoalListItem[]>('/api/teach/goals', { params })
}

/** 回答澄清问题：answers 为 key → value，content 为自由补充（可选） */
export function answerGoal(id: number, body: { content?: string; answers?: Record<string, string> }) {
  return request.post<TeachGoal>(`/api/teach/goals/${id}/messages`, body)
}

export function confirmGoal(id: number) {
  return request.post<void>(`/api/teach/goals/${id}/confirm`)
}

/** 归档学习目标（不删除其下讲解文档） */
export function archiveGoal(id: number) {
  return request.post<void>(`/api/teach/goals/${id}/archive`)
}

// ============ 讲解文档生成流水线 ============

export interface CreateLessonRequest {
  goalId: number
  planItemId?: number
  kbIds?: number[]
  docIds?: number[]
  title?: string
  outputLanguage?: string
}

export function createLesson(body: CreateLessonRequest) {
  return request.post<TeachLesson>('/api/teach/lessons', body)
}

/** 生成大纲：返回 jobId，随后轮询任务进度，文档状态会变为 OUTLINE_READY */
export function generateOutline(id: number) {
  return request.post<{ jobId: number }>(`/api/teach/lessons/${id}/outline`)
}

export function saveOutline(id: number, sections: TeachOutlineSection[]) {
  return request.put<TeachLesson>(`/api/teach/lessons/${id}/outline`, { sections })
}

export function confirmOutline(id: number) {
  return request.post<void>(`/api/teach/lessons/${id}/confirm`)
}

/** 确认大纲后启动全文生成，返回 jobId */
export function generateLesson(id: number, body: { tokenBudget?: number } = {}) {
  return request.post<{ jobId: number }>(`/api/teach/lessons/${id}/generate`, body)
}

/** 单章重生成（版本 +1），返回 jobId */
export function regenerateSection(id: number, seq: number) {
  return request.post<{ jobId: number }>(`/api/teach/lessons/${id}/sections/${seq}/regenerate`)
}

export function deleteLesson(id: number) {
  return request.delete<void>(`/api/teach/lessons/${id}`)
}

// ============ 学习路线（主题转路线） ============

/** 路线课时条目（progress 汇总时回填 lessonId 等关联字段） */
export interface PlanItem {
  id: number
  seq: number
  title: string
  points?: string[] | null
  prereq?: string[] | null
  resourceTypes?: string[] | null
  /** PENDING / GENERATING / DONE / PARTIAL / FAILED / SKIPPED */
  status: string
  /** 关联的讲解文档 ID，未生成为空 */
  lessonId?: number | null
  lessonStatus?: string | null
  learnStatus?: string | null
}

export interface PlanStage {
  id: number
  seq: number
  title: string
  objective?: string
  outcome?: string
  estHours?: number | null
  items: PlanItem[]
}

/** 路线详情（DRAFT 阶段的结构数据） */
export interface PlanDetail {
  id: number
  goalId: number
  title: string
  summary?: string | null
  learnerLevel?: string | null
  stageCount: number
  itemCount: number
  status: string
  version: number
  stages: PlanStage[]
}

/** 路线进度汇总（含回填后的课时状态，轮询接口） */
export interface PlanProgress {
  planId: number
  status: string
  stageCount: number
  itemCount: number
  doneItemCount: number
  stages: PlanStage[]
}

/** 为目标生成学习路线（异步 PLAN 任务），返回任务与路线 ID */
export function createGoalPlan(goalId: number) {
  return request.post<{ jobId: number; planId: number }>(`/api/teach/goals/${goalId}/plans`)
}

export function getPlan(id: number) {
  return request.get<PlanDetail>(`/api/teach/plans/${id}`)
}

/** 路线进度汇总：惰性对账入口，GENERATING 下轮询此接口收敛状态 */
export function getPlanProgress(id: number) {
  return request.get<PlanProgress>(`/api/teach/plans/${id}/progress`)
}

/** 确认路线（DRAFT → CONFIRMED） */
export function confirmPlan(id: number) {
  return request.post<void>(`/api/teach/plans/${id}/confirm`)
}

/** 批量生成课时讲解（可指定 itemIds，幂等：已有文档的课时自动跳过） */
export function generatePlanLessons(id: number, itemIds?: number[]) {
  return request.post<{
    createdCount: number
    existingCount: number
    created: { itemId: number; lessonId: number; jobId: number }[]
    existing: { itemId: number; lessonId: number }[]
  }>(`/api/teach/plans/${id}/generate`, itemIds?.length ? { itemIds } : {})
}

/** 删除路线（存在课时文档时后端会拒绝） */
export function deletePlan(id: number) {
  return request.delete<void>(`/api/teach/plans/${id}`)
}

// ============ 三档讲解（详细/标准/速读） ============

/**
 * 生成章节速读摘要（同步 LLM，约 10-20 秒）：已有摘要直接返回缓存不再计费。
 * 标准档为前端确定性抽取，无需后端调用。
 */
export function generateSectionSummary(lessonId: number, seq: number) {
  return request.post<{ seq: number; summaryMd: string }>(
    `/api/teach/lessons/${lessonId}/sections/${seq}/summary`
  )
}

/** 当前版本缺失速读摘要的章节序号列表（批量生成进度用） */
export function getMissingSummaries(lessonId: number) {
  return request.get<number[]>(`/api/teach/lessons/${lessonId}/summaries/missing`)
}

// ============ 增量更新提醒 ============

export interface RefreshStaleSource {
  sourceId: number
  docName?: string | null
  url?: string | null
  sourceType?: string | null
  fetchedAt?: string | null
  daysOld?: number | null
  /** 引用该来源的章节序号，用于定位 */
  sectionSeqs: number[]
}

export interface RefreshCheck {
  stale: boolean
  staleCount: number
  /** 阈值天数 */
  staleDays: number
  sources: RefreshStaleSource[]
}

/** 检查文档引用的网页来源是否超过时效阈值（默认 30 天） */
export function getRefreshCheck(lessonId: number) {
  return request.get<RefreshCheck>(`/api/teach/lessons/${lessonId}/refresh-check`)
}

// ============ 随堂测验 ============

export type QuizQuestionType = 'SINGLE' | 'MULTI' | 'SHORT' | 'CODE' | string

export interface TeachQuizQuestion {
  id: number
  seq: number
  questionType: QuizQuestionType
  stem: string
  /** 选择题选项 ["A. ...","B. ..."]，简答/代码题为 null */
  options?: string[] | null
  /** 参考答案（仅判分结果中返回） */
  answer?: string | null
  /** 解析，可含 [Sn] 来源序号（仅判分结果中返回） */
  explain?: string | null
  /** true 正确 / false 错误 / null 简答与代码题无法自动判分 */
  correct?: boolean | null
  userAnswer?: string | null
}

export interface TeachQuiz {
  id: number
  lessonId: number
  sectionId?: number | null
  /** 出题范围章节 seq（全文测验为 null） */
  sectionSeq?: number | null
  status: string
  questions: TeachQuizQuestion[]
  /** 来源列表：解析中的 [Sn] 与此列表对应 */
  refs?: TeachQaRef[]
  createTime?: string
}

export interface QuizSubmitResult {
  quizId: number
  objectiveTotal: number
  correctCount: number
  /** 客观题得分 0-100，无客观题时为 null */
  score?: number | null
  items: TeachQuizQuestion[]
}

/** 生成测验（同步 LLM，约 10-30 秒）：sectionSeq 为空表示全文出题 */
export function generateQuiz(lessonId: number, sectionSeq?: number | null) {
  return request.post<TeachQuiz>(
    `/api/teach/lessons/${lessonId}/quizzes`,
    { sectionSeq: sectionSeq ?? null }
  )
}

/** 最近一次测验（不含答案与解析） */
export function getLatestQuiz(lessonId: number) {
  return request.get<TeachQuiz | null>(`/api/teach/lessons/${lessonId}/quizzes/latest`)
}

/** 提交答案并判分：选择题自动判分，简答/代码题返回参考答案 */
export function submitQuizAnswers(
  lessonId: number,
  quizId: number,
  answers: { seq: number; answer: string }[]
) {
  return request.post<QuizSubmitResult>(
    `/api/teach/lessons/${lessonId}/quizzes/${quizId}/answers`,
    { answers }
  )
}

// ============ 生成任务 ============

export interface TeachJobStep {
  seq: number
  type: string
  refId?: number | null
  title?: string | null
  status: string
  costMs?: number | null
  tokenUsed?: number | null
  error?: string | null
}

export interface TeachJob {
  jobId: number
  jobType: string
  status: string
  phase?: string | null
  progress: number
  totalSteps: number
  doneSteps: number
  failedSteps: number
  tokenUsed?: number | null
  tokenBudget?: number | null
  error?: string | null
  steps?: TeachJobStep[]
}

export function getJob(id: number) {
  return request.get<TeachJob>(`/api/teach/jobs/${id}`)
}

export function retryJob(id: number) {
  return request.post<void>(`/api/teach/jobs/${id}/retry`)
}

// ============ 课中问答（不懂就问） ============

/** 问答引用条目：sourceId 可关联来源面板/快照 */
export interface TeachQaRef {
  index: number
  sourceId?: number | null
  docName?: string | null
  url?: string | null
  authorityLevel?: number | null
}

export interface TeachQaMessage {
  /** ASSISTANT 消息落库后的 id（done 事件或历史返回） */
  id?: number
  role: 'USER' | 'ASSISTANT'
  content: string
  refs?: TeachQaRef[]
  model?: string
  latencyMs?: number
  feedback?: number | null
  /** 前端临时标记：该条回答正在流式生成 */
  streaming?: boolean
  /** 前端临时标记：该条回答已沉淀为补充章节 */
  supplemented?: boolean
  /** 前端临时标记：生成失败信息 */
  error?: string | null
}

export function listLessonMessages(lessonId: number) {
  return request.get<TeachQaMessage[]>(`/api/teach/lessons/${lessonId}/messages`)
}

export function sendLessonFeedback(lessonId: number, messageId: number, feedback: 1 | -1) {
  return request.post<void>(`/api/teach/lessons/${lessonId}/messages/${messageId}/feedback`, { feedback })
}

/** 沉淀补充章节：返回新版本号与补充章节信息 */
export function supplementLesson(lessonId: number, messageId: number) {
  return request.post<{ lessonId: number; version: number; sectionId: number; seq: number }>(
    `/api/teach/lessons/${lessonId}/supplements`,
    { messageId }
  )
}

/** done 事件数据（与 chat 协议字段对齐） */
export interface TeachQaDoneInfo {
  messageId: number
  model: string
  tokenIn: number
  tokenOut: number
  latencyMs: number
}

export interface TeachQaHandlers {
  onStart?(info: { userMessageId: number }): void
  onRefs?(refs: TeachQaRef[]): void
  onDelta?(text: string): void
  onDone?(info: TeachQaDoneInfo): void
  onError?(message: string): void
}

/**
 * 课中问答 SSE（POST + SSE）：事件协议与 chat 一致（start → refs → delta* → done / error）。
 * 浏览器原生 EventSource 不支持 POST，复用 @microsoft/fetch-event-source；
 * onerror 抛出异常禁止自动重连（重连会重复提问）。
 */
export async function askLessonSSE(
  lessonId: number,
  body: { question: string; sectionSeq?: number | null },
  handlers: TeachQaHandlers,
  signal: AbortSignal
) {
  await fetchEventSource(`/api/teach/lessons/${lessonId}/messages`, {
    method: 'POST',
    // JWT 走 HttpOnly Cookie，同源 fetch 自动携带
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
    signal,
    openWhenHidden: true,
    async onopen(resp) {
      if (resp.ok && resp.headers.get('content-type')?.includes('text/event-stream')) return
      if (resp.status === 401) {
        gotoLogin()
        throw new Error('登录已过期，请重新登录')
      }
      let message = `请求失败（HTTP ${resp.status}）`
      try {
        const data = await resp.json()
        if (data?.message) message = data.message
      } catch {
        /* ignore */
      }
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
        case 'start':
          handlers.onStart?.({ userMessageId: (data as { userMessageId?: number })?.userMessageId ?? 0 })
          break
        case 'refs':
          handlers.onRefs?.((data as TeachQaRef[]) ?? [])
          break
        case 'delta':
          handlers.onDelta?.((data as { text: string })?.text ?? '')
          break
        case 'done':
          handlers.onDone?.(data as unknown as TeachQaDoneInfo)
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
