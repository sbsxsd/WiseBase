/** 与 wisebase-common 的 Result/PageResult 对齐的统一返回体 */
export interface ApiResult<T> {
  code: number
  message: string
  data: T
  traceId?: string
  success?: boolean
  // 分页接口（PageResult）扩展字段
  total?: number
  pageNum?: number
  pageSize?: number
  pages?: number
}

/** 分页查询参数基类 */
export interface PageQuery {
  pageNum?: number
  pageSize?: number
}
