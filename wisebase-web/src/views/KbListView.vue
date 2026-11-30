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
    <div class="page-head">
      <div>
        <h2 class="page-title">知识库</h2>
        <p class="page-sub">管理文档资产，为智能问答与讲解生成提供可靠依据</p>
      </div>
      <el-button type="primary" :icon="Plus" @click="createVisible = true">新建知识库</el-button>
    </div>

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
      <span class="toolbar-count">共 {{ total }} 个知识库</span>
    </div>

    <div v-loading="loading" class="kb-grid-wrap">
      <el-empty v-if="!loading && list.length === 0" description="还没有知识库，点击右上角新建" />
      <el-row v-else :gutter="16">
        <el-col v-for="kb in list" :key="kb.id" :xs="24" :sm="12" :md="8" :lg="6">
          <el-card class="kb-card" shadow="hover" @click="router.push(`/kbs/${kb.id}`)">
            <div class="kb-card-head">
              <span class="kb-icon">{{ (kb.name || 'K').slice(0, 1).toUpperCase() }}</span>
              <span class="kb-name" :title="kb.name">{{ kb.name }}</span>
            </div>
            <div class="kb-desc">{{ kb.description || '暂无描述' }}</div>
            <div class="kb-meta">
              <el-tag size="small" type="info" effect="plain">{{ kb.docCount }} 篇文档</el-tag>
              <el-tag size="small" effect="plain">{{ kb.sliceStrategy }}</el-tag>
              <el-tag v-if="kb.visibility === 'TENANT'" size="small" type="warning" effect="plain">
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
  padding: 24px 20px 32px;
}
.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
  margin-bottom: 16px;
}
.page-title {
  margin: 0;
  font-size: 22px;
  font-weight: 650;
  color: var(--wb-text);
}
.page-sub {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--wb-text-muted);
}
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 16px;
  padding: 10px 14px;
  background: var(--wb-surface);
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius);
  box-shadow: var(--wb-shadow-xs);
}
.search-input {
  max-width: 320px;
}
.toolbar-count {
  font-size: 12.5px;
  color: var(--wb-text-muted);
  white-space: nowrap;
}
.kb-grid-wrap {
  min-height: 120px;
}
.kb-card {
  position: relative;
  margin-bottom: 16px;
  padding-top: 4px;
  cursor: pointer;
  overflow: hidden;
  border-radius: var(--wb-radius-lg);
}
.kb-card::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  height: 3px;
  background: var(--wb-gradient);
  opacity: 0;
  transition: opacity 0.2s ease;
}
.kb-card:hover {
  transform: translateY(-2px);
}
.kb-card:hover::before {
  opacity: 1;
}
.kb-card-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 8px;
}
.kb-icon {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  background: var(--wb-primary-soft);
  color: var(--wb-primary);
  font-size: 14px;
  font-weight: 700;
}
.kb-name {
  font-size: 15px;
  font-weight: 600;
  color: var(--wb-text);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.kb-desc {
  color: var(--wb-text-muted);
  font-size: 13px;
  line-height: 1.6;
  height: 42px;
  overflow: hidden;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  margin-bottom: 10px;
}
.kb-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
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
