import request from './request'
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
