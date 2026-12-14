import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { expect, test as base, type Page } from '@playwright/test'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

/** global-setup 落盘的后端可用性标记与测试账号 */
export interface BackendFlag {
  available: boolean
  username?: string
  password?: string
  reason?: string
}

export function readBackendFlag(): BackendFlag {
  const file = path.join(__dirname, '.auth', 'backend.json')
  if (!fs.existsSync(file)) return { available: false, reason: 'global-setup 未运行' }
  return JSON.parse(fs.readFileSync(file, 'utf8')) as BackendFlag
}

export const STORAGE_STATE = path.join(__dirname, '.auth', 'state.json')

/** 后端不可用（未起中间件/服务）时整体 skip，保证 e2e 在任意环境不误报 */
function skipWhenBackendDown(testInfo: { skip(condition: boolean, description?: string): void }) {
  const flag = readBackendFlag()
  testInfo.skip(!flag.available, `后端不可用：${flag.reason ?? 'global-setup 未运行'}`)
}

/**
 * 需要登录态的用例统一入口：
 * storageState 携带 global-setup 注册用户的 HttpOnly Cookie（domain=localhost，
 * 经 Vite 代理或直连任意端口的后端均生效）
 */
export const authedTest = base.extend<{ page: Page }>({
  page: async ({ page }, use, testInfo) => {
    skipWhenBackendDown(testInfo)
    await use(page)
  }
})
authedTest.use({ storageState: STORAGE_STATE })

/** auth 链路需要干净的未登录上下文 */
export const anonTest = base.extend<{ page: Page }>({
  page: async ({ page }, use, testInfo) => {
    skipWhenBackendDown(testInfo)
    await use(page)
  }
})
anonTest.use({ storageState: { cookies: [], origins: [] } })

/** 依赖 LLM 真实生成的用例入口：默认跳过，E2E_LLM=1 时启用 */
export const llmTest = authedTest
llmTest.skip(!(process.env.E2E_LLM === '1'), '依赖 LLM 真实生成，设置 E2E_LLM=1 启用')

export { expect }

export { base as pwBase }
