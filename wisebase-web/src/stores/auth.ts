import { ref } from 'vue'
import { defineStore } from 'pinia'
import * as authApi from '@/api/auth'
import type { LoginUser } from '@/api/auth'

/**
 * 读取本地用户信息：localStorage 可能被手动改坏（非法 JSON），
 * 解析失败时清掉脏数据回落到未登录态，避免整个应用白屏（S4#42）
 */
function readStoredUser(): LoginUser | null {
  try {
    return JSON.parse(localStorage.getItem('wb_user') || 'null')
  } catch {
    localStorage.removeItem('wb_user')
    return null
  }
}

/**
 * 登录态仓库（Q-01）：JWT 改由服务端签发 HttpOnly Cookie 携带，
 * 前端不再持久化 token（XSS 无法窃取凭据）；localStorage 只存非敏感的用户资料
 * 用于刷新页面即时渲染，登录态的最终裁决始终以接口 401 为准。
 */
export const useAuthStore = defineStore('auth', () => {
  const user = ref<LoginUser | null>(readStoredUser())

  async function login(username: string, password: string) {
    // Cookie 由后端登录响应直接签发（HttpOnly），前端不接触 token 本体
    await authApi.login({ username, password })
    // 登录后立即拉取用户信息；失败不阻塞登录流程
    try {
      const me = await authApi.me()
      user.value = me.data
    } catch {
      user.value = { id: 0, tenantId: 0, username }
    }
    localStorage.setItem('wb_user', JSON.stringify(user.value))
  }

  async function logout() {
    // 先清本地状态再请求服务端（Cookie 清除失败不影响本地登出）
    user.value = null
    localStorage.removeItem('wb_user')
    try {
      await authApi.logout()
    } catch {
      /* ignore */
    }
  }

  return { user, login, logout }
})
