import request from './request'
import type { ApiResult } from './types'

/** 每日简报（与后端 DigestVO 对齐） */
export interface DailyDigest {
  id: number
  digestDate: string
  kbId: number
  content: string
  sources: string[]
  createTime?: string
}

/** 最新一份简报（无数据时 data 为 null） */
export function fetchLatestDigest(): Promise<ApiResult<DailyDigest | null>> {
  return request.get<DailyDigest | null>('/agent/digests/latest')
}

/** 指定日期简报 */
export function fetchDigestByDate(date: string): Promise<ApiResult<DailyDigest | null>> {
  return request.get<DailyDigest | null>('/agent/digests', { params: { date } })
}

/** 手动生成（仅 ADMIN） */
export function runDigest(params?: { date?: string; force?: boolean }): Promise<ApiResult<DailyDigest>> {
  return request.post<DailyDigest>('/agent/digests/run', null, { params })
}
