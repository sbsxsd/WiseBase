<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Search } from '@element-plus/icons-vue'
import { listTenants, resetTenantUsage, updateTenantQuota } from '@/api/admin'
import type { TenantQuota } from '@/api/admin'

/**
 * 租户配额：分页查询 + 调整 Token/存储配额 + 重置本月已用 Token。
 */
const loading = ref(false)
const list = ref<TenantQuota[]>([])
const total = ref(0)
const query = reactive({ pageNum: 1, pageSize: 10, keyword: '' })

const quotaVisible = ref(false)
const saving = ref(false)
const editing = ref<TenantQuota | null>(null)
const quotaForm = reactive({ quotaToken: 0, storageGb: 0 })

const GB = 1024 * 1024 * 1024

function formatNumber(value?: number) {
  return (value ?? 0).toLocaleString('zh-CN')
}

function bytesToGb(bytes?: number) {
  return Number(((bytes ?? 0) / GB).toFixed(2))
}

async function fetchList() {
  loading.value = true
  try {
    const body = await listTenants(query)
    list.value = body.data
    total.value = body.total ?? body.data.length
  } finally {
    loading.value = false
  }
}

function search() {
  query.pageNum = 1
  fetchList()
}

function openQuota(row: TenantQuota) {
  editing.value = row
  quotaForm.quotaToken = row.quotaToken
  quotaForm.storageGb = bytesToGb(row.quotaStorage)
  quotaVisible.value = true
}

async function onSaveQuota() {
  if (!editing.value) return
  if (quotaForm.quotaToken <= 0) {
    ElMessage.warning('Token 配额需大于 0')
    return
  }
  saving.value = true
  try {
    await updateTenantQuota(editing.value.id, {
      quotaToken: quotaForm.quotaToken,
      quotaStorage: Math.round(quotaForm.storageGb * GB)
    })
    ElMessage.success('配额已更新')
    quotaVisible.value = false
    fetchList()
  } finally {
    saving.value = false
  }
}

async function onResetUsage(row: TenantQuota) {
  const ok = await ElMessageBox.confirm(
    `确定将「${row.name}」本月已用 Token（${formatNumber(row.usedToken)}）重置为 0？`,
    '重置确认',
    { type: 'warning', confirmButtonText: '重置', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return
  await resetTenantUsage(row.id)
  ElMessage.success('已重置用量')
  fetchList()
}

onMounted(fetchList)
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <el-input
        v-model="query.keyword"
        placeholder="搜索租户名称"
        clearable
        class="search-input"
        :prefix-icon="Search"
        @keyup.enter="search"
        @clear="search"
      />
      <span class="toolbar-count">共 {{ total }} 个租户</span>
    </div>

    <el-table v-loading="loading" :data="list" stripe>
      <el-table-column prop="id" label="ID" width="72" />
      <el-table-column prop="name" label="租户" min-width="160" show-overflow-tooltip />
      <el-table-column label="Token 配额 / 已用" min-width="220">
        <template #default="{ row }">
          <div class="quota-cell">
            <span>{{ formatNumber(row.usedToken) }} / {{ formatNumber(row.quotaToken) }}</span>
            <el-progress
              :percentage="Math.min(100, Math.round(row.usagePercent))"
              :status="row.usagePercent >= 90 ? 'exception' : row.usagePercent >= 70 ? 'warning' : ''"
              :show-text="false"
              :stroke-width="6"
            />
          </div>
        </template>
      </el-table-column>
      <el-table-column label="存储配额" width="110">
        <template #default="{ row }">{{ bytesToGb(row.quotaStorage) }} GB</template>
      </el-table-column>
      <el-table-column label="状态" width="88">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'" size="small" effect="plain">
            {{ row.status === 1 ? '正常' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="170" />
      <el-table-column label="操作" width="168" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openQuota(row)">调配额</el-button>
          <el-button link type="warning" size="small" :icon="Refresh" @click="onResetUsage(row)">
            重置用量
          </el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-pagination
      v-if="total > query.pageSize"
      v-model:current-page="query.pageNum"
      :page-size="query.pageSize"
      :total="total"
      layout="prev, pager, next"
      class="pager"
      @current-change="fetchList"
    />

    <el-dialog v-model="quotaVisible" :title="`调整配额 · ${editing?.name ?? ''}`" width="420px">
      <el-form label-position="top">
        <el-form-item label="Token 配额（每月）">
          <el-input-number v-model="quotaForm.quotaToken" :min="1" :step="100000" controls-position="right" class="full" />
        </el-form-item>
        <el-form-item label="存储配额（GB）">
          <el-input-number v-model="quotaForm.storageGb" :min="0.1" :step="1" :precision="2" controls-position="right" class="full" />
        </el-form-item>
        <p class="hint">修改后立即生效；已用 Token 不受影响，可另行重置。</p>
      </el-form>
      <template #footer>
        <el-button @click="quotaVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="onSaveQuota">保存</el-button>
      </template>
    </el-dialog>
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
  margin-bottom: 12px;
}
.search-input {
  width: 260px;
}
.toolbar-count {
  color: var(--wb-text-muted);
  font-size: 13px;
}
.quota-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  font-size: 13px;
}
.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
.full {
  width: 100%;
}
.hint {
  margin: 0;
  color: var(--wb-text-muted);
  font-size: 12px;
}
</style>
