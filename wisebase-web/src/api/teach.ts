import request from './request'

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

export function getLessonSections(id: number, version?: number) {
  return request.get<TeachSection[]>(`/api/teach/lessons/${id}/sections`, { params: { version } })
}

export function reportProgress(id: number, body: { progress: number; completed?: boolean }) {
  return request.put<void>(`/api/teach/lessons/${id}/progress`, body)
}
