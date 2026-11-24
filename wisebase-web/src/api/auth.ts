import request from './request'

/** 登录用户信息（/api/auth/me 返回） */
export interface LoginUser {
  id: number
  tenantId: number
  username: string
  nickname?: string
  role?: string
}

export function login(data: { username: string; password: string }) {
  return request.post<{ token: string }>('/api/auth/login', data)
}

export function register(data: { username: string; password: string; nickname?: string }) {
  return request.post('/api/auth/register', data)
}

export function me() {
  return request.get<LoginUser>('/api/auth/me')
}

/** 退出登录：服务端清除 HttpOnly Cookie（Q-01） */
export function logout() {
  return request.post('/api/auth/logout')
}
