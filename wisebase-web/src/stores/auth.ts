import { ref } from 'vue'
import { defineStore } from 'pinia'
import * as authApi from '@/api/auth'
import type { LoginUser } from '@/api/auth'

/**
 * 登录态仓库：token 与用户信息持久化到 localStorage，
 * 刷新页面不丢登录态；登出清理并跳转由调用方（或 401 拦截）处理。
 */
export const useAuthStore = defineStore('auth', () => {
  const token = ref(localStorage.getItem('wb_token') || '')
  const user = ref<LoginUser | null>(JSON.parse(localStorage.getItem('wb_user') || 'null'))

  async function login(username: string, password: string) {
    const body = await authApi.login({ username, password })
    token.value = body.data.token
    localStorage.setItem('wb_token', token.value)
    // 登录后立即拉取用户信息；失败不阻塞登录流程
    try {
      const me = await authApi.me()
      user.value = me.data
    } catch {
      user.value = { id: 0, tenantId: 0, username }
    }
    localStorage.setItem('wb_user', JSON.stringify(user.value))
  }

  function logout() {
    token.value = ''
    user.value = null
    localStorage.removeItem('wb_token')
    localStorage.removeItem('wb_user')
  }

  return { token, user, login, logout }
})
