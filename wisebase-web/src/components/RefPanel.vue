<script setup lang="ts">
import { ref, watch } from 'vue'
import type { ChatRef } from '@/api/chat'

/**
 * 引用溯源折叠面板：
 * - 列出 refs（文档名 / 段号 / RRF 分数 / 切片原文）
 * - highlightRef 由父组件控制：回答中 [n] 被点击时定位到第 n 条并高亮
 * - refs 到达后（SSE refs 事件）先于回答渲染，即「先看到依据再看生成」
 */
const props = defineProps<{ refs: ChatRef[]; highlightRef?: number | null }>()

const activeNames = ref<number[]>([])
const itemRefs = ref<Record<number, HTMLElement | null>>({})

watch(
  () => props.highlightRef,
  async (idx) => {
    if (!idx) return
    activeNames.value = [idx]
    // 等折叠面板展开后滚动
    await new Promise((r) => setTimeout(r, 120))
    itemRefs.value[idx]?.scrollIntoView({ behavior: 'smooth', block: 'nearest' })
    // 高亮 2s 后自动清除
    setTimeout(() => {
      if (props.highlightRef === idx) {
        // 通过父组件置空：这里用事件通知
        emit('highlightDone')
      }
    }, 2000)
  }
)

const emit = defineEmits<{ highlightDone: [] }>()

function fmtScore(score: number) {
  return score.toFixed(4)
}
</script>

<template>
  <div v-if="refs && refs.length" class="ref-panel">
    <el-collapse v-model="activeNames" class="ref-collapse">
      <el-collapse-item
        v-for="(r, i) in refs"
        :key="r.chunkId"
        :name="i + 1"
      >
        <template #title>
          <span class="ref-title" :class="{ active: highlightRef === i + 1 }" :ref="(el) => (itemRefs[i + 1] = el as HTMLElement)">
            <b class="ref-no">[{{ i + 1 }}]</b>
            {{ r.docName }} · 第 {{ r.seq + 1 }} 段
            <el-tag size="small" type="info" class="ref-score">score {{ fmtScore(r.score) }}</el-tag>
          </span>
        </template>
        <pre class="ref-content" :class="{ active: highlightRef === i + 1 }">{{ r.content }}</pre>
      </el-collapse-item>
    </el-collapse>
  </div>
</template>

<style scoped>
.ref-panel {
  margin-top: 10px;
}
.ref-collapse {
  border: none;
}
.ref-collapse :deep(.el-collapse-item__header) {
  height: 32px;
  font-size: 13px;
  background: var(--el-fill-color-lighter);
  border-radius: 6px;
  padding: 0 10px;
}
.ref-collapse :deep(.el-collapse-item__wrap) {
  border: none;
}
.ref-title {
  font-size: 13px;
  color: var(--el-text-color-regular);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ref-title.active {
  color: var(--el-color-primary);
}
.ref-no {
  color: var(--el-color-primary);
  margin-right: 6px;
}
.ref-score {
  margin-left: 8px;
}
.ref-content {
  margin: 6px 0 0;
  padding: 10px;
  background: var(--el-fill-color-lighter);
  border-radius: 6px;
  font-size: 13px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-all;
  font-family: inherit;
  max-height: 200px;
  overflow: auto;
}
.ref-content.active {
  outline: 2px solid var(--el-color-primary-light-5);
  background: var(--el-color-primary-light-9);
}
</style>
