import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { authedTest, expect } from './helpers'

const __dirname = path.dirname(fileURLToPath(import.meta.url))

/**
 * 链路二：知识库与文档上传
 * - UI 新建知识库 → 列表出现
 * - API 快路径建库+上传 → 详情页可见文档行并进入管道状态机
 *   （完整管道依赖 MQ/Milvus/ES，状态断言放宽为「非终态或终态均可」）
 * 依赖：auth + kb 服务（MQ 管道状态流转需 RabbitMQ）
 */
authedTest.describe('知识库与上传链路', () => {
  authedTest('UI 新建知识库并出现在列表', async ({ page }) => {
    const kbName = `E2E 知识库 ${Date.now().toString(36)}`

    await page.goto('/kbs')
    await page.getByRole('button', { name: '新建知识库' }).click()
    await page.getByPlaceholder('知识库名称（租户内唯一）').fill(kbName)
    await page.getByRole('dialog').getByRole('button', { name: '创建' }).click()

    await expect(page.locator('.el-message--success')).toBeVisible()
    await expect(page.getByText(kbName).first()).toBeVisible()
  })

  authedTest('上传文档后详情页出现文档并进入管道状态', async ({ page, request }) => {
    const kbName = `E2E 上传库 ${Date.now().toString(36)}`

    // API 快路径：建库（免受 UI 弹窗细节影响，上传 UI 交互另行覆盖）
    const createResp = await request.post('/api/kb', { data: { name: kbName } })
    expect(createResp.ok()).toBeTruthy()
    const kbId = (await createResp.json()).data.id as number

    const docResp = await request.post(`/api/kb/${kbId}/documents`, {
      multipart: {
        file: {
          name: 'sample.md',
          mimeType: 'text/markdown',
          buffer: fs.readFileSync(path.join(__dirname, 'fixtures', 'sample.md'))
        }
      }
    })
    expect(docResp.ok()).toBeTruthy()

    // 详情页可见文档行，状态为管道状态机任一合法值
    await page.goto(`/kbs/${kbId}`)
    const docRow = page.locator('tr', { hasText: 'sample.md' })
    await expect(docRow).toBeVisible()
    await expect(
      docRow.getByText(/UPLOADED|PARSING|SLICING|EMBEDDING|INDEXING|COMPLETED|FAILED/)
    ).toBeVisible()
  })
})
