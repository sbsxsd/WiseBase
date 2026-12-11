<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import { getUsageSummary } from '@/api/admin'
import type { UsageSummary } from '@/api/admin'

/**
 * 用量报表：总览 + 按模型 / 按租户 / 按日三个维度。
 * 日期默认最近 30 天，切换后手动查询（数据来自 chat_message 与 teach_ai_call 聚合）。
 */
const loading = ref(false)
const summary = ref<UsageSummary | null>(null)
const dateRange = ref<[string, string]>(defaultRange())

function formatDate(date: Date) {
  const y = date.getFullYear()
  const m = `${date.getMonth() + 1}`.padStart(2, '0')
  const d = `${date.getDate()}`.padStart(2, '0')
  return `${y}-${m}-${d}`
}

function defaultRange(): [string, string] {
  const end = new Date()
  const start = new Date()
  start.setDate(end.getDate() - 29)
  return [formatDate(start), formatDate(end)]
}

function formatNumber(value?: number) {
  return (value ?? 0).toLocaleString('zh-CN')
}

const totalTokens = computed(() => summary.value?.totalTokens ?? 0)
const chatTokens = computed(
  () => (summary.value?.chatPromptTokens ?? 0) + (summary.value?.chatCompletionTokens ?? 0)
)
const teachTokens = computed(
  () => (summary.value?.teachPromptTokens ?? 0) + (summary.value?.teachCompletionTokens ?? 0)
)

async function fetchSummary() {
  loading.value = true
  try {
    const body = await getUsageSummary({
      startDate: dateRange.value?.[0],
      endDate: dateRange.value?.[1]
    })
    summary.value = body.data
  } catch {
    ElMessage.error('用量报表加载失败')
  } finally {
    loading.value = false
  }
}

onMounted(fetchSummary)
</script>

<template>
  <div v-loading="loading" class="panel">
    <div class="toolbar">
      <el-date-picker
        v-model="dateRange"
        type="daterange"
        value-format="YYYY-MM-DD"
        range-separator="至"
        start-placeholder="开始日期"
        end-placeholder="结束日期"
        :clearable="false"
        class="date-picker"
      />
      <el-button type="primary" :icon="Search" @click="fetchSummary">查询</el-button>
      <span class="hint">
        统计区间：{{ summary?.startDate ?? '-' }} ~ {{ summary?.endDate ?? '-' }}
      </span>
    </div>

    <el-row :gutter="14" class="stat-row">
      <el-col :xs="12" :sm="6">
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">总 Token</div>
          <div class="stat-value">{{ formatNumber(totalTokens) }}</div>
        </el-card>
      </el-col>
      <el-col :xs="12" :sm="6">
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">对话 Token / 调用</div>
          <div class="stat-value">{{ formatNumber(chatTokens) }}</div>
          <div class="stat-sub">{{ formatNumber(summary?.chatCalls) }} 次</div>
        </el-card>
      </el-col>
      <el-col :xs="12" :sm="6">
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">教研 Token / 调用</div>
          <div class="stat-value">{{ formatNumber(teachTokens) }}</div>
          <div class="stat-sub">{{ formatNumber(summary?.teachCalls) }} 次</div>
        </el-card>
      </el-col>
      <el-col :xs="12" :sm="6">
        <el-card shadow="never" class="stat-card">
          <div class="stat-label">覆盖天数</div>
          <div class="stat-value">{{ summary?.byDay?.length ?? 0 }}</div>
          <div class="stat-sub">有调用的日期</div>
        </el-card>
      </el-col>
    </el-row>

    <div class="section">
      <h3 class="section-title">按模型</h3>
      <el-table :data="summary?.byModel ?? []" stripe size="small">
        <el-table-column prop="model" label="模型" min-width="220" show-overflow-tooltip />
        <el-table-column label="对话调用" width="110">
          <template #default="{ row }">{{ formatNumber(row.chatCalls) }}</template>
        </el-table-column>
        <el-table-column label="教研调用" width="110">
          <template #default="{ row }">{{ formatNumber(row.teachCalls) }}</template>
        </el-table-column>
        <el-table-column label="Token" width="140">
          <template #default="{ row }">{{ formatNumber(row.tokens) }}</template>
        </el-table-column>
      </el-table>
    </div>

    <div class="section">
      <h3 class="section-title">按租户</h3>
      <el-table :data="summary?.byTenant ?? []" stripe size="small">
        <el-table-column prop="tenantName" label="租户" min-width="160" show-overflow-tooltip />
        <el-table-column label="Token 已用 / 配额" min-width="220">
          <template #default="{ row }">
            {{ formatNumber(row.usedToken) }} / {{ formatNumber(row.quotaToken) }}
          </template>
        </el-table-column>
        <el-table-column label="教研调用" width="110">
          <template #default="{ row }">{{ formatNumber(row.teachCalls) }}</template>
        </el-table-column>
        <el-table-column label="教研 Token" width="140">
          <template #default="{ row }">{{ formatNumber(row.teachTokens) }}</template>
        </el-table-column>
      </el-table>
    </div>

    <div class="section">
      <h3 class="section-title">按日</h3>
      <el-table :data="summary?.byDay ?? []" stripe size="small" max-height="360">
        <el-table-column prop="date" label="日期" width="130" />
        <el-table-column label="总 Token" width="140">
          <template #default="{ row }">{{ formatNumber(row.totalTokens) }}</template>
        </el-table-column>
        <el-table-column label="对话 Token" width="140">
          <template #default="{ row }">{{ formatNumber(row.chatTokens) }}</template>
        </el-table-column>
        <el-table-column label="教研 Token" width="140">
          <template #default="{ row }">{{ formatNumber(row.teachTokens) }}</template>
        </el-table-column>
        <el-table-column label="调用次数" width="110">
          <template #default="{ row }">{{ formatNumber(row.calls) }}</template>
        </el-table-column>
      </el-table>
    </div>
  </div>
</template>

<style scoped>
.panel {
  padding-top: 4px;
}
.toolbar {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 14px;
}
.date-picker {
  width: 280px;
}
.hint {
  color: var(--wb-text-muted);
  font-size: 12px;
}
.stat-row {
  margin-bottom: 6px;
}
.stat-card {
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius);
}
.stat-label {
  color: var(--wb-text-muted);
  font-size: 12px;
}
.stat-value {
  margin-top: 6px;
  font-size: 22px;
  font-weight: 650;
  color: var(--wb-text);
}
.stat-sub {
  margin-top: 2px;
  color: var(--wb-text-muted);
  font-size: 12px;
}
.section {
  margin-top: 20px;
}
.section-title {
  margin: 0 0 8px;
  font-size: 15px;
  font-weight: 600;
  color: var(--wb-text);
}
</style>
