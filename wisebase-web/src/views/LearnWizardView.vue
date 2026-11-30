<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Back } from '@element-plus/icons-vue'
import { createGoal } from '@/api/teach'

/**
 * 新建学习目标：
 * - 从知识库文档详情跳入时携带 kbId/docId，走 DOC_TO_LESSON
 * - 直接输入主题时走 TOPIC_TO_PATH
 * 创建成功后进入目标澄清页补齐学习画像。
 */
const route = useRoute()
const router = useRouter()

const kbId = route.query.kbId ? Number(route.query.kbId) : undefined
const rawDocId = route.query.docId ? Number(route.query.docId) : undefined
const docId = rawDocId && !Number.isNaN(rawDocId) ? rawDocId : undefined
const docName = (route.query.docName as string) || ''
const fromDoc = computed(() => docId !== undefined)

const form = reactive({
  title: docName.slice(0, 128),
  topic: docName.slice(0, 255),
  requirement: ''
})
const submitting = ref(false)

async function submit() {
  if (!form.title.trim()) {
    ElMessage.warning('请填写学习主题')
    return
  }
  if (!form.topic.trim()) {
    ElMessage.warning('请填写想学习的具体内容')
    return
  }
  submitting.value = true
  try {
    const topic = (form.requirement.trim()
      ? `${form.topic.trim()}（${form.requirement.trim()}）`
      : form.topic.trim()).slice(0, 255)
    const body = await createGoal({
      title: form.title.trim().slice(0, 128),
      topic,
      subject: 'computer-ai',
      goalType: fromDoc.value ? 'DOC_TO_LESSON' : 'TOPIC_TO_PATH',
      kbIds: kbId ? [kbId] : undefined,
      docIds: docId ? [docId] : undefined
    })
    ElMessage.success('已创建学习目标，请补充学习画像')
    router.push(`/learn/goals/${body.data.id}`)
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="wizard-page">
    <el-button :icon="Back" link class="back-btn" @click="router.back()">返回</el-button>

    <el-card shadow="never" class="wizard-card">
      <template #header>
        <div class="card-head">
          <span class="card-title">新建讲解目标</span>
          <el-tag v-if="fromDoc" size="small" type="success" effect="plain">基于文档生成</el-tag>
          <el-tag v-else size="small" effect="plain">基于主题生成</el-tag>
        </div>
      </template>

      <el-alert
        v-if="fromDoc"
        class="source-alert"
        type="success"
        :closable="false"
        show-icon
        :title="`来源文档：${docName || `#${docId}`}`"
        description="系统会基于该文档内容生成通俗讲解，并自动追问学习画像以匹配讲解深度。"
      />

      <el-form label-position="top" @submit.prevent="submit">
        <el-form-item label="学习主题" required>
          <el-input v-model="form.title" maxlength="128" show-word-limit placeholder="例如：WiseBase RAG 混合检索" />
        </el-form-item>
        <el-form-item label="想学习的具体内容" required>
          <el-input
            v-model="form.topic"
            maxlength="255"
            show-word-limit
            placeholder="例如：RAG 混合检索的原理与实现"
          />
        </el-form-item>
        <el-form-item label="补充要求（可选）">
          <el-input
            v-model="form.requirement"
            type="textarea"
            :rows="3"
            maxlength="300"
            show-word-limit
            placeholder="例如：多给代码示例，先讲原理再讲落地"
          />
        </el-form-item>
      </el-form>

      <div class="actions">
        <el-button @click="router.back()">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="submit">创建并开始澄清</el-button>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.wizard-page {
  max-width: 720px;
  margin: 0 auto;
  padding: 24px 20px 32px;
}
.back-btn {
  margin-bottom: 10px;
}
.wizard-card {
  border-radius: var(--wb-radius-lg);
}
.card-head {
  display: flex;
  align-items: center;
  gap: 10px;
}
.card-title {
  font-size: 18px;
  font-weight: 650;
  color: var(--wb-text);
}
.source-alert {
  margin-bottom: 16px;
}
.actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 8px;
}
</style>
