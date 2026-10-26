<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Back, RefreshRight, Delete, View } from '@element-plus/icons-vue'
import DocUploader from '@/components/DocUploader.vue'
import StatusTag from '@/components/StatusTag.vue'
import { useKbStore } from '@/stores/kb'
import { deleteDoc, listChunks, retryDoc } from '@/api/kb'
import type { Chunk, KbDocument } from '@/api/kb'

/**
 * 知识库详情 = W5 异步管道的可视化阵地：
 * - 上传后立即出现在表格（UPLOADED），随后由 2s 轮询驱动状态流转
 * - 轮询仅在有非终态文档时运行（store 内自动停止），离开页面强制停止
 * - FAILED 展示失败原因 tooltip + 重试按钮（重新投递三段式管道）
 */
const route = useRoute()
const router = useRouter()
const store = useKbStore()

const kbId = computed(() => Number(route.params.kbId))
/** 是否可改删（创建者或 ADMIN）：租户共享库对其他人只读，隐藏上传/重试/删除入口 */
const manageable = computed(() => store.currentKb?.manageable === true)
const docsQuery = reactive({ keyword: '' })

const chunkVisible = ref(false)
const chunkLoading = ref(false)
const chunkDoc = ref<KbDocument | null>(null)
const chunks = ref<Chunk[]>([])

async function refresh(startPolling = false) {
  await store.fetchDocs(kbId.value, { keyword: docsQuery.keyword || undefined })
  if (startPolling && store.hasProcessing) {
    store.startPolling(kbId.value, { keyword: docsQuery.keyword || undefined })
  }
}

function onUploaded() {
  // 上传后立即拉一次并开启轮询
  refresh(true)
}

async function onRetry(doc: KbDocument) {
  await retryDoc(doc.id)
  ElMessage.success('已重新投递处理管道')
  refresh(true)
}

async function onDelete(doc: KbDocument) {
  const ok = await ElMessageBox.confirm(`确定删除文档「${doc.docName}」？切片与索引将一并清理。`, '删除确认', {
    type: 'warning',
    confirmButtonText: '删除',
    cancelButtonText: '取消'
  }).catch(() => false)
  if (!ok) return
  await deleteDoc(doc.id)
  ElMessage.success('已删除')
  refresh()
}

async function showChunks(doc: KbDocument) {
  chunkDoc.value = doc
  chunkVisible.value = true
  chunkLoading.value = true
  try {
    const body = await listChunks(doc.id)
    chunks.value = body.data
  } finally {
    chunkLoading.value = false
  }
}

function fmtSize(bytes: number) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KB`
  return `${(bytes / 1024 / 1024).toFixed(2)} MB`
}

watch(
  kbId,
  async (id) => {
    if (!id) return
    store.stopPolling()
    await store.fetchKb(id)
    refresh(true)
  },
  { immediate: true }
)

onMounted(() => window.addEventListener('beforeunload', store.stopPolling))
onUnmounted(() => {
  store.stopPolling()
  window.removeEventListener('beforeunload', store.stopPolling)
})
</script>

<template>
  <div class="kb-detail-page">
    <div class="page-head">
      <el-button :icon="Back" link @click="router.push('/kbs')">返回列表</el-button>
      <div class="kb-title">
        <h3>{{ store.currentKb?.name || '...' }}</h3>
        <span class="kb-sub">
          {{ store.currentKb?.description || '暂无描述' }}
          <el-tag size="small" class="ml8">{{ store.currentKb?.docCount ?? '-' }} 篇文档</el-tag>
          <el-tag size="small" type="info" class="ml8">
            切片：{{ store.currentKb?.sliceStrategy }} / {{ store.currentKb?.sliceSize }} 字 / 重叠 {{ store.currentKb?.sliceOverlap }}
          </el-tag>
          <el-tag v-if="store.currentKb?.visibility === 'TENANT'" size="small" type="warning" class="ml8">
            {{ manageable ? '租户共享' : '他人共享·只读' }}
          </el-tag>
        </span>
      </div>
    </div>

    <el-card v-if="manageable" class="upload-card" shadow="never">
      <DocUploader :kb-id="kbId" @uploaded="onUploaded" />
    </el-card>
    <el-alert
      v-else
      class="upload-card"
      type="info"
      :closable="false"
      show-icon
      title="该知识库由租户内其他成员共享，你可以查看文档与检索问答，但不能上传、重试或删除"
    />

    <el-card shadow="never">
      <div class="table-toolbar">
        <span class="table-title">文档列表</span>
        <el-input
          v-model="docsQuery.keyword"
          placeholder="按文档名搜索"
          clearable
          style="max-width: 240px"
          @keyup.enter="refresh()"
          @clear="refresh()"
        />
      </div>

      <el-table v-loading="store.docsLoading" :data="store.docs" row-key="id">
        <el-table-column prop="docName" label="文档名" min-width="220" show-overflow-tooltip />
        <el-table-column prop="docType" label="类型" width="80" />
        <el-table-column label="大小" width="100">
          <template #default="{ row }">{{ fmtSize(row.fileSize) }}</template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tooltip v-if="row.status === 'FAILED' && row.failReason" :content="row.failReason" placement="top">
              <span class="status-cell"><StatusTag :status="row.status" /></span>
            </el-tooltip>
            <StatusTag v-else :status="row.status" />
          </template>
        </el-table-column>
        <el-table-column prop="chunkCount" label="切片数" width="90" />
        <el-table-column prop="createTime" label="上传时间" width="170" />
        <el-table-column label="操作" width="220" fixed="right">
          <template #default="{ row }">
            <el-button v-if="row.status === 'COMPLETED'" link type="primary" :icon="View" @click="showChunks(row)">切片</el-button>
            <el-button v-if="row.status === 'FAILED'" link type="warning" :icon="RefreshRight" @click="onRetry(row)">重试</el-button>
            <el-button link type="danger" :icon="Delete" @click="onDelete(row)">删除</el-button>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty description="暂无文档，先上传一份试试" :image-size="80" />
        </template>
      </el-table>
    </el-card>

    <el-dialog v-model="chunkVisible" :title="`切片明细 · ${chunkDoc?.docName || ''}`" width="760px" top="6vh">
      <div v-loading="chunkLoading" class="chunk-list">
        <el-empty v-if="!chunkLoading && chunks.length === 0" description="无切片" />
        <el-card v-for="c in chunks" :key="c.id" shadow="never" class="chunk-item">
          <template #header>
            <span>#{{ c.seq }}</span>
            <el-tag size="small" type="info" class="ml8">{{ c.tokenCount }} tokens</el-tag>
          </template>
          <pre class="chunk-content">{{ c.content }}</pre>
        </el-card>
      </div>
    </el-dialog>
  </div>
</template>

<style scoped>
.kb-detail-page {
  max-width: 1200px;
  margin: 0 auto;
  padding: 20px;
}
.page-head {
  margin-bottom: 16px;
}
.kb-title h3 {
  margin: 8px 0 4px;
  font-size: 18px;
}
.kb-sub {
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.ml8 {
  margin-left: 8px;
}
.upload-card {
  margin-bottom: 16px;
}
.table-toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
}
.table-title {
  font-weight: 600;
}
.status-cell {
  cursor: help;
}
.chunk-list {
  max-height: 62vh;
  overflow: auto;
}
.chunk-item {
  margin-bottom: 12px;
}
.chunk-content {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-all;
  font-size: 13px;
  line-height: 1.7;
  font-family: inherit;
}
</style>
