<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { renderMarkdown, MARKDOWN_THROTTLE_MS } from '@/utils/markdown'
import type { ChatMsg } from '@/api/chat'

/**
 * 消息气泡：
 * - USER 右侧蓝底；ASSISTANT 左侧白底
 * - ASSISTANT 内容经 markdown-it 渲染；流式期间按 300ms 节流重绘（打字机）
 * - 回答中的 [1] 标号是 <sup class="ref-tag"> 元素，点击通过事件委托
 *   上抛 locate 事件给父组件滚动定位引用面板
 * - 引用列表与点赞点踩由父组件通过插槽/事件组装（RefPanel/FeedbackBar）
 */
const props = defineProps<{ msg: ChatMsg }>()
const emit = defineEmits<{
  locate: [refIndex: number]
  feedback: [value: 1 | -1]
}>()

// 节流渲染：流式期间每 300ms 才重绘一次 markdown
const renderedHtml = ref('')
let throttleTimer: ReturnType<typeof setTimeout> | null = null
let pendingContent = ''

function flushRender() {
  throttleTimer = null
  renderedHtml.value = renderMarkdown(pendingContent, props.msg.refs?.length ?? 0)
}

watch(
  () => props.msg.content,
  (val) => {
    if (!props.msg.streaming) {
      // 非流式（历史消息/最终态）直接渲染
      if (throttleTimer) {
        clearTimeout(throttleTimer)
        throttleTimer = null
      }
      renderedHtml.value = renderMarkdown(val, props.msg.refs?.length ?? 0)
      return
    }
    pendingContent = val
    if (!throttleTimer) {
      throttleTimer = setTimeout(flushRender, MARKDOWN_THROTTLE_MS)
    }
  },
  { immediate: true }
)

const isUser = computed(() => props.msg.role === 'USER')

function onContentClick(e: MouseEvent) {
  const target = e.target as HTMLElement
  const refTag = target.closest('.ref-tag') as HTMLElement | null
  if (refTag) {
    emit('locate', Number(refTag.dataset.ref))
  }
}
</script>

<template>
  <div class="msg-row" :class="{ user: isUser }">
    <div class="avatar" :class="{ user: isUser }">{{ isUser ? '我' : 'AI' }}</div>
    <div class="bubble" :class="{ user: isUser }">
      <template v-if="isUser">
        <span class="user-text">{{ msg.content }}</span>
      </template>
      <template v-else>
        <div v-if="msg.content" class="md-body" @click="onContentClick" v-html="renderedHtml" />
        <div v-else-if="msg.streaming" class="typing">
          <span class="dot" /><span class="dot" /><span class="dot" />
        </div>
        <slot name="refs" />
        <slot name="footer" />
      </template>
    </div>
  </div>
</template>

<style scoped>
.msg-row {
  display: flex;
  gap: 10px;
  margin-bottom: 16px;
}
.msg-row.user {
  flex-direction: row-reverse;
}
.avatar {
  flex: none;
  width: 34px;
  height: 34px;
  border-radius: 50%;
  background: var(--el-color-primary);
  color: #fff;
  font-size: 13px;
  display: flex;
  align-items: center;
  justify-content: center;
}
.avatar.user {
  background: #67c23a;
}
.bubble {
  max-width: 78%;
  background: #fff;
  border-radius: 8px;
  padding: 10px 14px;
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.06);
  overflow-wrap: break-word;
}
.bubble.user {
  background: var(--el-color-primary-light-8);
}
.user-text {
  white-space: pre-wrap;
}
.typing {
  display: flex;
  gap: 4px;
  padding: 4px 0;
}
.dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--el-text-color-secondary);
  animation: blink 1.2s infinite ease-in-out;
}
.dot:nth-child(2) {
  animation-delay: 0.2s;
}
.dot:nth-child(3) {
  animation-delay: 0.4s;
}
@keyframes blink {
  0%, 80%, 100% { opacity: 0.25; }
  40% { opacity: 1; }
}

/* markdown 内容样式 */
.md-body :deep(p) {
  margin: 0 0 8px;
  line-height: 1.75;
}
.md-body :deep(p:last-child) {
  margin-bottom: 0;
}
.md-body :deep(pre.hljs) {
  background: #f6f8fa;
  border-radius: 6px;
  padding: 10px;
  overflow: auto;
  font-size: 13px;
}
.md-body :deep(code) {
  font-family: Consolas, Monaco, 'Courier New', monospace;
}
.md-body :deep(ul),
.md-body :deep(ol) {
  margin: 0 0 8px;
  padding-left: 22px;
}
.md-body :deep(table) {
  border-collapse: collapse;
  margin-bottom: 8px;
}
.md-body :deep(th),
.md-body :deep(td) {
  border: 1px solid var(--el-border-color-light);
  padding: 4px 10px;
}
.md-body :deep(.ref-tag) {
  color: var(--el-color-primary);
  cursor: pointer;
  font-weight: 600;
  margin: 0 1px;
}
.md-body :deep(.ref-tag:hover) {
  text-decoration: underline;
}
</style>
