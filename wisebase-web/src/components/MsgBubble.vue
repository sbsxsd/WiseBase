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
  gap: 12px;
  margin-bottom: 18px;
}
.msg-row.user {
  flex-direction: row-reverse;
}
.avatar {
  flex: none;
  width: 36px;
  height: 36px;
  border-radius: 12px;
  background: var(--wb-gradient);
  color: #fff;
  font-size: 12px;
  font-weight: 600;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 4px 10px rgba(74, 108, 247, 0.25);
}
.avatar.user {
  background: linear-gradient(135deg, #35c07a 0%, #1f9d63 100%);
  box-shadow: 0 4px 10px rgba(31, 157, 99, 0.22);
}
.bubble {
  max-width: 78%;
  background: #fff;
  border: 1px solid var(--wb-border);
  border-radius: 4px 14px 14px 14px;
  padding: 12px 16px;
  box-shadow: var(--wb-shadow-xs);
  overflow-wrap: break-word;
}
.bubble.user {
  background: var(--wb-gradient);
  border-color: transparent;
  border-radius: 14px 4px 14px 14px;
  color: #fff;
  box-shadow: 0 6px 16px rgba(74, 108, 247, 0.22);
}
.user-text {
  white-space: pre-wrap;
  line-height: 1.7;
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
  background: var(--wb-text-muted);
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
  line-height: 1.78;
}
.md-body :deep(p:last-child) {
  margin-bottom: 0;
}
.md-body :deep(pre.hljs) {
  background: #f6f8fa;
  border: 1px solid var(--wb-border);
  border-radius: 8px;
  padding: 10px 12px;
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
