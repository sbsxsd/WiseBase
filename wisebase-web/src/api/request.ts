import axios, { AxiosError, type AxiosRequestConfig, type AxiosResponse } from 'axios'
import { ElMessage } from 'element-plus'
import type { ApiResult } from './types'

/**
 * axios 实例：dev 环境由 Vite 代理 /api 到各后端服务，无需 baseURL。
 * 职责：
 * 1. 请求拦截 — 自动附加 Authorization: Bearer {token}
 * 2. 响应拦截 — 后端约定「业务错误返回 HTTP 200 + body.code≠200」，
 *    在此统一拆包：code=200 时 resolve 完整 body（分页需要顶层 total），
 *    其余弹错误提示并 reject
 * 3. 401 处理 — HTTP 401 或 body code=401 都视为登录过期，
 *    清除本地凭据并跳转登录页
 */
const instance = axios.create({
  timeout: 30000
})

instance.interceptors.request.use((config) => {
  const token = localStorage.getItem('wb_token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

/** 清除本地凭据并跳登录页（axios 拦截器与 SSE onopen 共用，保证 401 行为一致） */
export function gotoLogin() {
  localStorage.removeItem('wb_token')
  localStorage.removeItem('wb_user')
  // 避免在 request.ts 里 import router 造成循环依赖，直接用 location
  if (!window.location.pathname.startsWith('/login')) {
    window.location.href = '/login'
  }
}

instance.interceptors.response.use(
  // 拦截器统一拆包返回 ApiResult，因此返回值类型放宽为 any
  (resp: AxiosResponse): any => {
    const body = resp.data as ApiResult<unknown>
    // 非标准返回体（如 actuator）原样透传
    if (!body || typeof body !== 'object' || !('code' in body)) {
      return body
    }
    if (body.code === 200) {
      return body
    }
    if (body.code === 401) {
      gotoLogin()
      return Promise.reject(new Error('登录已过期，请重新登录'))
    }
    ElMessage.error(body.message || `请求失败（${body.code}）`)
    return Promise.reject(new Error(body.message))
  },
  (error: AxiosError<ApiResult<unknown>>) => {
    if (error.response?.status === 401) {
      gotoLogin()
      return Promise.reject(new Error('登录已过期，请重新登录'))
    }
    const msg = error.response?.data?.message || error.message || '网络异常'
    ElMessage.error(msg)
    return Promise.reject(error)
  }
)

/**
 * 类型化封装：拦截器已把响应拆包为 ApiResult，
 * 这里把方法签名声明为直接返回 Promise<ApiResult<T>>，
 * 调用方写 request.get<KbDocument>(...) 拿到的就是拆包后的结果。
 */
interface TypedAxios {
  get<T = unknown>(url: string, config?: AxiosRequestConfig): Promise<ApiResult<T>>
  post<T = unknown>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<ApiResult<T>>
  put<T = unknown>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<ApiResult<T>>
  delete<T = unknown>(url: string, config?: AxiosRequestConfig): Promise<ApiResult<T>>
}

export const request = instance as unknown as TypedAxios
export default request
