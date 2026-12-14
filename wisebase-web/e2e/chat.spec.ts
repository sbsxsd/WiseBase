import { authedTest, expect } from './helpers'

/**
 * 链路三：RAG 流式问答
 * - 选择知识库 → 新会话 → 提问 → SSE 流式渲染出助手回答
 * - 空知识库提问走「未找到相关内容」阈值兜底（不调 LLM 也能跑通 SSE 全链路）
 * 依赖：auth + kb + chat 服务
 */
authedTest.describe('RAG 问答链路', () => {
  authedTest('新建会话并提问，收到流式回答', async ({ page, request }) => {
    // 建一个空知识库：检索必空，走阈值兜底话术，SSE 协议照常完整走完
    const createResp = await request.post('/api/kb', {
      data: { name: `E2E 问答库 ${Date.now().toString(36)}` }
    })
    expect(createResp.ok()).toBeTruthy()
    const kbId = (await createResp.json()).data.id as number

    await page.goto('/chat')

    // 选择知识库（Element Plus 下拉）
    await page.getByPlaceholder('选择知识库').click()
    await page.locator('.el-select-dropdown__item', { hasText: 'E2E 问答库' }).first().click()

    // 新建会话
    await page.getByRole('button', { name: '新会话' }).click()
    const input = page.locator('textarea')
    await expect(input).toBeEnabled({ timeout: 10_000 })

    // 提问并等待流式回答（兜底路径：start → refs → delta → done）
    await input.fill('这个知识库里有什么内容？')
    await page.getByRole('button', { name: '发送' }).click()

    // 助手气泡出现（非 user 气泡），done 事件后带模型计量条（.metrics）
    const assistantRow = page.locator('.msg-row:not(.user)').first()
    await expect(assistantRow).toBeVisible({ timeout: 30_000 })
    await expect(assistantRow.locator('.metrics')).toBeVisible({ timeout: 30_000 })
    // 会话列表中出现刚创建的会话
    await expect(page.locator('.session-item').first()).toBeVisible()
  })
})
