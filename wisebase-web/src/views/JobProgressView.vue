<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Back, RefreshRight } from '@element-plus/icons-vue'
import { getJob, retryJob } from '@/api/teach'
import type { TeachJob } from '@/api/teach'

/**
 * 生成任务进度页：
 * - 每 2s 轮询 GET /api/teach/jobs/{id}，终态自动停止
 * - 失败/部分完成可重试（后端仅重投未完成步骤）
 * - 完成后可按来源跳回大纲页或阅读页
 */
const route = useRoute()
const router = useRouter()
const jobId = Number(route.params.id)
const rawLessonId = route.query.lessonId ? Number(route.query.lessonId) : null
const lessonId = rawLessonId && !Number.isNaN(rawLessonId) ? rawLessonId : null
const next = (route.query.next as string) || 'reader'

const job = ref<TeachJob | null>(null)
const loading = ref(true)
const retrying = ref(false)

let timer: number | undefined
let disposed = false

const TERMINAL = new Set(['DONE', 'PARTIAL', 'FAILED', 'CANCELED'])
const POLL_MS = 2000

const statusText = computed(() => {
  const map: Record<string, string> = {
    QUEUED: '排队中',
    RUNNING: '执行中',
    DONE: '已完成',
    PARTIAL: '部分完成',
    FAILED: '失败',
    CANCELED: '已取消'
  }
  return job.value ? map[job.value.status] || job.value.status : ''
})

const jobTypeText = computed(() => {
  const map: Record<string, string> = {
    OUTLINE: '大纲规划',
    LESSON: '全文生成',
    SECTION_REGENERATE: '单章重生成'
  }
  return job.value ? map[job.value.jobType] || job.value.jobType : ''
})

const progressColor = computed(() => {
  if (!job.value) return undefined
  if (job.value.status === 'FAILED') return '#f56c6c'
  if (job.value.status === 'PARTIAL') return '#e6a23c'
  if (job.value.status === 'DONE') return '#67c23a'
  return undefined
})

const failed = computed(() => job.value?.status === 'FAILED')
const finished = computed(() => job.value?.status === 'DONE')
const canRetry = computed(() =>
  job.value ? ['FAILED', 'PARTIAL', 'CANCELED'].includes(job.value.status) : false
)

type TagType = 'success' | 'warning' | 'info' | 'danger' | 'primary'

function stepTagType(status: string): TagType {
  const map: Record<string, TagType> = {
    DONE: 'success',
    RUNNING: 'primary',
    FAILED: 'danger',
    SKIPPED: 'info',
    PENDING: 'info'
  }
  return map[status] || 'info'
}

async function load(showLoading = false) {
  if (disposed) return
  if (showLoading) loading.value = true
  try {
    const body = await getJob(jobId)
    if (disposed) return
    job.value = body.data
  } finally {
    loading.value = false
  }
  schedulePoll()
}

function schedulePoll() {
  if (disposed) return
  if (timer) {
    clearTimeout(timer)
    timer = undefined
  }
  if (!job.value || TERMINAL.has(job.value.status)) return
  timer = window.setTimeout(() => load().catch(() => {}), POLL_MS)
}

async function onRetry() {
  retrying.value = true
  try {
    await retryJob(jobId)
    ElMessage.success('已重新提交失败步骤')
    await load()
  } finally {
    retrying.value = false
  }
}

function goNext() {
  if (!lessonId) return
  router.push(next === 'outline' ? `/learn/lessons/${lessonId}/outline` : `/learn/lessons/${lessonId}`)
}

onMounted(() => load(true))

onBeforeUnmount(() => {
  disposed = true
  if (timer) clearTimeout(timer)
})
</script>

<template>
  <div v-loading="loading" class="job-page">
    <el-button :icon="Back" link class="back-btn" @click="router.back()">返回</el-button>

    <el-card v-if="job" shadow="never" class="job-card">
      <template #header>
        <div class="card-head">
          <span class="job-title">{{ jobTypeText }}</span>
          <el-tag
            size="small"
            :type="job.status === 'DONE' ? 'success' : job.status === 'FAILED' ? 'danger' : 'warning'"
            effect="plain"
          >
            {{ statusText }}
          </el-tag>
          <span class="job-id">任务 #{{ job.jobId }}</span>
        </div>
      </template>

      <el-progress
        :percentage="job.progress"
        :stroke-width="14"
        :color="progressColor"
        :status="failed ? 'exception' : finished ? 'success' : undefined"
      />

      <div class="stats">
        <span>步骤 {{ job.doneSteps }}/{{ job.totalSteps }}</span>
        <span v-if="job.failedSteps">失败 {{ job.failedSteps }}</span>
        <span v-if="job.tokenUsed !== null && job.tokenUsed !== undefined">Token {{ job.tokenUsed }}</span>
        <span v-if="job.tokenBudget">预算 {{ job.tokenBudget }}</span>
      </div>

      <el-alert
        v-if="job.error"
        class="job-error"
        type="error"
        :closable="false"
        show-icon
        :title="job.error"
      />

      <div class="steps">
        <div class="steps-title">步骤明细</div>
        <div v-for="step in job.steps || []" :key="step.seq" class="step-item">
          <span class="step-seq">{{ step.seq }}</span>
          <span class="step-title">{{ step.title || step.type }}</span>
          <el-tag size="small" :type="stepTagType(step.status)" effect="plain">{{ step.status }}</el-tag>
          <span v-if="step.costMs" class="step-meta">{{ (step.costMs / 1000).toFixed(1) }}s</span>
          <span v-if="step.error" class="step-error">{{ step.error }}</span>
        </div>
        <el-empty v-if="!(job.steps || []).length" description="暂无步骤" :image-size="60" />
      </div>

      <div class="actions">
        <el-button v-if="canRetry" type="warning" :icon="RefreshRight" :loading="retrying" @click="onRetry">
          重试失败步骤
        </el-button>
        <el-button v-if="lessonId" type="primary" :disabled="!finished && job.status !== 'PARTIAL'" @click="goNext">
          {{ next === 'outline' ? '返回大纲确认' : '阅读讲解文档' }}
        </el-button>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.job-page {
  max-width: 880px;
  margin: 0 auto;
  padding: 24px 20px 32px;
}
.back-btn {
  margin-bottom: 10px;
}
.job-card {
  border-radius: var(--wb-radius-lg);
}
.card-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.job-title {
  font-size: 18px;
  font-weight: 650;
  color: var(--wb-text);
}
.job-id {
  margin-left: auto;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.stats {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 12px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.job-error {
  margin-top: 14px;
}
.steps {
  margin-top: 20px;
}
.steps-title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 8px;
}
.step-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 10px;
  border-radius: 8px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 13px;
}
.step-item:hover {
  background: var(--el-fill-color-lighter);
}
.step-seq {
  flex: none;
  width: 20px;
  color: var(--el-text-color-placeholder);
}
.step-title {
  flex: 1;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.step-meta {
  color: var(--el-text-color-secondary);
}
.step-error {
  color: var(--el-color-danger);
  max-width: 260px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 16px;
}
</style>
