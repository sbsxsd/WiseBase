import { anonTest, expect } from './helpers'

/**
 * 链路一：登录
 * - 注册 → 登录 → 跳转知识库列表（主注册登录闭环）
 * - 错误密码 → 业务错误提示
 * 依赖：auth 服务（8081），其余服务不需要
 */
anonTest.describe('登录链路', () => {
  anonTest('注册成功后切登录页并可登录跳转', async ({ page }) => {
    const username = `e2e_ui_${Date.now().toString(36)}`
    await page.goto('/login')

    await page.getByRole('tab', { name: '注册' }).click()
    await page.getByPlaceholder('请输入用户名').fill(username)
    await page.getByPlaceholder('请输入密码').fill('e2e-pass-123')
    await page.getByPlaceholder('昵称').fill('E2E UI 用户')
    await page.getByRole('button', { name: '注 册' }).click()

    // 注册成功提示 + 自动切回登录 tab
    await expect(page.locator('.el-message--success')).toBeVisible()
    await expect(page.getByRole('tab', { name: '登录' })).toHaveClass(/is-active/)

    await page.getByPlaceholder('请输入用户名').fill(username)
    await page.getByPlaceholder('请输入密码').fill('e2e-pass-123')
    await page.getByRole('button', { name: '登 录' }).click()

    // 登录成功跳转知识库列表
    await expect(page).toHaveURL(/\/kbs/)
    await expect(page.getByRole('button', { name: '新建知识库' })).toBeVisible()
  })

  anonTest('错误密码展示业务错误提示', async ({ page }) => {
    await page.goto('/login')
    await page.getByPlaceholder('请输入用户名').fill('e2e_no_such_user')
    await page.getByPlaceholder('请输入密码').fill('wrong-pass-000')
    await page.getByRole('button', { name: '登 录' }).click()

    await expect(page.locator('.el-message--error')).toBeVisible()
    await expect(page).toHaveURL(/\/login/)
  })
})
