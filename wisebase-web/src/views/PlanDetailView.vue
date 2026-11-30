<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Back, Loading } from '@element-plus/icons-vue'
import { confirmPlan, generatePlanLessons, getPlanProgress } from '@/api/teach'
import type { PlanItem, PlanProgress } from '@/api/teach'

/**
 * 学习路线页（/learn/plans/:id）：
 * - 以 progress 汇总为数据源（回填课时关联文档），阶段时间线 + 课时卡片
 * - DRAFT：规划中自动轮询，生成后可确认路线
 * - CONFIRMED：一键批量生成课时讲解（幂等，已有文档自动跳过）
 * - GENERATING：轮询进度，全部课时到终态后路线收敛为 DONE
 */
const route = useRoute()
const router = useRouter()
const planId = Number(route.params.id)

const progress = ref<PlanProgress | null>(null)
const loading = ref(true)
const confirming = ref(false)
const generating = ref(false)
let pollTimer: number | null = null

const PLAN_STATUS_TEXT: Record<string, string> = {
  DRAFT: '待确认',
  CONFIRMED: '已确认',
  GENERATING: '课时生成中',
  DONE: '已完成',
  ARCHIVED: '已归档'
}

const ITEM_STATUS: Record<string, { text: string; type: 'info' | 'warning' | 'success' | 'danger' }> = {
  PENDING: { text: '待生成', type: 'info' },
  GENERATING: { text: '生成中', type: 'warning' },
  DONE: { text: '已生成', type: 'success' },
  PARTIAL: { text: '部分完成', type: 'warning' },
  FAILED: { text: '生成失败', type: 'danger' },
  SKIPPED: { text: '已跳过', type: 'info' }
}

/** 路线状态标签 */
const statusText = computed(() =>
  progress.value ? PLAN_STATUS_TEXT[progress.value.status] || progress.value.status : ''
)
const statusType = computed(() => {
  const status = progress.value?.status
  if (status === 'DONE') return 'success'
  if (status === 'GENERATING') return 'warning'
  if (status === 'DRAFT') return 'info'
  return 'info'
})

/** 总进度百分比：已完成课时 / 总课时 */
const percent = computed(() => {
  const p = progress.value
  if (!p || !p.itemCount) return 0
  return Math.round(((p.doneItemCount || 0) / p.itemCount) * 100)
})

/** 是否还在规划中（路线结构尚未生成） */
const planning = computed(
  () => progress.value?.status === 'DRAFT' && !progress.value?.itemCount
)

/** 待生成的课时数（用于增量生成按钮） */
const pendingCount = computed(
  () => progress.value?.stages.flatMap((s) => s.items).filter((i) => i.status === 'PENDING').length || 0
)

async function load(showLoading = false) {
  if (showLoading) loading.value = true
  try {
    const body = await getPlanProgress(planId)
    progress.value = body.data
    schedulePoll()
  } finally {
    loading.value = false
  }
}

/** 需要轮询的场景：路线规划中、课时生成中 */
function schedulePoll() {
  const p = progress.value
  const need = !!p && (p.status === 'GENERATING' || (p.status === 'DRAFT' && !p.itemCount))
  if (need && pollTimer === null) {
    pollTimer = window.setInterval(() => load(), 5000)
  } else if (!need && pollTimer !== null) {
    stopPolling()
  }
}

function stopPolling() {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}

async function onConfirm() {
  confirming.value = true
  try {
    await confirmPlan(planId)
    ElMessage.success('路线已确认，可开始生成课时讲解')
    await load()
  } finally {
    confirming.value = false
  }
}

async function onGenerate(itemIds?: number[]) {
  const tip =
    itemIds?.length
      ? `将为 ${itemIds.length} 个未生成课时创建讲解文档（已有文档的课时会自动跳过），继续？`
      : `将为全部 ${progress.value?.itemCount || 0} 个课时创建讲解文档并自动开始生成，继续？`
  const ok = await ElMessageBox.confirm(tip, '批量生成课时讲解', {
    type: 'info',
    confirmButtonText: '开始生成',
    cancelButtonText: '取消'
  }).catch(() => false)
  if (!ok) return
  generating.value = true
  try {
    const body = await generatePlanLessons(planId, itemIds)
    ElMessage.success(`已提交 ${body.data.createdCount} 个课时，跳过已有 ${body.data.existingCount} 个`)
    await load()
  } finally {
    generating.value = false
  }
}

/** 课时卡片点击：已有文档时进入讲解文档页（未生成的文档页可看生成进度） */
function openItem(item: PlanItem) {
  if (item.lessonId) {
    router.push(`/learn/lessons/${item.lessonId}`)
  }
}

onMounted(() => load(true))
onBeforeUnmount(stopPolling)
</script>

<template>
  <div v-loading="loading" class="plan-page">
    <el-button :icon="Back" link class="back-btn" @click="router.back()">返回</el-button>

    <!-- 路线规划中：PLAN 任务异步生成结构 -->
    <el-card v-if="progress && planning" shadow="never" class="plan-card">
      <el-result icon="info" title="学习路线规划中" sub-title="正在根据你的学习画像规划阶段与课时，通常需要数十秒，页面会自动刷新。">
        <template #extra>
          <el-icon class="is-loading planning-icon"><Loading /></el-icon>
        </template>
      </el-result>
    </el-card>

    <template v-else-if="progress">
      <el-card shadow="never" class="plan-card">
        <template #header>
          <div class="card-head">
            <span class="plan-title">学习路线</span>
            <el-tag size="small" :type="statusType" effect="plain">{{ statusText }}</el-tag>
          </div>
        </template>

        <div class="summary-row">
          <el-progress class="summary-bar" :percentage="percent" :stroke-width="10" />
          <span class="summary-text">{{ progress.doneItemCount }}/{{ progress.itemCount }} 课时已生成</span>
        </div>

        <div class="actions">
          <!-- DRAFT 且已有结构：确认路线 -->
          <el-button
            v-if="progress.status === 'DRAFT' && progress.itemCount > 0"
            type="primary"
            :loading="confirming"
            @click="onConfirm"
          >
            确认路线
          </el-button>
          <!-- CONFIRMED：首次批量生成 -->
          <el-button
            v-if="progress.status === 'CONFIRMED'"
            type="primary"
            :loading="generating"
            @click="onGenerate()"
          >
            生成全部课时
          </el-button>
          <!-- GENERATING：允许增量补生成未提交的课时 -->
          <el-button
            v-if="progress.status === 'GENERATING' && pendingCount > 0"
            :loading="generating"
            @click="onGenerate(progress.stages.flatMap((s) => s.items).filter((i) => i.status === 'PENDING').map((i) => i.id))"
          >
            继续生成未提交课时（{{ pendingCount }}）
          </el-button>
        </div>
      </el-card>

      <!-- 阶段时间线 -->
      <div class="timeline">
        <div v-for="stage in progress.stages" :key="stage.id" class="stage">
          <div class="stage-rail">
            <span class="stage-dot">{{ stage.seq }}</span>
          </div>
          <div class="stage-body">
            <div class="stage-head">
              <span class="stage-title">{{ stage.title }}</span>
              <el-tag v-if="stage.estHours" size="small" type="info" effect="plain">
                约 {{ stage.estHours }} 小时
              </el-tag>
            </div>
            <p v-if="stage.objective" class="stage-objective">{{ stage.objective }}</p>
            <p v-if="stage.outcome" class="stage-outcome">预期成果：{{ stage.outcome }}</p>

            <div class="item-list">
              <div
                v-for="item in stage.items"
                :key="item.id"
                class="item-card"
                :class="{ clickable: !!item.lessonId }"
                @click="openItem(item)"
              >
                <div class="item-head">
                  <span class="item-title">{{ item.title }}</span>
                  <el-tag size="small" :type="ITEM_STATUS[item.status]?.type || 'info'" effect="plain">
                    {{ ITEM_STATUS[item.status]?.text || item.status }}
                  </el-tag>
                </div>
                <ul v-if="item.points && item.points.length" class="item-points">
                  <li v-for="(p, idx) in item.points" :key="idx">{{ p }}</li>
                </ul>
                <div v-if="item.prereq && item.prereq.length" class="item-prereq">
                  前置：{{ item.prereq.join('；') }}
                </div>
                <span v-if="item.lessonId" class="item-link">
                  {{ item.status === 'DONE' || item.status === 'PARTIAL' ? '进入阅读 →' : '查看生成进度 →' }}
                </span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </template>
  </div>
</template>

<style scoped>
.plan-page {
  max-width: 880px;
  margin: 0 auto;
  padding: 24px 20px 32px;
}
.back-btn {
  margin-bottom: 10px;
}
.plan-card {
  border-radius: var(--wb-radius-lg);
  margin-bottom: 18px;
}
.card-head {
  display: flex;
  align-items: center;
  gap: 10px;
}
.plan-title {
  font-size: 18px;
  font-weight: 650;
  color: var(--wb-text);
}
.planning-icon {
  font-size: 28px;
  color: var(--wb-primary);
}
.summary-row {
  display: flex;
  align-items: center;
  gap: 12px;
}
.summary-bar {
  flex: 1;
}
.summary-text {
  flex: none;
  font-size: 13px;
  color: var(--wb-text-muted);
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 14px;
}

/* 阶段时间线：左侧序号轨道 + 右侧内容 */
.timeline {
  position: relative;
  padding-left: 6px;
}
.stage {
  display: flex;
  gap: 14px;
  position: relative;
  padding-bottom: 22px;
}
.stage:last-child {
  padding-bottom: 0;
}
.stage:not(:last-child) .stage-rail::after {
  content: '';
  position: absolute;
  left: 17px;
  top: 38px;
  bottom: -4px;
  width: 2px;
  background: var(--wb-border);
}
.stage-rail {
  flex: none;
  position: relative;
}
.stage-dot {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border-radius: 50%;
  background: var(--wb-gradient);
  color: #fff;
  font-size: 14px;
  font-weight: 600;
}
.stage-body {
  flex: 1;
  min-width: 0;
}
.stage-head {
  display: flex;
  align-items: center;
  gap: 10px;
}
.stage-title {
  font-size: 15px;
  font-weight: 650;
  color: var(--wb-text);
}
.stage-objective {
  margin: 6px 0 0;
  font-size: 13px;
  line-height: 1.6;
  color: var(--wb-text-muted);
}
.stage-outcome {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.item-list {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.item-card {
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius);
  padding: 12px 14px;
  background: var(--wb-surface);
  transition: border-color 0.15s ease, box-shadow 0.15s ease;
}
.item-card.clickable {
  cursor: pointer;
}
.item-card.clickable:hover {
  border-color: var(--wb-primary);
  box-shadow: var(--wb-shadow-sm);
}
.item-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
}
.item-title {
  font-weight: 600;
  font-size: 14px;
  color: var(--wb-text);
}
.item-points {
  margin: 8px 0 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 1.7;
  color: var(--wb-text-muted);
}
.item-prereq {
  margin-top: 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.item-link {
  display: inline-block;
  margin-top: 8px;
  font-size: 13px;
  font-weight: 500;
  color: var(--wb-primary);
}
</style>
