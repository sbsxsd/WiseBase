import { llmTest, expect } from './helpers'

/**
 * 链路四：教学模块（P0 起点：目标 → 澄清）
 * - 意图/澄清由 LLM 驱动，默认跳过；E2E_LLM=1 且模型可用时启用
 * - 后续补齐：大纲确认 → 分章生成 → 阅读器（建议挂 LLM 真实环境夜跑）
 */
llmTest.describe('教学链路（依赖 LLM）', () => {
  llmTest('创建学习目标并进入澄清页', async ({ page }) => {
    await page.goto('/learn/new')

    await page.getByPlaceholder('例如：WiseBase RAG 混合检索').fill('E2E 冒烟学习目标')
    await page.getByPlaceholder('例如：RAG 混合检索的原理与实现').fill('了解 RAG 混合检索的基本原理')
    await page.getByPlaceholder('例如：多给代码示例，先讲原理再讲落地').fill('先讲概念，多举例子')
    await page.getByRole('button', { name: '创建并开始澄清' }).click()

    // 成功提示并跳转目标详情（澄清页）
    await expect(page.locator('.el-message--success')).toBeVisible()
    await expect(page).toHaveURL(/\/learn\/goals\/\d+/)
  })
})
