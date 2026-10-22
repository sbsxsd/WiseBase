<script setup lang="ts">
import { computed } from 'vue'
import { CircleCheck, CircleClose } from '@element-plus/icons-vue'

/**
 * 点赞点踩条：仅 ASSISTANT 且已落库（有 id）的消息可用；
 * feedback 是检索调优的 badcase 数据源（W6 排序优化）。
 */
const props = defineProps<{ messageId?: number; feedback?: number | null; disabled?: boolean }>()
const emit = defineEmits<{ feedback: [value: 1 | -1] }>()

const liked = computed(() => props.feedback === 1)
const disliked = computed(() => props.feedback === -1)
</script>

<template>
  <div v-if="messageId" class="feedback-bar">
    <el-tooltip content="回答有帮助" placement="top">
      <el-button
        link
        size="small"
        :type="liked ? 'success' : 'info'"
        :icon="CircleCheck"
        :disabled="disabled"
        @click="emit('feedback', 1)"
      >赞</el-button>
    </el-tooltip>
    <el-tooltip content="回答不准确" placement="top">
      <el-button
        link
        size="small"
        :type="disliked ? 'danger' : 'info'"
        :icon="CircleClose"
        :disabled="disabled"
        @click="emit('feedback', -1)"
      >踩</el-button>
    </el-tooltip>
  </div>
</template>

<style scoped>
.feedback-bar {
  margin-top: 8px;
  display: flex;
  gap: 8px;
}
</style>
