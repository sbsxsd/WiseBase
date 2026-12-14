import { defineConfig, devices } from '@playwright/test'

/**
 * Playwright E2E 配置：
 * - 默认对着 Vite dev server（5173）跑，/api 由 vite.config.ts 代理到各后端服务
 * - 后端栈未启动时用例自动跳过（global-setup 探测 auth 服务健康度），不会误报红
 * - 登录态走 HttpOnly Cookie：global-setup 用 API 注册+登录一次，
 *   把 Set-Cookie 存进 storageState，其余用例免登录直达业务页面
 */
export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  expect: { timeout: 10_000 },
  fullyParallel: false,
  workers: 1,
  retries: process.env.CI ? 1 : 0,
  reporter: process.env.CI ? [['list'], ['html', { open: 'never' }]] : 'list',
  outputDir: 'e2e/.out',

  globalSetup: './e2e/global-setup.ts',

  // 未单独指定 E2E_BASE_URL 时自动拉起 Vite dev server（已在跑则复用）
  webServer: {
    command: 'npm run dev',
    url: process.env.E2E_BASE_URL || 'http://localhost:5173',
    reuseExistingServer: true,
    timeout: 60_000
  },

  use: {
    baseURL: process.env.E2E_BASE_URL || 'http://localhost:5173',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
    video: 'retain-on-failure',
    locale: 'zh-CN'
  },

  projects: [
    {
      name: 'chromium',
      use: { ...devices['Desktop Chrome'] }
    }
  ]
})
