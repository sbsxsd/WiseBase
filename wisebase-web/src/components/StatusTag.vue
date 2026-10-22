<script setup lang="ts">
import { computed } from 'vue'
import type { DocStatus } from '@/api/kb'

/**
 * 文档处理状态 Tag：状态机五阶段用「进行中」色系，
 * 终态 COMPLETED 绿 / FAILED 红，一眼区分是否还在处理。
 */
const props = defineProps<{ status: DocStatus }>()

const map: Record<DocStatus, { type: 'info' | 'primary' | 'warning' | 'success' | 'danger'; label: string }> = {
  UPLOADED: { type: 'info', label: '待处理' },
  PARSING: { type: 'warning', label: '解析中' },
  SLICING: { type: 'warning', label: '切片中' },
  EMBEDDING: { type: 'warning', label: '向量化中' },
  INDEXING: { type: 'warning', label: '索引中' },
  COMPLETED: { type: 'success', label: '已完成' },
  FAILED: { type: 'danger', label: '失败' }
}

const current = computed(() => map[props.status] ?? { type: 'info' as const, label: props.status })
</script>

<template>
  <el-tag :type="current.type" effect="light" size="small">{{ current.label }}</el-tag>
</template>
