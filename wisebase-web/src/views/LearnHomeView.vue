<script setup lang="ts">
import { onActivated, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Plus } from '@element-plus/icons-vue'
import { listGoals, listLessons } from '@/api/teach'
import type { TeachGoalListItem, TeachLessonListItem } from '@/api/teach'

/**
 * 学习中心：
 * - 学习目标卡片：草稿 → 补充画像，待确认 → 确认目标，已确认 → 创建讲解文档
 * - 讲解文档卡片：按状态引导到大纲页 / 任务进度 / 阅读页
 * 两张列表各自分页，均按更新时间倒序。
 */
const router = useRouter()

const goals = ref<TeachGoalListItem[]>([])
const goalTotal = ref(0)
const goalLoading = ref(false)
const goalQuery = reactive({ pageNum: 1, pageSize: 8 })

const lessons = ref<TeachLessonListItem[]>([])
const lessonTotal = ref(0)
const lessonLoading = ref(false)
const lessonQuery = reactive({ pageNum: 1, pageSize: 9 })

const GOAL_STATUS_TEXT: Record<string, string> = {
  DRAFT: '信息收集中',
  READY: '待确认',
  CONFIRMED: '已确认',
  ARCHIVED: '已归档'
}

const LESSON_STATUS_TEXT: Record<string, string> = {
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

/** 只需要大纲页的阶段（正文尚未开始生成） */
const OUTLINE_STATUS = new Set(['DRAFT', 'PLANNING', 'OUTLINE_READY', 'CONFIRMED', 'FAILED'])
const READY_STATUS = new Set(['DONE', 'PARTIAL'])

function goalStatusText(status: string) {
  return GOAL_STATUS_TEXT[status] || status
}

function goalStatusType(status: string) {
  if (status === 'CONFIRMED') return 'success'
  if (status === 'READY') return 'warning'
  if (status === 'ARCHIVED') return 'info'
  return 'info'
}

function goalActionText(status: string) {
  if (status === 'DRAFT') return '继续补充信息'
  if (status === 'READY') return '确认学习目标'
  if (status === 'CONFIRMED') return '创建讲解文档'
  return '查看详情'
}

function lessonStatusText(status: string) {
  return LESSON_STATUS_TEXT[status] || status
}

function lessonStatusType(status: string) {
  if (status === 'DONE') return 'success'
  if (status === 'FAILED') return 'danger'
  if (status === 'PARTIAL') return 'warning'
  if (READY_STATUS.has(status)) return 'success'
  if (OUTLINE_STATUS.has(status)) return 'info'
  return 'warning'
}

function lessonActionText(status: string) {
  if (READY_STATUS.has(status)) return '继续阅读'
  if (OUTLINE_STATUS.has(status)) return '查看大纲'
  return '查看进度'
}

/** 大纲阶段去大纲页（失败也在该页可重试/返回），其余进阅读页看生成进度 */
function openLesson(lesson: TeachLessonListItem) {
  const path = OUTLINE_STATUS.has(lesson.status)
    ? `/learn/lessons/${lesson.id}/outline`
    : `/learn/lessons/${lesson.id}`
  router.push(path)
}

function lessonPercent(lesson: TeachLessonListItem) {
  if (READY_STATUS.has(lesson.status)) return lesson.readProgress ?? 0
  if (!lesson.sectionCount) return 0
  return Math.round(((lesson.doneSectionCount || 0) / lesson.sectionCount) * 100)
}

function lessonPercentLabel(lesson: TeachLessonListItem) {
  if (READY_STATUS.has(lesson.status)) return '阅读进度'
  if (OUTLINE_STATUS.has(lesson.status)) return '章节规划'
  return '生成进度'
}

function formatTime(value?: string | null) {
  return value ? value.replace('T', ' ').slice(0, 16) : '—'
}

async function fetchGoals() {
  goalLoading.value = true
  try {
    const body = await listGoals(goalQuery)
    goals.value = body.data
    goalTotal.value = body.total ?? body.data.length
  } finally {
    goalLoading.value = false
  }
}

async function fetchLessons() {
  lessonLoading.value = true
  try {
    const body = await listLessons(lessonQuery)
    lessons.value = body.data
    lessonTotal.value = body.total ?? body.data.length
  } finally {
    lessonLoading.value = false
  }
}

function refresh() {
  fetchGoals()
  fetchLessons()
}

onMounted(refresh)
onActivated(refresh)
</script>

<template>
  <div class="learn-home">
    <div class="page-head">
      <div>
        <h2 class="page-title">学习中心</h2>
        <p class="page-sub">从学习目标到讲解文档，在这里继续你的学习进度</p>
      </div>
      <el-button type="primary" :icon="Plus" @click="router.push('/learn/new')">新建学习目标</el-button>
    </div>

    <section class="panel">
      <div class="panel-head">
        <span class="panel-title">学习目标</span>
        <span class="panel-count">共 {{ goalTotal }} 个</span>
      </div>
      <div v-loading="goalLoading">
        <el-empty v-if="!goalLoading && goals.length === 0" description="还没有学习目标，点击右上角新建" :image-size="72" />
        <el-row v-else :gutter="16">
          <el-col v-for="g in goals" :key="g.id" :xs="24" :sm="12" :md="8" :lg="6">
            <el-card class="item-card" shadow="hover" @click="router.push(`/learn/goals/${g.id}`)">
              <div class="item-title-row">
                <span class="item-title">{{ g.title }}</span>
                <el-tag size="small" :type="goalStatusType(g.status)" effect="plain">
                  {{ goalStatusText(g.status) }}
                </el-tag>
              </div>
              <div class="item-sub">{{ g.topic || '暂无主题说明' }}</div>
              <div class="progress-row">
                <span class="progress-label">画像清晰度</span>
                <el-progress class="progress-bar" :percentage="g.clarityScore || 0" :stroke-width="6" />
              </div>
              <div class="item-foot">
                <span class="time">更新于 {{ formatTime(g.updateTime) }}</span>
                <span class="foot-action">{{ goalActionText(g.status) }}</span>
              </div>
            </el-card>
          </el-col>
        </el-row>
        <el-pagination
          v-if="goalTotal > goalQuery.pageSize"
          v-model:current-page="goalQuery.pageNum"
          :page-size="goalQuery.pageSize"
          :total="goalTotal"
          layout="prev, pager, next"
          class="pager"
          @current-change="fetchGoals"
        />
      </div>
    </section>

    <section class="panel">
      <div class="panel-head">
        <span class="panel-title">讲解文档</span>
        <span class="panel-count">共 {{ lessonTotal }} 篇</span>
      </div>
      <div v-loading="lessonLoading">
        <el-empty
          v-if="!lessonLoading && lessons.length === 0"
          description="还没有讲解文档，确认学习目标后即可创建"
          :image-size="72"
        />
        <el-row v-else :gutter="16">
          <el-col v-for="l in lessons" :key="l.id" :xs="24" :sm="12" :md="8" :lg="8">
            <el-card class="item-card" shadow="hover" @click="openLesson(l)">
              <div class="item-title-row">
                <span class="item-title">{{ l.title }}</span>
                <el-tag size="small" :type="lessonStatusType(l.status)" effect="plain">
                  {{ lessonStatusText(l.status) }}
                </el-tag>
              </div>
              <div class="item-sub">
                {{ l.subtitle || `共 ${l.sectionCount || 0} 章` }}
              </div>
              <div class="progress-row">
                <span class="progress-label">{{ lessonPercentLabel(l) }}</span>
                <el-progress class="progress-bar" :percentage="lessonPercent(l)" :stroke-width="6" />
              </div>
              <div class="item-foot">
                <span class="time">更新于 {{ formatTime(l.updateTime) }}</span>
                <span class="foot-action">{{ lessonActionText(l.status) }}</span>
              </div>
            </el-card>
          </el-col>
        </el-row>
        <el-pagination
          v-if="lessonTotal > lessonQuery.pageSize"
          v-model:current-page="lessonQuery.pageNum"
          :page-size="lessonQuery.pageSize"
          :total="lessonTotal"
          layout="prev, pager, next"
          class="pager"
          @current-change="fetchLessons"
        />
      </div>
    </section>
  </div>
</template>

<style scoped>
.learn-home {
  max-width: 1200px;
  margin: 0 auto;
  padding: 20px;
}
.page-head {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 16px;
  margin-bottom: 16px;
}
.page-title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
}
.page-sub {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.panel {
  background: #fff;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 10px;
  padding: 16px;
  margin-bottom: 16px;
}
.panel-head {
  display: flex;
  align-items: baseline;
  gap: 10px;
  margin-bottom: 12px;
}
.panel-title {
  font-size: 15px;
  font-weight: 600;
}
.panel-count {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.item-card {
  margin-bottom: 16px;
  cursor: pointer;
}
.item-title-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}
.item-title {
  font-weight: 600;
  line-height: 1.4;
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
.item-sub {
  margin-top: 6px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
  height: 20px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.progress-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
}
.progress-label {
  flex: none;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.progress-bar {
  flex: 1;
}
.item-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--el-border-color-lighter);
}
.time {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.foot-action {
  font-size: 13px;
  color: var(--el-color-primary);
}
.pager {
  justify-content: center;
  margin-top: 4px;
}
</style>
