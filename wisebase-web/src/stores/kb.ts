import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import * as kbApi from '@/api/kb'
import type { DocStatus, KbDocument, KnowledgeBase } from '@/api/kb'

/** 非终态集合：存在任意一个即需要继续轮询 */
const NON_TERMINAL: DocStatus[] = ['UPLOADED', 'PARSING', 'SLICING', 'EMBEDDING', 'INDEXING']
const POLL_INTERVAL_MS = 2000

/**
 * 知识库仓库：
 * - currentKb   当前进入的知识库
 * - docs        文档列表（分页当前页）
 * - 轮询策略     仅当列表中存在非终态文档时每 2s 拉一次，全部终态自动停止，
 *               避免空转；组件卸载必须调 stopPolling()
 */
export const useKbStore = defineStore('kb', () => {
  const currentKb = ref<KnowledgeBase | null>(null)
  const docs = ref<KbDocument[]>([])
  const docsTotal = ref(0)
  const docsLoading = ref(false)

  // 轮询句柄与查询条件（轮询要保持与用户当前筛选一致）
  let timer: ReturnType<typeof setInterval> | null = null
  let pollKbId = 0
  let pollQuery: Record<string, unknown> = {}

  const hasProcessing = computed(() => docs.value.some((d) => NON_TERMINAL.includes(d.status)))

  async function fetchKb(id: number) {
    const body = await kbApi.getKb(id)
    currentKb.value = body.data
  }

  async function fetchDocs(kbId: number, query: { pageNum?: number; pageSize?: number; keyword?: string } = {}) {
    docsLoading.value = true
    try {
      const body = await kbApi.listDocs(kbId, { pageNum: 1, pageSize: 20, ...query })
      docs.value = body.data
      docsTotal.value = body.total ?? body.data.length
    } finally {
      docsLoading.value = false
    }
  }

  function stopPolling() {
    if (timer) {
      clearInterval(timer)
      timer = null
    }
    pollKbId = 0
    pollQuery = {}
  }

  function startPolling(kbId: number, query: Record<string, unknown> = {}) {
    stopPolling()
    pollKbId = kbId
    pollQuery = query
    timer = setInterval(async () => {
      try {
        const body = await kbApi.listDocs(pollKbId, { pageNum: 1, pageSize: 20, ...pollQuery })
        docs.value = body.data
        docsTotal.value = body.total ?? body.data.length
        // 全部终态自动停止，等下次上传/重试再由调用方重新 startPolling
        if (!body.data.some((d) => NON_TERMINAL.includes(d.status))) {
          stopPolling()
        }
      } catch {
        // 轮询中的偶发错误不打断周期（拦截器已弹提示），下次重试
      }
    }, POLL_INTERVAL_MS)
  }

  return {
    currentKb,
    docs,
    docsTotal,
    docsLoading,
    hasProcessing,
    fetchKb,
    fetchDocs,
    startPolling,
    stopPolling
  }
})
