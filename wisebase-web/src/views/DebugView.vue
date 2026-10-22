<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import { listKb, search } from '@/api/kb'
import type { KnowledgeBase, SearchHit } from '@/api/kb'

/**
 * 检索调试页 —— 面试演示杀手锏：
 * 输入 query 直调 kb 服务 /api/search（与问答链路完全同一检索实现），
 * 展示 RRF 融合分数的相对强度（归一化进度条）与命中切片原文，
 * W6 检索调优（语义切片/Rerank/Query改写）时用此页做前后对比。
 */
const kbs = ref<KnowledgeBase[]>([])
const kbId = ref<number | null>(null)
const query = ref('')
const topK = ref(5)
const loading = ref(false)
const hits = ref<SearchHit[]>([])
const searched = ref(false)

const maxScore = ref(0)

async function loadKbs() {
  const body = await listKb({ pageNum: 1, pageSize: 100 })
  kbs.value = body.data
  if (kbs.value.length) kbId.value = kbs.value[0].id
}

async function onSearch() {
  if (!kbId.value) {
    ElMessage.warning('请先选择知识库')
    return
  }
  const q = query.value.trim()
  if (!q) {
    ElMessage.warning('请输入检索内容')
    return
  }
  loading.value = true
  searched.value = true
  try {
    const body = await search(kbId.value, q, topK.value)
    hits.value = body.data
    maxScore.value = Math.max(...body.data.map((h) => h.score ?? 0), 0.000001)
  } finally {
    loading.value = false
  }
}

function barWidth(score?: number) {
  if (!score) return 0
  return Math.max(4, Math.round((score / maxScore.value) * 100))
}

onMounted(loadKbs)
</script>

<template>
  <div class="debug-page">
    <el-card shadow="never" class="query-card">
      <div class="query-row">
        <el-select v-model="kbId" placeholder="选择知识库" class="kb-select">
          <el-option v-for="kb in kbs" :key="kb.id" :label="kb.name" :value="kb.id" />
        </el-select>
        <el-input
          v-model="query"
          placeholder="输入检索内容，观察混合检索的排序结果"
          clearable
          class="query-input"
          @keyup.enter="onSearch"
        />
        <el-input-number v-model="topK" :min="1" :max="20" label="TopK" controls-position="right" style="width: 110px" />
        <el-button type="primary" :icon="Search" :loading="loading" @click="onSearch">检索</el-button>
      </div>
      <div class="hint">混合检索：Milvus 向量召回 + ES BM25 召回 → RRF（k=60）融合排序；分数为相对排名值，仅用于对比</div>
    </el-card>

    <el-empty v-if="!loading && searched && hits.length === 0" description="无命中结果" />

    <el-card v-for="(h, i) in hits" :key="h.chunkId" shadow="hover" class="hit-card" v-loading="loading">
      <div class="hit-head">
        <span class="rank">#{{ i + 1 }}</span>
        <span class="doc-name">{{ h.docName }} · 第 {{ h.seq + 1 }} 段</span>
        <span class="score">RRF {{ (h.score ?? 0).toFixed(4) }}</span>
      </div>
      <el-progress
        :percentage="barWidth(h.score)"
        :stroke-width="6"
        :show-text="false"
        color="#409eff"
        class="score-bar"
      />
      <pre class="hit-content">{{ h.content }}</pre>
    </el-card>
  </div>
</template>

<style scoped>
.debug-page {
  max-width: 900px;
  margin: 0 auto;
  padding: 20px;
}
.query-card {
  margin-bottom: 16px;
}
.query-row {
  display: flex;
  gap: 12px;
  align-items: center;
}
.kb-select {
  width: 220px;
  flex: none;
}
.query-input {
  flex: 1;
}
.hint {
  margin-top: 10px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.hit-card {
  margin-bottom: 12px;
}
.hit-head {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-bottom: 8px;
}
.rank {
  font-weight: 700;
  color: var(--el-color-primary);
}
.doc-name {
  font-size: 14px;
}
.score {
  margin-left: auto;
  font-family: Consolas, monospace;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}
.score-bar {
  margin-bottom: 10px;
}
.hit-content {
  margin: 0;
  padding: 10px;
  background: var(--el-fill-color-lighter);
  border-radius: 6px;
  font-size: 13px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-all;
  font-family: inherit;
}
</style>
