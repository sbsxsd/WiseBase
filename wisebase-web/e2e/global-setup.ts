import { request as pwRequest, type FullConfig } from '@playwright/test'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

/**
 * 全局 setup（在 webServer 启动前运行，因此 API 直连，不走 Vite 代理）：
 * 1. 探测后端栈是否可用（auth 服务注册接口健康度）
 * 2. 可用时注册随机用户并 API 登录，把 HttpOnly Cookie 存入 storageState
 *    —— Cookie 的 domain 是 localhost（不区分端口），对 5173/80 同样生效
 * 3. 不可用时落 backend-down 标记，各 spec 读取后整体 skip
 *
 * AUTH 地址选择：
 * - 本地 jar 直跑（默认）：http://localhost:8081（auth 直连）
 * - 容器化全栈（compose 只暴露 80/8080）：设 E2E_AUTH_URL=http://localhost:8080 走网关
 */
const AUTH_BASE = process.env.E2E_AUTH_URL || 'http://localhost:8081'
const STATE_DIR = path.join(__dirname, '.auth')
const STATE_FILE = path.join(STATE_DIR, 'state.json')
const FLAG_FILE = path.join(STATE_DIR, 'backend.json')

export const E2E_USER_FILE = FLAG_FILE

export default async function globalSetup(_config: FullConfig): Promise<void> {
  fs.mkdirSync(STATE_DIR, { recursive: true })
  const username = `e2e_${Date.now().toString(36)}`
  const password = 'e2e-pass-123'

  const ctx = await pwRequest.newContext({ baseURL: AUTH_BASE })
  try {
    const resp = await ctx.post('/api/auth/register', {
      data: { username, password, nickname: 'E2E 冒烟用户' }
    })
    if (resp.status() === 502 || resp.status() === 503) {
      throw new Error('auth 服务不可达')
    }
    // 注册接口成功即签发 Cookie（register 即登录），直接捕获登录态
    const cookies = await ctx.storageState()
    fs.writeFileSync(STATE_FILE, JSON.stringify(cookies), 'utf8')
    fs.writeFileSync(
      FLAG_FILE,
      JSON.stringify({ available: true, username, password, authBase: AUTH_BASE }),
      'utf8'
    )
    console.log(`[e2e] 后端可用，测试账号已注册：${username}`)
  } catch (err) {
    fs.writeFileSync(FLAG_FILE, JSON.stringify({ available: false, reason: String(err) }), 'utf8')
    console.log(`[e2e] 后端不可用（${AUTH_BASE}），auth 之外的业务用例将跳过：${String(err)}`)
  } finally {
    await ctx.dispose()
  }
}
