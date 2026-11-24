import request from './request'
import type { PageQuery } from './types'

// ============ 知识库 ============
export interface KnowledgeBase {
  id: number
  name: string
  description?: string
  embeddingModel: string
  sliceStrategy: 'RECURSIVE' | 'FIXED' | 'SEMANTIC'
  sliceSize: number
  sliceOverlap: number
  /** PRIVATE 仅创建者可见 / TENANT 租户内可读 */
  visibility: 'PRIVATE' | 'TENANT'
  /** 创建者用户ID */
  ownerId: number
  /** 当前用户是否可改删（创建者或 ADMIN）；租户共享库对其他人只读 */
  manageable: boolean
  docCount: number
  createTime: string
  updateTime: string
}

export interface KbCreateRequest {
  name: string
  description?: string
  sliceStrategy?: string
  sliceSize?: number
  sliceOverlap?: number
  visibility?: 'PRIVATE' | 'TENANT'
}

export function createKb(data: KbCreateRequest) {
  return request.post<KnowledgeBase>('/api/kb', data)
}

export function listKb(params: PageQuery & { keyword?: string; visibility?: string }) {
  return request.get<KnowledgeBase[]>('/api/kb', { params })
}

export function getKb(id: number) {
  return request.get<KnowledgeBase>(`/api/kb/${id}`)
}

export function updateKb(id: number, data: KbCreateRequest) {
  return request.put<KnowledgeBase>(`/api/kb/${id}`, data)
}

export function deleteKb(id: number) {
  return request.delete(`/api/kb/${id}`)
}

// ============ 文档 ============
export type DocStatus = 'UPLOADED' | 'PARSING' | 'SLICING' | 'EMBEDDING' | 'INDEXING' | 'COMPLETED' | 'FAILED'

export interface KbDocument {
  id: number
  kbId: number
  docName: string
  docType: string
  fileSize: number
  status: DocStatus
  failReason?: string
  chunkCount: number
  retryCount: number
  createTime: string
}

export function uploadDoc(kbId: number, file: File) {
  const form = new FormData()
  form.append('file', file)
  return request.post<KbDocument>(`/api/kb/${kbId}/documents`, form, {
    headers: { 'Content-Type': 'multipart/form-data' },
    // WEB-03：大文件上传独立超时——全局 30s 对 50MB 上传过紧，单独放宽到 3 分钟
    timeout: 180000
  })
}

export function listDocs(kbId: number, params: PageQuery & { keyword?: string; status?: string }) {
  return request.get<KbDocument[]>(`/api/kb/${kbId}/documents`, { params })
}

export function deleteDoc(id: number) {
  return request.delete(`/api/documents/${id}`)
}

export function retryDoc(id: number) {
  return request.post(`/api/documents/${id}/retry`)
}

export interface Chunk {
  id: number
  seq: number
  content: string
  tokenCount: number
}

export function listChunks(docId: number) {
  return request.get<Chunk[]>(`/api/documents/${docId}/chunks`)
}

// ============ 混合检索（Day5 调试页用） ============
export interface SearchHit {
  chunkId: number
  docId: number
  docName: string
  seq: number
  content: string
  /** RRF 融合得分，仅用于排序展示 */
  score: number
  /** W6：Rerank 精排语义相关度（0~1，有绝对含义）；精排降级时为 null */
  rerankScore?: number | null
}

export function search(kbId: number, query: string, topK = 5) {
  return request.post<SearchHit[]>('/api/search', { kbId, query, topK })
}
