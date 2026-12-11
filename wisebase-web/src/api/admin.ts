import request from './request'
import type { PageQuery } from './types'

// ============ 租户配额 ============
export interface TenantQuota {
  id: number
  name: string
  quotaToken: number
  usedToken: number
  usagePercent: number
  quotaStorage: number
  status: number
  createTime: string
}

export interface QuotaUpdateRequest {
  quotaToken: number
  quotaStorage: number
}

export function listTenants(params: PageQuery & { keyword?: string }) {
  return request.get<TenantQuota[]>('/api/admin/tenants', { params })
}

export function updateTenantQuota(id: number, data: QuotaUpdateRequest) {
  return request.put<TenantQuota>(`/api/admin/tenants/${id}/quota`, data)
}

export function resetTenantUsage(id: number) {
  return request.post<TenantQuota>(`/api/admin/tenants/${id}/reset-usage`)
}

// ============ 模型配置 ============
export interface ModelConfig {
  id: number
  modelName: string
  provider: string
  priority: number
  baseUrl: string
  maxTokens: number
  status: number
  /** 是否已配置 API Key（后台永不回显明文） */
  apiKeyConfigured: boolean
  createTime: string
  updateTime: string
}

export interface ModelConfigRequest {
  modelName: string
  provider: string
  priority: number
  baseUrl: string
  /** 新增必填；修改时留空表示保持原值 */
  apiKey?: string
  maxTokens: number
  status: number
}

export function listModels() {
  return request.get<ModelConfig[]>('/api/admin/models')
}

export function createModel(data: ModelConfigRequest) {
  return request.post<ModelConfig>('/api/admin/models', data)
}

export function updateModel(id: number, data: ModelConfigRequest) {
  return request.put<ModelConfig>(`/api/admin/models/${id}`, data)
}

export function toggleModelStatus(id: number, status: number) {
  return request.put<ModelConfig>(`/api/admin/models/${id}/status`, null, { params: { status } })
}

export function deleteModel(id: number) {
  return request.delete(`/api/admin/models/${id}`)
}

// ============ 用量报表 ============
export interface ModelUsage {
  model: string
  chatCalls: number
  teachCalls: number
  tokens: number
}

export interface TenantUsage {
  tenantId: number
  tenantName: string
  quotaToken: number
  usedToken: number
  teachTokens: number
  teachCalls: number
}

export interface DailyUsage {
  date: string
  chatTokens: number
  teachTokens: number
  totalTokens: number
  calls: number
}

export interface UsageSummary {
  startDate: string
  endDate: string
  chatPromptTokens: number
  chatCompletionTokens: number
  chatCalls: number
  teachPromptTokens: number
  teachCompletionTokens: number
  teachCalls: number
  totalTokens: number
  byModel: ModelUsage[]
  byTenant: TenantUsage[]
  byDay: DailyUsage[]
}

export function getUsageSummary(params: { startDate?: string; endDate?: string }) {
  return request.get<UsageSummary>('/api/admin/usage/summary', { params })
}
