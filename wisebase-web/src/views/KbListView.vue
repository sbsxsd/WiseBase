<script setup lang="ts">
import { onActivated, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Search } from '@element-plus/icons-vue'
import { createKb, deleteKb, listKb } from '@/api/kb'
import type { KnowledgeBase } from '@/api/kb'

/**
 * 知识库列表：分页 + 关键词搜索 + 新建 + 删除。
 * 点卡片进入详情页（文档管理与上传入口）。
 */
const router = useRouter()

const loading = ref(false)
const list = ref<KnowledgeBase[]>([])
const total = ref(0)
const query = reactive({ pageNum: 1, pageSize: 12, keyword: '' })

const createVisible = ref(false)
const creating = ref(false)
const createForm = reactive<{ name: string; description: string; visibility: 'PRIVATE' | 'TENANT' }>({
  name: '',
  description: '',
  visibility: 'PRIVATE'
})

async function fetchList() {
  loading.value = true
  try {
    const body = await listKb(query)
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

async function onCreate() {
  if (!createForm.name.trim()) {
    ElMessage.warning('请输入知识库名称')
    return
  }
  creating.value = true
  try {
    await createKb({
      name: createForm.name.trim(),
      description: createForm.description.trim() || undefined,
      visibility: createForm.visibility
    })
    ElMessage.success('创建成功')
    createVisible.value = false
    createForm.name = ''
    createForm.description = ''
    createForm.visibility = 'PRIVATE'
    fetchList()
  } finally {
    creating.value = false
  }
}

async function onDelete(kb: KnowledgeBase) {
  const ok = await ElMessageBox.confirm(
    `确定删除知识库「${kb.name}」？其下文档、切片与向量/全文索引将一并清理。`,
    '删除确认',
    { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return
  await deleteKb(kb.id)
  ElMessage.success('已删除')
  fetchList()
}

onMounted(fetchList)
onActivated(fetchList)
</script>

<template>
  <div class="kb-list-page">
    <div class="toolbar">
      <el-input
        v-model="query.keyword"
        placeholder="搜索名称/描述"
        clearable
        class="search-input"
        :prefix-icon="Search"
        @keyup.enter="search"
        @clear="search"
      />
      <el-button type="primary" :icon="Plus" @click="createVisible = true">新建知识库</el-button>
    </div>

    <div v-loading="loading">
      <el-empty v-if="!loading && list.length === 0" description="还没有知识库，点击右上角新建" />
      <el-row :gutter="16">
        <el-col v-for="kb in list" :key="kb.id" :xs="12" :sm="8" :md="6" :lg="6">
          <el-card class="kb-card" shadow="hover" @click="router.push(`/kbs/${kb.id}`)">
            <div class="kb-name">{{ kb.name }}</div>
            <div class="kb-desc">{{ kb.description || '暂无描述' }}</div>
            <div class="kb-meta">
              <el-tag size="small" type="info">{{ kb.docCount }} 篇文档</el-tag>
              <el-tag size="small">{{ kb.sliceStrategy }}</el-tag>
              <el-tag v-if="kb.visibility === 'TENANT'" size="small" type="warning">
                {{ kb.manageable ? '租户共享' : '他人共享·只读' }}
              </el-tag>
              <span v-if="kb.manageable" class="del-wrap" @click.stop>
                <el-button link type="danger" size="small" class="del-btn" @click="onDelete(kb)">删除</el-button>
              </span>
            </div>
          </el-card>
        </el-col>
      </el-row>
    </div>

    <el-pagination
      v-if="total > query.pageSize"
      v-model:current-page="query.pageNum"
      :page-size="query.pageSize"
      :total="total"
      layout="prev, pager, next"
      class="pager"
      @current-change="fetchList"
    />

    <el-dialog v-model="createVisible" title="新建知识库" width="460px">
      <el-form label-position="top" @submit.prevent="onCreate">
        <el-form-item label="名称" required>
          <el-input v-model="createForm.name" maxlength="64" placeholder="知识库名称（租户内唯一）" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="createForm.description" type="textarea" :rows="3" maxlength="512" placeholder="一句话描述用途（可选）" />
        </el-form-item>
        <el-form-item label="可见性">
          <el-radio-group v-model="createForm.visibility">
            <el-radio value="PRIVATE">仅自己可见</el-radio>
            <el-radio value="TENANT">租户内共享（他人只读）</el-radio>
          </el-radio-group>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="onCreate">创建</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.kb-list-page {
  max-width: 1200px;
  margin: 0 auto;
  padding: 20px;
}
.toolbar {
  display: flex;
  justify-content: space-between;
  margin-bottom: 16px;
  gap: 12px;
}
.search-input {
  max-width: 320px;
}
.kb-card {
  margin-bottom: 16px;
  cursor: pointer;
}
.kb-name {
  font-weight: 600;
  margin-bottom: 6px;
}
.kb-desc {
  color: var(--el-text-color-secondary);
  font-size: 13px;
  height: 38px;
  overflow: hidden;
  margin-bottom: 8px;
}
.kb-meta {
  display: flex;
  align-items: center;
  gap: 8px;
}
.del-wrap {
  margin-left: auto;
}
.del-btn {
  padding: 0;
}
.pager {
  justify-content: center;
  margin-top: 8px;
}
</style>
