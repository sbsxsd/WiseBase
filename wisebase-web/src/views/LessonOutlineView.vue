<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowUp, Back, Delete, Loading, Plus } from '@element-plus/icons-vue'
import {
  confirmOutline,
  generateLesson,
  generateOutline,
  getLesson,
  saveOutline
} from '@/api/teach'
import type { TeachLesson, TeachOutlineSection } from '@/api/teach'

/**
 * 讲解文档的大纲阶段（生成正文前）：
 * DRAFT/FAILED → 生成大纲（异步任务）
 * PLANNING     → 轮询文档状态直到 OUTLINE_READY
 * OUTLINE_READY→ 编辑章节、保存、确认并生成
 * CONFIRMED    → 启动全文生成
 * 生成中/完成   → 引导到任务进度页或阅读页
 */
const route = useRoute()
const router = useRouter()
const lessonId = Number(route.params.id)

const lesson = ref<TeachLesson | null>(null)
const outline = ref<TeachOutlineSection[]>([])
const loading = ref(true)
const busy = ref(false)
const dirty = ref(false)

let pollTimer: number | undefined
let disposed = false

const PENDING_STATUS = new Set(['PLANNING'])

const status = computed(() => lesson.value?.status || '')
const isPlanning = computed(() => status.value === 'PLANNING')
const isGenerating = computed(() =>
  ['QUEUED', 'GENERATING', 'REVIEWING', 'RENDERING'].includes(status.value)
)

const statusText = computed(() => {
  const map: Record<string, string> = {
    DRAFT: '待生成大纲',
    PLANNING: '大纲规划中',
    OUTLINE_READY: '大纲待确认',
    CONFIRMED: '大纲已确认',
    QUEUED: '排队生成中',
    GENERATING: '正文生成中',
    REVIEWING: '质检中',
    RENDERING: '渲染中',
    DONE: '已生成',
    PARTIAL: '部分完成',
    FAILED: '生成失败',
    CANCELED: '已取消'
  }
  return map[status.value] || status.value
})

function normalizeOutline(list: TeachOutlineSection[]): TeachOutlineSection[] {
  return list.map((s, i) => ({
    ...s,
    seq: i + 1,
    title: s.title || `第 ${i + 1} 章`,
    objective: s.objective || ''
  }))
}

async function load(showLoading = false) {
  if (disposed) return
  if (showLoading) loading.value = true
  try {
    const body = await getLesson(lessonId)
    if (disposed) return
    lesson.value = body.data
    if (!dirty.value) {
      outline.value = normalizeOutline(body.data.outline || [])
    }
  } finally {
    loading.value = false
  }
  schedulePoll()
}

function schedulePoll() {
  if (disposed) return
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = undefined
  }
  if (!PENDING_STATUS.has(status.value)) return
  pollTimer = window.setTimeout(() => load().catch(() => {}), 3000)
}

function markDirty() {
  dirty.value = true
}

function move(index: number, delta: number) {
  const target = index + delta
  if (target < 0 || target >= outline.value.length) return
  const list = [...outline.value]
  const [item] = list.splice(index, 1)
  list.splice(target, 0, item)
  outline.value = normalizeOutline(list)
  markDirty()
}

function addSection() {
  outline.value = normalizeOutline([
    ...outline.value,
    { seq: outline.value.length + 1, title: `第 ${outline.value.length + 1} 章`, objective: '' }
  ])
  markDirty()
}

async function removeSection(index: number) {
  if (outline.value.length <= 1) {
    ElMessage.warning('大纲至少保留一章')
    return
  }
  const ok = await ElMessageBox.confirm(`确定删除「${outline.value[index].title}」？`, '删除章节', {
    type: 'warning',
    confirmButtonText: '删除',
    cancelButtonText: '取消'
  }).catch(() => false)
  if (!ok) return
  const list = [...outline.value]
  list.splice(index, 1)
  outline.value = normalizeOutline(list)
  markDirty()
}

function validate() {
  if (!outline.value.length) {
    ElMessage.warning('大纲至少需要一章')
    return false
  }
  if (outline.value.some((s) => !s.title.trim())) {
    ElMessage.warning('章节标题不能为空')
    return false
  }
  return true
}

async function persist() {
  const body = await saveOutline(
    lessonId,
    outline.value.map((s, i) => ({ ...s, seq: i + 1, title: s.title.trim() }))
  )
  lesson.value = body.data
  outline.value = normalizeOutline(body.data.outline || [])
  dirty.value = false
}

async function onSave() {
  if (!validate()) return
  busy.value = true
  try {
    await persist()
    ElMessage.success('大纲已保存')
  } finally {
    busy.value = false
  }
}

async function onCreateOutline() {
  busy.value = true
  try {
    const body = await generateOutline(lessonId)
    ElMessage.success('已提交大纲规划任务')
    router.push({
      path: `/learn/jobs/${body.data.jobId}`,
      query: { lessonId: String(lessonId), next: 'outline' }
    })
  } finally {
    busy.value = false
  }
}

async function onConfirmAndGenerate() {
  if (!validate()) return
  busy.value = true
  try {
    if (dirty.value) {
      await persist()
    }
    await confirmOutline(lessonId)
    const body = await generateLesson(lessonId)
    ElMessage.success('大纲已确认，开始生成正文')
    router.push({
      path: `/learn/jobs/${body.data.jobId}`,
      query: { lessonId: String(lessonId), next: 'reader' }
    })
  } finally {
    busy.value = false
  }
}

async function onStartGenerate() {
  busy.value = true
  try {
    const body = await generateLesson(lessonId)
    router.push({
      path: `/learn/jobs/${body.data.jobId}`,
      query: { lessonId: String(lessonId), next: 'reader' }
    })
  } finally {
    busy.value = false
  }
}

function goReader() {
  router.push(`/learn/lessons/${lessonId}`)
}

onMounted(() => load(true))

onBeforeUnmount(() => {
  disposed = true
  if (pollTimer) clearTimeout(pollTimer)
})
</script>

<template>
  <div v-loading="loading" class="outline-page">
    <el-button :icon="Back" link class="back-btn" @click="router.back()">返回</el-button>

    <el-card shadow="never" class="outline-card">
      <template #header>
        <div class="card-head">
          <span class="lesson-title">{{ lesson?.title || '讲解文档' }}</span>
          <el-tag size="small" :type="status === 'OUTLINE_READY' ? 'warning' : 'info'" effect="plain">
            {{ statusText }}
          </el-tag>
          <span v-if="lesson?.goalId" class="goal-link">
            <el-button link type="primary" @click="router.push(`/learn/goals/${lesson.goalId}`)">
              查看学习目标
            </el-button>
          </span>
        </div>
      </template>

      <!-- 首次生成大纲 -->
      <div v-if="status === 'DRAFT'" class="stage-block">
        <el-alert
          type="info"
          :closable="false"
          show-icon
          title="还没有大纲"
          description="系统会结合学习目标、文档来源与学习画像规划章节。大纲确认后才会进入正文生成。"
        />
        <div class="actions">
          <el-button type="primary" :loading="busy" @click="onCreateOutline">生成大纲</el-button>
        </div>
      </div>

      <!-- 生成失败：不重复触发大纲任务，避免覆盖已有章节 -->
      <div v-else-if="status === 'FAILED'" class="stage-block">
        <el-alert
          type="error"
          :closable="false"
          show-icon
          title="生成失败"
          description="可在阅读页对失败章节单独重试；若整篇无法恢复，请回到学习目标重新创建讲解文档。"
        />
        <div class="actions">
          <el-button @click="router.push(`/learn/goals/${lesson?.goalId}`)">返回学习目标</el-button>
          <el-button type="primary" @click="goReader">查看文档并重试章节</el-button>
        </div>
      </div>

      <!-- 大纲规划中 -->
      <div v-else-if="isPlanning" class="stage-block planning">
        <el-icon class="is-loading"><Loading /></el-icon>
        <span>AI 正在规划大纲，页面会自动刷新…</span>
      </div>

      <!-- 大纲编辑与确认 -->
      <div v-else-if="status === 'OUTLINE_READY'" class="stage-block">
        <el-alert
          class="tip"
          type="warning"
          :closable="false"
          show-icon
          title="请先确认大纲"
          description="可调整章节标题、目标与顺序；确认并生成后章节结构将固定，如需调整需整篇重建。"
        />

        <div class="section-list">
          <div v-for="(s, index) in outline" :key="index" class="section-item">
            <div class="section-row">
              <span class="seq">第 {{ index + 1 }} 章</span>
              <el-input
                v-model="s.title"
                class="title-input"
                maxlength="128"
                placeholder="章节标题"
                @input="markDirty"
              />
              <div class="order-actions">
                <el-button :icon="ArrowUp" link :disabled="index === 0" @click="move(index, -1)" />
                <el-button :icon="ArrowDown" link :disabled="index === outline.length - 1" @click="move(index, 1)" />
                <el-button :icon="Delete" link type="danger" @click="removeSection(index)" />
              </div>
            </div>
            <el-input
              v-model="s.objective"
              type="textarea"
              :rows="2"
              maxlength="512"
              placeholder="本章目标（可选）：学完后能掌握什么"
              @input="markDirty"
            />
          </div>
        </div>

        <el-button class="add-btn" :icon="Plus" @click="addSection">新增章节</el-button>

        <div class="actions">
          <el-button :disabled="!dirty" :loading="busy" @click="onSave">保存修改</el-button>
          <el-button type="primary" :loading="busy" @click="onConfirmAndGenerate">确认大纲并开始生成</el-button>
        </div>
      </div>

      <!-- 已确认，等待启动 -->
      <div v-else-if="status === 'CONFIRMED'" class="stage-block">
        <el-alert
          type="success"
          :closable="false"
          show-icon
          title="大纲已确认"
          description="即将逐章检索、生成与渲染，耗时取决于章节数量。"
        />
        <div class="section-summary">
          <el-tag v-for="(s, i) in outline" :key="i" size="small" effect="plain">{{ i + 1 }}. {{ s.title }}</el-tag>
        </div>
        <div class="actions">
          <el-button type="primary" :loading="busy" @click="onStartGenerate">开始生成正文</el-button>
        </div>
      </div>

      <!-- 生成中 -->
      <div v-else-if="isGenerating" class="stage-block">
        <el-alert
          type="info"
          :closable="false"
          show-icon
          title="正文生成中"
          :description="`已完成 ${lesson?.doneSectionCount ?? 0}/${lesson?.sectionCount ?? 0} 章`"
        />
        <div class="actions">
          <el-button type="primary" @click="goReader">查看生成进度</el-button>
        </div>
      </div>

      <!-- 已完成 -->
      <div v-else-if="status === 'DONE' || status === 'PARTIAL'" class="stage-block">
        <el-result
          :icon="status === 'DONE' ? 'success' : 'warning'"
          :title="status === 'DONE' ? '讲解文档已生成' : '部分章节生成完成'"
          :sub-title="`完成 ${lesson?.doneSectionCount ?? 0}/${lesson?.sectionCount ?? 0} 章`"
        />
        <div class="actions">
          <el-button type="primary" @click="goReader">阅读文档</el-button>
        </div>
      </div>

      <div v-else-if="status === 'CANCELED'" class="stage-block">
        <el-alert
          type="warning"
          :closable="false"
          show-icon
          title="任务已取消"
          description="当前文档版本已取消，请重新创建讲解文档后再试。"
        />
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.outline-page {
  max-width: 920px;
  margin: 0 auto;
  padding: 24px 20px 32px;
}
.back-btn {
  margin-bottom: 10px;
}
.outline-card {
  border-radius: var(--wb-radius-lg);
}
.card-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.lesson-title {
  font-size: 18px;
  font-weight: 650;
  color: var(--wb-text);
}
.goal-link {
  margin-left: auto;
}
.stage-block {
  padding-top: 4px;
}
.planning {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 24px 4px;
  color: var(--el-text-color-secondary);
  font-size: 14px;
}
.tip {
  margin-bottom: 14px;
}
.section-list {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.section-item {
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius);
  padding: 14px;
  background: #fff;
  transition: border-color 0.16s ease, box-shadow 0.16s ease;
}
.section-item:hover {
  border-color: var(--el-color-primary-light-7);
  box-shadow: var(--wb-shadow-xs);
}
.section-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
}
.seq {
  flex: none;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.title-input {
  flex: 1;
}
.order-actions {
  flex: none;
  display: flex;
  align-items: center;
}
.order-actions .el-button {
  margin-left: 2px;
}
.add-btn {
  margin-top: 12px;
}
.section-summary {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 14px 0 4px;
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 16px;
}
</style>
