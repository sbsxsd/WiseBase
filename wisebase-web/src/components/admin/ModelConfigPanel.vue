<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import {
  createModel,
  deleteModel,
  listModels,
  toggleModelStatus,
  updateModel
} from '@/api/admin'
import type { ModelConfig } from '@/api/admin'

/**
 * 模型配置：主备降级顺序（priority 升序）、API Key 加密存储、启停与增删改。
 * 保存后 chat/kb 运行时最多 30 秒感知变更（服务端缓存 TTL）。
 */
const loading = ref(false)
const list = ref<ModelConfig[]>([])

const dialogVisible = ref(false)
const saving = ref(false)
const editing = ref<ModelConfig | null>(null)
const form = reactive({
  modelName: '',
  provider: 'DEEPSEEK',
  priority: 1,
  baseUrl: '',
  apiKey: '',
  maxTokens: 4096,
  status: 1
})

const PROVIDERS = ['DEEPSEEK', 'GLM', 'QWEN', 'SILICONFLOW', 'OPENAI']

async function fetchList() {
  loading.value = true
  try {
    const body = await listModels()
    list.value = body.data
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editing.value = null
  form.modelName = ''
  form.provider = 'DEEPSEEK'
  form.priority = list.value.length + 1
  form.baseUrl = ''
  form.apiKey = ''
  form.maxTokens = 4096
  form.status = 1
  dialogVisible.value = true
}

function openEdit(row: ModelConfig) {
  editing.value = row
  form.modelName = row.modelName
  form.provider = row.provider
  form.priority = row.priority
  form.baseUrl = row.baseUrl
  form.apiKey = ''
  form.maxTokens = row.maxTokens
  form.status = row.status
  dialogVisible.value = true
}

async function onSave() {
  if (!form.modelName.trim() || !form.provider.trim() || !form.baseUrl.trim()) {
    ElMessage.warning('请填写模型名称、供应商与 API 地址')
    return
  }
  if (!editing.value && !form.apiKey.trim()) {
    ElMessage.warning('新增模型必须填写 API Key')
    return
  }
  saving.value = true
  try {
    const payload = {
      modelName: form.modelName.trim(),
      provider: form.provider.trim().toUpperCase(),
      priority: form.priority,
      baseUrl: form.baseUrl.trim(),
      apiKey: form.apiKey.trim() || undefined,
      maxTokens: form.maxTokens,
      status: form.status
    }
    if (editing.value) {
      await updateModel(editing.value.id, payload)
      ElMessage.success('已保存')
    } else {
      await createModel(payload)
      ElMessage.success('已新增')
    }
    dialogVisible.value = false
    fetchList()
  } finally {
    saving.value = false
  }
}

async function onToggle(row: ModelConfig, enabled: boolean) {
  await toggleModelStatus(row.id, enabled ? 1 : 0)
  ElMessage.success(enabled ? '已启用' : '已停用')
  fetchList()
}

async function onDelete(row: ModelConfig) {
  const ok = await ElMessageBox.confirm(
    `确定删除模型配置「${row.provider} / ${row.modelName}」？`,
    '删除确认',
    { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return
  await deleteModel(row.id)
  ElMessage.success('已删除')
  fetchList()
}

onMounted(fetchList)
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <p class="hint">
        priority 越小越优先；chat / kb 的对话、向量化与精排会在 30 秒内自动切换到最新配置，无需重启。
      </p>
      <el-button type="primary" :icon="Plus" @click="openCreate">新增模型</el-button>
    </div>

    <el-table v-loading="loading" :data="list" stripe>
      <el-table-column prop="priority" label="优先级" width="80" />
      <el-table-column prop="provider" label="供应商" width="110">
        <template #default="{ row }">
          <el-tag size="small" effect="plain">{{ row.provider }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column prop="modelName" label="模型名称" min-width="190" show-overflow-tooltip />
      <el-table-column prop="baseUrl" label="API 地址" min-width="230" show-overflow-tooltip />
      <el-table-column prop="maxTokens" label="最大输出" width="96" />
      <el-table-column label="API Key" width="100">
        <template #default="{ row }">
          <el-tag :type="row.apiKeyConfigured ? 'success' : 'info'" size="small" effect="plain">
            {{ row.apiKeyConfigured ? '已配置' : '未配置' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="启用" width="88">
        <template #default="{ row }">
          <el-switch :model-value="row.status === 1" @change="(v: boolean) => onToggle(row, v)" />
        </template>
      </el-table-column>
      <el-table-column prop="updateTime" label="更新时间" width="170" />
      <el-table-column label="操作" width="128" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" size="small" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" size="small" @click="onDelete(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" :title="editing ? '编辑模型配置' : '新增模型配置'" width="520px">
      <el-form label-position="top">
        <div class="form-row">
          <el-form-item label="供应商" required class="form-col">
            <el-select v-model="form.provider" filterable allow-create default-first-option class="full">
              <el-option v-for="p in PROVIDERS" :key="p" :label="p" :value="p" />
            </el-select>
          </el-form-item>
          <el-form-item label="优先级（越小越优先）" required class="form-col">
            <el-input-number v-model="form.priority" :min="1" :max="99" controls-position="right" class="full" />
          </el-form-item>
        </div>
        <el-form-item label="模型名称" required>
          <el-input v-model="form.modelName" placeholder="如 deepseek-ai/DeepSeek-V3" />
        </el-form-item>
        <el-form-item label="API 地址" required>
          <el-input v-model="form.baseUrl" placeholder="如 https://api.siliconflow.cn/v1" />
        </el-form-item>
        <el-form-item :label="editing ? 'API Key（留空表示不修改）' : 'API Key'">
          <el-input
            v-model="form.apiKey"
            type="password"
            show-password
            :placeholder="editing ? '留空保持原 Key' : 'sk-...'"
          />
        </el-form-item>
        <div class="form-row">
          <el-form-item label="最大输出 Token" class="form-col">
            <el-input-number v-model="form.maxTokens" :min="1" :step="256" controls-position="right" class="full" />
          </el-form-item>
          <el-form-item label="状态" class="form-col">
            <el-switch v-model="form.status" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="停用" />
          </el-form-item>
        </div>
        <p class="hint">API Key 使用 AES-GCM 加密存储，任何接口都不会回显明文。</p>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="onSave">保存</el-button>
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
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 12px;
}
.hint {
  margin: 0;
  color: var(--wb-text-muted);
  font-size: 12px;
}
.form-row {
  display: flex;
  gap: 16px;
}
.form-col {
  flex: 1;
}
.full {
  width: 100%;
}
</style>
