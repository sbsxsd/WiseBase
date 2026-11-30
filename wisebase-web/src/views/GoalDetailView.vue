<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Back } from '@element-plus/icons-vue'
import { answerGoal, confirmGoal, createGoalPlan, createLesson, getGoal } from '@/api/teach'
import type { ClarifyQuestion, TeachGoal } from '@/api/teach'

/**
 * 学习目标澄清页：
 * DRAFT → 逐轮回答结构化问题（后端 P0 为确定性槽位补齐，跳过不会推进状态，故必须作答）
 * READY → 展示默认假设并确认目标
 * CONFIRMED → 创建讲解文档草稿，进入大纲页
 */
const route = useRoute()
const router = useRouter()
const goalId = Number(route.params.id)

const goal = ref<TeachGoal | null>(null)
const answers = ref<Record<string, string>>({})
const loading = ref(true)
const submitting = ref(false)
const confirming = ref(false)
const creating = ref(false)
const creatingPlan = ref(false)

const LEVEL_TEXT: Record<string, string> = {
  ZERO: '零基础',
  BEGINNER: '会一点语法',
  INTERMEDIATE: '有项目经验',
  ADVANCED: '进阶'
}
const PURPOSE_TEXT: Record<string, string> = {
  LEARN: '入门了解',
  INTERVIEW: '准备面试',
  PROJECT: '做项目',
  TRANSITION: '转行',
  OTHER: '其他'
}

const statusText = computed(() => {
  const map: Record<string, string> = {
    DRAFT: '信息收集中',
    READY: '待确认',
    CONFIRMED: '已确认',
    ARCHIVED: '已归档'
  }
  return goal.value ? map[goal.value.status] || goal.value.status : ''
})

function resetAnswers(questions: ClarifyQuestion[]) {
  const next: Record<string, string> = {}
  for (const q of questions) {
    next[q.key] = answers.value[q.key] || ''
  }
  answers.value = next
}

async function load(showLoading = false) {
  if (showLoading) loading.value = true
  try {
    const body = await getGoal(goalId)
    goal.value = body.data
    resetAnswers(body.data.questions || [])
  } finally {
    loading.value = false
  }
}

async function submitAnswers() {
  if (!goal.value) return
  const questions = goal.value.questions || []
  const missing = questions.filter((q) => !(answers.value[q.key] || '').trim())
  if (missing.length) {
    ElMessage.warning(`请先回答：${missing.map((q) => q.question).join('；')}`)
    return
  }
  const payload: Record<string, string> = {}
  for (const q of questions) {
    payload[q.key] = answers.value[q.key].trim()
  }
  submitting.value = true
  try {
    const body = await answerGoal(goalId, { answers: payload })
    goal.value = body.data
    resetAnswers(body.data.questions || [])
    if (body.data.ready) {
      ElMessage.success('学习画像已齐备，请确认目标')
    }
  } finally {
    submitting.value = false
  }
}

async function onConfirm() {
  confirming.value = true
  try {
    await confirmGoal(goalId)
    await load()
    ElMessage.success('学习目标已确认')
  } finally {
    confirming.value = false
  }
}

async function onCreateLesson() {
  if (!goal.value) return
  creating.value = true
  try {
    const body = await createLesson({
      goalId,
      kbIds: goal.value.kbIds?.length ? goal.value.kbIds : undefined,
      docIds: goal.value.docIds?.length ? goal.value.docIds : undefined,
      title: goal.value.title
    })
    ElMessage.success('已创建讲解文档，开始规划大纲')
    router.push(`/learn/lessons/${body.data.id}/outline`)
  } finally {
    creating.value = false
  }
}

/** 主题转路线：提交异步规划任务后进入路线页（页面会自动轮询直至结构生成） */
async function onCreatePlan() {
  creatingPlan.value = true
  try {
    const body = await createGoalPlan(goalId)
    ElMessage.success('已提交路线规划任务')
    router.push(`/learn/plans/${body.data.planId}`)
  } finally {
    creatingPlan.value = false
  }
}

onMounted(() => load(true))
</script>

<template>
  <div v-loading="loading" class="goal-page">
    <el-button :icon="Back" link class="back-btn" @click="router.back()">返回</el-button>

    <el-card v-if="goal" shadow="never" class="goal-card">
      <template #header>
        <div class="card-head">
          <span class="goal-title">{{ goal.title }}</span>
          <el-tag size="small" :type="goal.status === 'DRAFT' ? 'warning' : 'success'" effect="plain">
            {{ statusText }}
          </el-tag>
          <el-tag size="small" type="info" effect="plain">
            {{ goal.goalType === 'DOC_TO_LESSON' ? '文档转讲解' : '主题转路线' }}
          </el-tag>
        </div>
      </template>

      <div class="overview">
        <div class="overview-item clarity">
          <span class="label">需求清晰度</span>
          <el-progress :percentage="goal.clarityScore" :stroke-width="10" />
        </div>
        <div class="overview-tags">
          <el-tag v-if="goal.subject" size="small" effect="plain">方向：{{ goal.subject }}</el-tag>
          <el-tag v-if="goal.learnerLevel" size="small" effect="plain">
            基础：{{ LEVEL_TEXT[goal.learnerLevel] || goal.learnerLevel }}
          </el-tag>
          <el-tag v-if="goal.purpose" size="small" effect="plain">
            目的：{{ PURPOSE_TEXT[goal.purpose] || goal.purpose }}
          </el-tag>
          <el-tag v-if="goal.timeBudget" size="small" effect="plain">时间：{{ goal.timeBudget }}</el-tag>
          <el-tag v-if="goal.topic" size="small" type="info" effect="plain">{{ goal.topic }}</el-tag>
        </div>
      </div>

      <div v-if="goal.status === 'DRAFT'" class="clarify-block">
        <div class="block-title">为了更准确地生成内容，还需要了解：</div>
        <el-form label-position="top" class="question-list">
          <el-form-item v-for="q in goal.questions" :key="q.key" :label="q.question">
            <el-radio-group v-if="q.options && q.options.length" v-model="answers[q.key]">
              <el-radio v-for="opt in q.options" :key="opt.value" :value="opt.value">{{ opt.label }}</el-radio>
            </el-radio-group>
            <el-input v-else v-model="answers[q.key]" maxlength="120" placeholder="直接输入你的答案" />
          </el-form-item>
        </el-form>
        <div class="actions">
          <el-button type="primary" :loading="submitting" @click="submitAnswers">提交本轮回答</el-button>
        </div>
      </div>

      <div v-else-if="goal.status === 'READY'" class="ready-block">
        <el-alert type="success" :closable="false" show-icon title="学习画像已齐备">
          <template #default>
            <p class="assumption">{{ goal.assumption || '按已收集的信息生成，后续可在大纲页调整。' }}</p>
          </template>
        </el-alert>
        <div class="actions">
          <el-button type="primary" :loading="confirming" @click="onConfirm">确认学习目标</el-button>
        </div>
      </div>

      <div v-else-if="goal.status === 'CONFIRMED'" class="confirmed-block">
        <el-result
          icon="success"
          title="学习目标已确认"
          :sub-title="goal.goalType === 'TOPIC_TO_PATH'
            ? '下一步将基于该目标规划学习路线，路线确认后才会计费生成课时讲解。'
            : '下一步将基于该目标规划讲解大纲，大纲确认后才会计费生成正文。'"
        />
        <div class="actions">
          <el-button
            v-if="goal.goalType === 'TOPIC_TO_PATH'"
            type="primary"
            :loading="creatingPlan"
            @click="onCreatePlan"
          >
            生成学习路线
          </el-button>
          <el-button v-else type="primary" :loading="creating" @click="onCreateLesson">创建讲解文档</el-button>
        </div>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.goal-page {
  max-width: 880px;
  margin: 0 auto;
  padding: 24px 20px 32px;
}
.back-btn {
  margin-bottom: 10px;
}
.goal-card {
  border-radius: var(--wb-radius-lg);
}
.card-head {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
}
.goal-title {
  font-size: 18px;
  font-weight: 650;
  color: var(--wb-text);
}
.overview {
  padding-bottom: 16px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.clarity {
  display: flex;
  align-items: center;
  gap: 12px;
}
.clarity .label {
  flex: none;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.clarity :deep(.el-progress) {
  flex: 1;
}
.overview-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}
.block-title {
  margin: 18px 0 6px;
  font-size: 14px;
  font-weight: 600;
}
.question-list :deep(.el-form-item) {
  margin-bottom: 16px;
}
.assumption {
  margin: 6px 0 0;
  font-size: 13px;
  line-height: 1.7;
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 12px;
}
</style>
