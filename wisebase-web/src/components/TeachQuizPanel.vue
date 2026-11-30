<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { generateQuiz, getLatestQuiz, submitQuizAnswers } from '@/api/teach'
import type { QuizSubmitResult, TeachQuiz, TeachQuizQuestion } from '@/api/teach'

/**
 * 随堂测验面板：
 * - 生成测验（选当前章节或全文），题目由后端按章节目标 + 正文 + 引用来源出 3-5 题
 * - 客观题（单选/多选）作答后提交判分，简答/代码题展示参考答案
 * - 解析中的 [Sn] 与测验 refs 对应，展示来源名称
 */
const props = defineProps<{
  lessonId: number
  /** 当前阅读到的章节 seq，作为默认出题范围 */
  activeSeq?: number | null
  /** 章节列表，用于出题范围选择 */
  sections: { seq: number; title: string; status: string }[]
  /** 正文生成完成后才允许测验 */
  canQuiz: boolean
}>()

const quiz = ref<TeachQuiz | null>(null)
const loading = ref(false)
const generating = ref(false)
const submitting = ref(false)
const result = ref<QuizSubmitResult | null>(null)
/** 每题作答状态：seq → 答案（多选为字母数组） */
const answers = ref<Record<number, string>>({})
const multiAnswers = ref<Record<number, string[]>>({})
/** 出题范围：null 全文 / 数字章节 seq */
const scopeSeq = ref<number | null>(null)

const doneSections = computed(() => props.sections.filter((s) => s.status === 'DONE'))

/** 所有客观题都已作答才允许提交 */
const allAnswered = computed(() => {
  if (!quiz.value) return false
  return quiz.value.questions
    .filter((q) => q.questionType === 'SINGLE' || q.questionType === 'MULTI')
    .every((q) => (answers.value[q.seq] || multiAnswers.value[q.seq]?.length) )
})

async function loadLatest() {
  if (!props.canQuiz) return
  loading.value = true
  try {
    const body = await getLatestQuiz(props.lessonId)
    quiz.value = body.data || null
    result.value = null
    resetAnswers()
  } catch {
    // 加载失败不打断阅读
  } finally {
    loading.value = false
  }
}

function resetAnswers() {
  answers.value = {}
  multiAnswers.value = {}
}

async function onGenerate() {
  if (generating.value) return
  generating.value = true
  try {
    const body = await generateQuiz(props.lessonId, scopeSeq.value)
    quiz.value = body.data
    result.value = null
    resetAnswers()
    ElMessage.success('测验已生成')
  } catch {
    // 失败提示由 axios 拦截器统一弹出
  } finally {
    generating.value = false
  }
}

async function onSubmit() {
  if (!quiz.value || submitting.value || !allAnswered.value) return
  submitting.value = true
  try {
    const payload = quiz.value.questions
      .filter((q) => q.questionType === 'SINGLE' || q.questionType === 'MULTI')
      .map((q) => ({
        seq: q.seq,
        answer: q.questionType === 'MULTI'
          ? [...(multiAnswers.value[q.seq] || [])].sort().join('')
          : answers.value[q.seq] || ''
      }))
    const body = await submitQuizAnswers(props.lessonId, quiz.value.id, payload)
    result.value = body.data
    // 把每题判定（correct/answer/explain）合并回题目列表，供 ✓/✗ 与解析渲染
    for (const item of body.data.items) {
      const q = quiz.value.questions.find((x) => x.seq === item.seq)
      if (q) {
        q.correct = item.correct
        q.answer = item.answer
        q.explain = item.explain
        q.userAnswer = item.userAnswer
      }
    }
  } catch {
    // 失败提示由 axios 拦截器统一弹出
  } finally {
    submitting.value = false
  }
}

/** 选项首字母（"A. xxx" → "A"） */
function optionLetter(option: string): string {
  const m = option.match(/^\s*([A-Za-z])[.、．]/)
  return m ? m[1].toUpperCase() : option.trim().charAt(0).toUpperCase()
}

function refName(index: number): string {
  const ref = quiz.value?.refs?.find((r) => r.index === index)
  return ref?.docName || '来源'
}

/** 解析中的 [Sn] 替换为来源名称（纯文本展示，避免注入） */
function explainText(explain: string | null | undefined): string {
  if (!explain) return ''
  return explain.replace(/\[S(\d+)]/g, (_all, n) => `[${refName(Number(n))}]`)
}

onMounted(loadLatest)
</script>

<template>
  <aside class="quiz-panel">
    <div v-if="!canQuiz" class="quiz-disabled">正文生成完成后即可随堂测验</div>
    <template v-else>
      <!-- 生成控制条 -->
      <div class="quiz-toolbar">
        <el-select
          v-model="scopeSeq"
          size="small"
          placeholder="出题范围"
          class="scope-select"
          :disabled="generating"
        >
          <el-option label="全文" :value="null" />
          <el-option
            v-for="s in doneSections"
            :key="s.seq"
            :label="`${s.seq}. ${s.title}`"
            :value="s.seq"
          />
        </el-select>
        <el-button
          size="small"
          type="primary"
          :loading="generating"
          @click="onGenerate"
        >
          {{ quiz ? '重新生成' : '生成测验' }}
        </el-button>
      </div>

      <el-empty
        v-if="!loading && !quiz"
        description="根据章节内容出 3-5 道题，检验学习效果"
        :image-size="60"
      />

      <!-- 题目列表 -->
      <div v-else-if="quiz" class="quiz-body">
        <div class="quiz-meta">
          第 {{ quiz.sectionSeq ? `${quiz.sectionSeq} 章` : '全文' }}测验 · {{ quiz.questions.length }} 题
        </div>
        <div v-for="q in quiz.questions" :key="q.seq" class="quiz-question">
          <div class="q-stem">
            <span class="q-seq">{{ q.seq }}.</span>
            <span class="q-type-tag">{{ q.questionType === 'SINGLE' ? '单选' : q.questionType === 'MULTI' ? '多选' : q.questionType === 'CODE' ? '代码' : '简答' }}</span>
            {{ q.stem }}
          </div>

          <!-- 客观题作答 -->
          <el-radio-group
            v-if="q.questionType === 'SINGLE'"
            v-model="answers[q.seq]"
            :disabled="!!result"
            class="q-options"
          >
            <el-radio v-for="opt in q.options || []" :key="opt" :value="optionLetter(opt)">
              {{ opt }}
            </el-radio>
          </el-radio-group>
          <el-checkbox-group
            v-else-if="q.questionType === 'MULTI'"
            v-model="multiAnswers[q.seq]"
            :disabled="!!result"
            class="q-options"
          >
            <el-checkbox v-for="opt in q.options || []" :key="opt" :value="optionLetter(opt)">
              {{ opt }}
            </el-checkbox>
          </el-checkbox-group>
          <!-- 简答/代码题：仅展示输入框供作答（不判分） -->
          <el-input
            v-else
            v-model="answers[q.seq]"
            type="textarea"
            :rows="3"
            resize="none"
            :disabled="!!result"
            placeholder="可写下你的答案，提交后对照参考答案（不自动判分）"
          />

          <!-- 判分结果 -->
          <div v-if="result" class="q-result">
            <div class="q-verdict" :class="q.correct === true ? 'is-right' : q.correct === false ? 'is-wrong' : 'is-ref'">
              <template v-if="q.correct === true">✓ 回答正确</template>
              <template v-else-if="q.correct === false">✗ 回答错误</template>
              <template v-else>参考答案（不自动判分）</template>
            </div>
            <div class="q-answer">参考答案：{{ q.answer }}</div>
            <div v-if="q.explain" class="q-explain">解析：{{ explainText(q.explain) }}</div>
          </div>
        </div>

        <!-- 提交 / 成绩 -->
        <div class="quiz-footer">
          <template v-if="result">
            <div class="score-line">
              客观题得分 <b>{{ result.score ?? '—' }}</b>
              <span class="score-detail">（{{ result.correctCount }}/{{ result.objectiveTotal }}）</span>
            </div>
            <el-button size="small" @click="onGenerate" :loading="generating">再来一组</el-button>
          </template>
          <el-button
            v-else
            size="small"
            type="primary"
            :disabled="!allAnswered"
            :loading="submitting"
            @click="onSubmit"
          >
            提交判分
          </el-button>
        </div>
      </div>
    </template>
  </aside>
</template>

<style scoped>
.quiz-panel {
  display: flex;
  flex-direction: column;
  background: #fff;
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius-lg);
  box-shadow: var(--wb-shadow-xs);
  padding: 12px;
  gap: 10px;
}
.quiz-disabled {
  padding: 24px 12px;
  text-align: center;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.quiz-toolbar {
  display: flex;
  gap: 8px;
  justify-content: space-between;
}
.scope-select {
  width: 180px;
}
.quiz-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 560px;
  overflow: auto;
  padding-right: 2px;
}
.quiz-meta {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.quiz-question {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.q-stem {
  font-size: 13px;
  line-height: 1.6;
  word-break: break-word;
}
.q-seq {
  font-weight: 600;
  margin-right: 4px;
}
.q-type-tag {
  display: inline-block;
  margin-right: 6px;
  padding: 0 6px;
  border-radius: 8px;
  font-size: 11px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
}
.q-options {
  display: flex;
  flex-direction: column;
  gap: 2px;
  align-items: flex-start;
}
.q-options :deep(.el-radio),
.q-options :deep(.el-checkbox) {
  margin-right: 0;
  height: 24px;
  white-space: normal;
  align-items: flex-start;
}
.q-options :deep(.el-radio__label),
.q-options :deep(.el-checkbox__label) {
  font-size: 13px;
  line-height: 1.5;
  word-break: break-word;
}
.q-result {
  border-top: 1px dashed var(--el-border-color-lighter);
  padding-top: 8px;
  font-size: 12px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.q-verdict {
  font-weight: 600;
}
.q-verdict.is-right {
  color: var(--el-color-success);
}
.q-verdict.is-wrong {
  color: var(--el-color-danger);
}
.q-verdict.is-ref {
  color: var(--el-color-primary);
}
.q-answer {
  color: var(--el-text-color-primary);
  word-break: break-word;
}
.q-explain {
  color: var(--el-text-color-secondary);
  line-height: 1.6;
  word-break: break-word;
}
.quiz-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.score-line {
  font-size: 13px;
}
.score-detail {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
</style>
