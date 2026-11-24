<script setup lang="ts">
import { computed } from 'vue'
import type { TeachCitation } from '@/api/teach'

/**
 * 引用悬浮卡：锚定正文中的 <sup class="cite" data-source-id>。
 * 定位使用视口坐标（fixed），并做左右边界收敛，避免贴边被裁切。
 * 悬浮卡自身 hover 时通过 enter/leave 事件让父组件延迟关闭，便于阅读长引用。
 */
const props = defineProps<{
  citation: TeachCitation | null
  visible: boolean
  /** 角标中心的视口坐标 */
  anchor: { x: number; y: number }
}>()

const emit = defineEmits<{ enter: []; leave: [] }>()

const CARD_WIDTH = 360
/** 卡片估算高度：用于决定上下方向，并在空间不足时垂直收敛 */
const CARD_ESTIMATED_HEIGHT = 320

/**
 * 三种定位：
 * - top：上方空间充足，向上弹出
 * - bottom：下方空间充足，向下弹出
 * - middle：上下都不够（窄视口），垂直居中于角标并收敛到视口内，隐藏箭头
 */
const geometry = computed(() => {
  const vh = typeof window === 'undefined' ? 800 : window.innerHeight
  const spaceAbove = props.anchor.y
  const spaceBelow = vh - props.anchor.y
  const half = CARD_WIDTH / 2
  const vw = typeof window === 'undefined' ? 1280 : window.innerWidth
  const x = Math.min(Math.max(props.anchor.x, half + 8), vw - half - 8)

  if (spaceAbove >= CARD_ESTIMATED_HEIGHT + 16) {
    return { cls: 'top', left: `${x}px`, top: `${props.anchor.y - 10}px`, transform: 'translate(-50%, -100%)' }
  }
  if (spaceBelow >= CARD_ESTIMATED_HEIGHT + 16) {
    return { cls: 'bottom', left: `${x}px`, top: `${props.anchor.y + 24}px`, transform: 'translate(-50%, 0)' }
  }
  const top = Math.min(
    Math.max(props.anchor.y - CARD_ESTIMATED_HEIGHT / 2, 8),
    Math.max(vh - CARD_ESTIMATED_HEIGHT - 8, 8)
  )
  return { cls: 'middle', left: `${x}px`, top: `${top}px`, transform: 'translate(-50%, 0)' }
})

const placement = computed(() => geometry.value.cls)

const style = computed(() => ({
  left: geometry.value.left,
  top: geometry.value.top,
  transform: geometry.value.transform
}))

const relevanceText = computed(() => {
  const r = props.citation?.relevance
  if (r === null || r === undefined) return null
  return `${Math.round(r * 100)}%`
})

const sourceTypeText = computed(() => {
  const t = props.citation?.sourceType
  if (!t) return '来源'
  return t === 'KB_CHUNK' ? '知识库切片' : t
})
</script>

<template>
  <Teleport to="body">
    <div
      v-if="visible && citation"
      class="cite-popover"
      :class="placement"
      :style="style"
      @mouseenter="emit('enter')"
      @mouseleave="emit('leave')"
    >
      <div class="pop-head">
        <span class="pop-badge">[S{{ citation.index }}]</span>
        <span class="pop-doc" :title="citation.docName || ''">{{ citation.docName || '未知文档' }}</span>
      </div>
      <div v-if="citation.locator" class="pop-locator">{{ citation.locator }}</div>
      <blockquote v-if="citation.quote" class="pop-quote">{{ citation.quote }}</blockquote>
      <div class="pop-meta">
        <el-tag size="small" type="info" effect="plain">{{ sourceTypeText }}</el-tag>
        <span v-if="relevanceText" class="meta-item">相关度 {{ relevanceText }}</span>
        <span v-if="citation.authorityLevel" class="meta-item">权威等级 L{{ citation.authorityLevel }}</span>
      </div>
      <div class="pop-arrow" />
    </div>
  </Teleport>
</template>

<style scoped>
.cite-popover {
  position: fixed;
  z-index: 3000;
  width: 360px;
  padding: 12px 14px;
  background: #fff;
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  box-shadow: 0 8px 24px rgba(15, 23, 42, 0.14);
  font-size: 13px;
  line-height: 1.6;
  color: var(--el-text-color-regular);
}
.pop-head {
  display: flex;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
}
.pop-badge {
  flex: none;
  color: var(--el-color-primary);
  font-weight: 600;
}
.pop-doc {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.pop-locator {
  margin-top: 2px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.pop-quote {
  margin: 8px 0 0;
  padding: 8px 10px;
  max-height: min(168px, 34vh);
  overflow: auto;
  background: var(--el-fill-color-lighter);
  border-left: 3px solid var(--el-color-primary-light-5);
  border-radius: 4px;
  font-size: 12.5px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}
.pop-meta {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 8px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.pop-arrow {
  position: absolute;
  left: 50%;
  bottom: -6px;
  width: 10px;
  height: 10px;
  background: #fff;
  border-right: 1px solid var(--el-border-color-light);
  border-bottom: 1px solid var(--el-border-color-light);
  transform: translateX(-50%) rotate(45deg);
}
/* 向下弹出时箭头朝上 */
.cite-popover.bottom .pop-arrow {
  top: -6px;
  bottom: auto;
  border-right: none;
  border-bottom: none;
  border-left: 1px solid var(--el-border-color-light);
  border-top: 1px solid var(--el-border-color-light);
}
/* 垂直收敛模式无固定指向，隐藏箭头 */
.cite-popover.middle .pop-arrow {
  display: none;
}
</style>
