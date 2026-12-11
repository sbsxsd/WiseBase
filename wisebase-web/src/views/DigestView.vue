<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { fetchDigestByDate, fetchLatestDigest, runDigest, type DailyDigest } from '@/api/digest'
import { useAuthStore } from '@/stores/auth'
import { renderMarkdown } from '@/utils/markdown'

/**
 * 每日简报：展示 AI 汇总的当日资讯简报。
 * - 默认加载最新一份；选择日期可回看历史
 * - ADMIN 可手动触发当天生成（force 覆盖已存在的简报）
 */
const auth = useAuthStore()
const isAdmin = computed(() => auth.user?.role === 'ADMIN')

const loading = ref(false)
const running = ref(false)
const digest = ref<DailyDigest | null>(null)
const pickedDate = ref<string>('')

const contentHtml = computed(() => (digest.value ? renderMarkdown(digest.value.content, 0) : ''))

async function loadLatest() {
  loading.value = true
  try {
    const res = await fetchLatestDigest()
    digest.value = res.data ?? null
    pickedDate.value = digest.value?.digestDate ?? ''
  } finally {
    loading.value = false
  }
}

async function loadByDate(date: string | null) {
  if (!date) {
    return
  }
  loading.value = true
  try {
    const res = await fetchDigestByDate(date)
    digest.value = res.data ?? null
    if (!digest.value) {
      ElMessage.info(`${date} 暂无简报`)
    }
  } finally {
    loading.value = false
  }
}

async function generate(force = false) {
  running.value = true
  try {
    const res = await runDigest({ date: pickedDate.value || undefined, force })
    digest.value = res.data
    pickedDate.value = res.data.digestDate
    ElMessage.success(res.message || '简报已生成')
  } finally {
    running.value = false
  }
}

onMounted(loadLatest)
</script>

<template>
  <div class="digest-page">
    <div class="page-head">
      <div>
        <h2 class="title">每日简报</h2>
        <p class="subtitle">每日资讯自动采集与 AI 汇总，可回溯历史。</p>
      </div>
      <div class="actions">
        <el-date-picker
          v-model="pickedDate"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="选择日期"
          :clearable="false"
          @change="loadByDate"
        />
        <el-button :loading="loading" @click="loadLatest">最新</el-button>
        <el-button v-if="isAdmin" type="primary" :loading="running" @click="generate(false)">
          生成当日简报
        </el-button>
      </div>
    </div>

    <el-skeleton v-if="loading" :rows="8" animated />

    <el-empty v-else-if="!digest" description="暂无简报，等待每日定时生成或由管理员手动触发" />

    <template v-else>
      <el-card class="digest-card" shadow="never">
        <div class="digest-meta">
          <span class="date">{{ digest.digestDate }}</span>
          <span v-if="digest.createTime" class="created">生成于 {{ digest.createTime }}</span>
          <el-tag size="small" type="info">素材库 #{{ digest.kbId }}</el-tag>
        </div>
        <div class="md-body" v-html="contentHtml" />
      </el-card>

      <el-card v-if="digest.sources.length" class="sources-card" shadow="never">
        <template #header>来源（{{ digest.sources.length }}）</template>
        <ul class="source-list">
          <li v-for="(url, idx) in digest.sources" :key="url">
            <span class="idx">{{ idx + 1 }}.</span>
            <a :href="url" target="_blank" rel="noopener noreferrer">{{ url }}</a>
          </li>
        </ul>
      </el-card>
    </template>
  </div>
</template>

<style scoped>
.digest-page {
  max-width: 960px;
  margin: 0 auto;
  padding: 24px 20px 60px;
}
.page-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 18px;
}
.title {
  margin: 0;
  font-size: 22px;
  color: var(--wb-text);
}
.subtitle {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--wb-text-muted);
}
.actions {
  display: flex;
  align-items: center;
  gap: 10px;
}
.digest-card {
  border-radius: 14px;
  border: 1px solid var(--wb-border);
}
.digest-meta {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 14px;
  padding-bottom: 12px;
  border-bottom: 1px dashed var(--wb-border);
}
.digest-meta .date {
  font-size: 18px;
  font-weight: 700;
  color: var(--wb-text);
}
.digest-meta .created {
  font-size: 12px;
  color: var(--wb-text-muted);
}
.md-body :deep(h2) {
  font-size: 16px;
  margin: 18px 0 8px;
  color: var(--wb-text);
}
.md-body :deep(p) {
  margin: 0 0 8px;
  line-height: 1.8;
}
.md-body :deep(ul),
.md-body :deep(ol) {
  padding-left: 22px;
  margin: 0 0 8px;
}
.md-body :deep(a) {
  color: var(--el-color-primary);
  word-break: break-all;
}
.sources-card {
  margin-top: 16px;
  border-radius: 14px;
  border: 1px solid var(--wb-border);
}
.source-list {
  margin: 0;
  padding: 0;
  list-style: none;
}
.source-list li {
  display: flex;
  gap: 8px;
  padding: 4px 0;
  font-size: 13px;
}
.source-list .idx {
  color: var(--wb-text-muted);
}
.source-list a {
  color: var(--el-color-primary);
  word-break: break-all;
}
</style>
