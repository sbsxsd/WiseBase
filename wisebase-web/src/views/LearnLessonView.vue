<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getLesson, regenerateSection } from '@/api/teach'
import type { TeachCitation, TeachLesson, TeachSection } from '@/api/teach'
import CitationPopover from '@/components/CitationPopover.vue'
import TeachSourcePanel from '@/components/TeachSourcePanel.vue'

/**
 * 讲解文档阅读页：承载后端渲染好的 section.contentHtml，
 * 通过事件委托处理正文里的 <sup class="cite" data-source-id>：
 * - hover → 浮动引用卡（CitationPopover）
 * - click → 固定引用卡并高亮右侧来源面板条目
 * - 点击来源面板 → 滚动到首次引用该来源的章节并闪烁角标
 */
const route = useRoute()
const router = useRouter()
const lessonId = Number(route.params.id)

const lesson = ref<TeachLesson | null>(null)
const sections = ref<TeachSection[]>([])
const loading = ref(true)
const docEl = ref<HTMLElement | null>(null)

const activeSourceId = ref<number | null>(null)
const popoverCitation = ref<TeachCitation | null>(null)
const popoverVisible = ref(false)
const popoverAnchor = ref({ x: 0, y: 0 })
const popoverHovering = ref(false)
const pinned = ref(false)

let hoverTimer: number | undefined
let hideTimer: number | undefined
let pollTimer: number | undefined
// 卸载标记：卸载后在途请求返回时不得再次排期轮询（WEB-01 轮询复活泄漏）
let disposed = false

const POLL_MS = 5000
const PENDING_STATUS = new Set(['QUEUED', 'PLANNING', 'GENERATING', 'REVIEWING', 'RENDERING'])

const statusText = computed(() => {
  const map: Record<string, string> = {
    DRAFT: '草稿',
    QUEUED: '排队中',
    PLANNING: '规划中',
    OUTLINE_READY: '大纲待确认',
    CONFIRMED: '已确认',
    GENERATING: '生成中',
    REVIEWING: '质检中',
    RENDERING: '渲染中',
    DONE: '已完成',
    PARTIAL: '部分完成',
    FAILED: '生成失败',
    CANCELED: '已取消'
  }
  return lesson.value ? map[lesson.value.status] || lesson.value.status : ''
})

const needPoll = computed(() => {
  if (!lesson.value) return false
  if (PENDING_STATUS.has(lesson.value.status)) return true
  return sections.value.some((s) => s.status !== 'DONE' && s.status !== 'FAILED')
})

/** 生成正文之前的阶段：阅读页只做引导，不展示空章节 */
const PRE_GEN_STATUS = new Set(['DRAFT', 'PLANNING', 'OUTLINE_READY', 'CONFIRMED'])
const needOutline = computed(() => (lesson.value ? PRE_GEN_STATUS.has(lesson.value.status) : false))
const canRegenerate = computed(() =>
  lesson.value ? ['DONE', 'PARTIAL', 'FAILED'].includes(lesson.value.status) : false
)
const regeneratingSeq = ref<number | null>(null)

async function onRegenerate(seq: number, title: string) {
  const ok = await ElMessageBox.confirm(
    `确定重新生成「${title}」？将创建新版本并重新检索生成该章，其余章节保留。`,
    '单章重生成',
    { type: 'warning', confirmButtonText: '重新生成', cancelButtonText: '取消' }
  ).catch(() => false)
  if (!ok) return
  regeneratingSeq.value = seq
  try {
    const body = await regenerateSection(lessonId, seq)
    ElMessage.success('已提交单章重生成任务')
    router.push({
      path: `/learn/jobs/${body.data.jobId}`,
      query: { lessonId: String(lessonId), next: 'reader' }
    })
  } finally {
    regeneratingSeq.value = null
  }
}

async function load(showLoading = false) {
  if (disposed) return
  if (showLoading) loading.value = true
  try {
    const body = await getLesson(lessonId)
    if (disposed) return
    lesson.value = body.data
    sections.value = body.data.sections || []
  } finally {
    loading.value = false
  }
  schedulePoll()
}

function schedulePoll() {
  if (disposed) return
  if (pollTimer) {
    clearTimeout(pollTimer)
    pollTimer = undefined
  }
  if (!needPoll.value) return
  pollTimer = window.setTimeout(() => {
    load().catch(() => {})
  }, POLL_MS)
}

function scrollTo(seq: number) {
  document.getElementById(`sec-${seq}`)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

/** 从角标 DOM 反查所属章节的 CitationVO */
function resolveCitation(el: HTMLElement): { citation: TeachCitation; seq: number } | null {
  const sourceId = Number(el.dataset.sourceId)
  if (!sourceId) return null
  const block = el.closest('[data-seq]') as HTMLElement | null
  const seq = Number(block?.dataset.seq)
  const section = sections.value.find((s) => s.seq === seq)
  const citation = section?.citations?.find((c) => c.sourceId === sourceId)
  return citation ? { citation, seq } : null
}

function openPopover(citation: TeachCitation, el: HTMLElement) {
  const rect = el.getBoundingClientRect()
  popoverAnchor.value = { x: rect.left + rect.width / 2, y: rect.top }
  popoverCitation.value = citation
  popoverVisible.value = true
  activeSourceId.value = citation.sourceId
}

function closePopover() {
  pinned.value = false
  popoverHovering.value = false
  popoverVisible.value = false
  activeSourceId.value = null
}

function scheduleHide() {
  if (hideTimer) clearTimeout(hideTimer)
  hideTimer = window.setTimeout(() => {
    if (!pinned.value && !popoverHovering.value) {
      popoverVisible.value = false
    }
  }, 220)
}

function onArticleClick(e: MouseEvent) {
  const el = (e.target as HTMLElement).closest('sup.cite') as HTMLElement | null
  if (!el) return
  e.preventDefault()
  const hit = resolveCitation(el)
  if (!hit) return
  pinned.value = true
  openPopover(hit.citation, el)
}

function onArticleMouseOver(e: MouseEvent) {
  const el = (e.target as HTMLElement).closest('sup.cite') as HTMLElement | null
  if (!el) return
  if (hideTimer) clearTimeout(hideTimer)
  if (hoverTimer) clearTimeout(hoverTimer)
  hoverTimer = window.setTimeout(() => {
    const hit = resolveCitation(el)
    if (hit) openPopover(hit.citation, el)
  }, 120)
}

function onArticleMouseOut(e: MouseEvent) {
  const el = (e.target as HTMLElement).closest('sup.cite')
  if (!el) return
  if (hoverTimer) clearTimeout(hoverTimer)
  if (!pinned.value) scheduleHide()
}

function onPopoverEnter() {
  popoverHovering.value = true
  if (hideTimer) clearTimeout(hideTimer)
}

function onPopoverLeave() {
  popoverHovering.value = false
  if (!pinned.value) scheduleHide()
}

/** 来源面板点击：定位到首次引用该来源的章节，并闪烁所有同源角标 */
function onLocateSource(sourceId: number) {
  const section = sections.value.find((s) => (s.citations || []).some((c) => c.sourceId === sourceId))
  if (!section) return
  activeSourceId.value = sourceId
  popoverVisible.value = false
  pinned.value = false
  scrollTo(section.seq)
  nextTick(() => {
    const nodes = docEl.value?.querySelectorAll<HTMLElement>(`sup.cite[data-source-id="${sourceId}"]`)
    nodes?.forEach((node) => {
      node.classList.add('cite-flash')
      window.setTimeout(() => node.classList.remove('cite-flash'), 1600)
    })
  })
}

function onGlobalClick(e: MouseEvent) {
  const target = e.target as HTMLElement
  if (target.closest('sup.cite') || target.closest('.cite-popover') || target.closest('.source-panel')) {
    return
  }
  if (popoverVisible.value) closePopover()
}

function onKeydown(e: KeyboardEvent) {
  if (e.key === 'Escape') closePopover()
}

onMounted(async () => {
  document.addEventListener('click', onGlobalClick)
  document.addEventListener('keydown', onKeydown)
  await load(true)
})

onBeforeUnmount(() => {
  disposed = true
  document.removeEventListener('click', onGlobalClick)
  document.removeEventListener('keydown', onKeydown)
  if (hoverTimer) clearTimeout(hoverTimer)
  if (hideTimer) clearTimeout(hideTimer)
  if (pollTimer) clearTimeout(pollTimer)
})
</script>

<template>
  <div class="learn-page">
    <aside class="left-pane">
      <div class="toc-card">
        <div class="toc-title">目录</div>
        <ul class="toc-list">
          <li
            v-for="s in sections"
            :key="s.id"
            class="toc-item"
            :class="{ pending: s.status !== 'DONE' }"
            @click="scrollTo(s.seq)"
          >
            <span class="toc-seq">{{ s.seq + 1 }}</span>
            <span class="toc-text">{{ s.title }}</span>
          </li>
        </ul>
        <div v-if="!sections.length" class="toc-empty">暂无章节</div>
      </div>
    </aside>

    <main class="doc-pane">
      <div v-loading="loading" class="lesson-card">
        <div class="lesson-head">
          <h1 class="lesson-title">{{ lesson?.title || '讲解文档' }}</h1>
          <div class="lesson-meta">
            <el-tag size="small" :type="lesson?.status === 'DONE' ? 'success' : 'warning'" effect="plain">
              {{ statusText }}
            </el-tag>
            <span v-if="lesson" class="meta-item">{{ lesson.doneSectionCount }}/{{ lesson.sectionCount }} 章</span>
            <span v-if="lesson" class="meta-item">来源 {{ lesson.sourceCount }}</span>
            <span v-if="lesson" class="meta-item">引用 {{ lesson.citationCount }}</span>
          </div>
          <p v-if="lesson?.subtitle" class="lesson-subtitle">{{ lesson.subtitle }}</p>
          <p v-if="lesson?.summary" class="lesson-summary">{{ lesson.summary }}</p>
        </div>

        <el-alert
          v-if="lesson && needOutline"
          class="progress-alert"
          type="warning"
          :closable="false"
          show-icon
          title="讲解文档尚未生成正文"
        >
          <template #default>
            <div class="pre-gen">
              <span>请先完成大纲确认并启动生成。</span>
              <el-button size="small" type="primary" @click="router.push(`/learn/lessons/${lessonId}/outline`)">
                前往大纲页
              </el-button>
            </div>
          </template>
        </el-alert>
        <el-alert
          v-else-if="lesson && lesson.status === 'PARTIAL'"
          class="progress-alert"
          type="warning"
          :closable="false"
          show-icon
          title="部分章节生成失败，可在对应章节点击「重新生成本章」"
        />
        <el-alert
          v-else-if="lesson && lesson.status === 'FAILED'"
          class="progress-alert"
          type="error"
          :closable="false"
          show-icon
          title="文档生成失败"
        >
          <template #default>
            <div class="pre-gen">
              <span>可对失败章节单独重试，或前往大纲页重新生成。</span>
              <el-button size="small" type="primary" @click="router.push(`/learn/lessons/${lessonId}/outline`)">
                前往大纲页
              </el-button>
            </div>
          </template>
        </el-alert>
        <el-alert
          v-else-if="lesson && lesson.status !== 'DONE'"
          class="progress-alert"
          type="info"
          :closable="false"
          show-icon
          title="文档仍在生成，页面会自动刷新最新章节"
        />

        <article
          ref="docEl"
          class="doc-body"
          @click="onArticleClick"
          @mouseover="onArticleMouseOver"
          @mouseout="onArticleMouseOut"
        >
          <section
            v-for="s in sections"
            :id="`sec-${s.seq}`"
            :key="s.id"
            :data-seq="s.seq"
            class="section-block"
          >
            <div class="section-head">
              <h2 class="section-title">{{ s.title }}</h2>
              <el-button
                v-if="canRegenerate"
                link
                type="warning"
                size="small"
                :loading="regeneratingSeq === s.seq"
                @click="onRegenerate(s.seq, s.title)"
              >
                重新生成本章
              </el-button>
            </div>
            <div v-if="s.status === 'DONE'" class="md-content" v-html="s.contentHtml" />
            <div v-else class="section-pending">
              {{ s.status === 'FAILED' ? `本章生成失败：${s.error || '未知错误'}` : '本章生成中…' }}
            </div>
          </section>

          <el-empty v-if="!loading && !sections.length" description="暂无章节内容" />
        </article>

        <div v-if="lesson" class="lesson-footer">本内容由 AI 生成，仅供学习参考，请以官方文档为准。</div>
      </div>
    </main>

    <aside class="right-pane">
      <TeachSourcePanel
        :sections="sections"
        :active-source-id="activeSourceId"
        @locate="onLocateSource"
      />
    </aside>

    <CitationPopover
      :citation="popoverCitation"
      :visible="popoverVisible"
      :anchor="popoverAnchor"
      @enter="onPopoverEnter"
      @leave="onPopoverLeave"
    />
  </div>
</template>

<style scoped>
.learn-page {
  display: grid;
  grid-template-columns: 220px minmax(0, 1fr) 340px;
  gap: 20px;
  align-items: start;
  max-width: 1560px;
  margin: 0 auto;
  padding: 20px;
}
.left-pane,
.right-pane {
  position: sticky;
  top: 16px;
  max-height: calc(100vh - 96px);
  overflow: auto;
}
.toc-card {
  background: #fff;
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  padding: 12px;
}
.toc-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  padding-bottom: 8px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.toc-list {
  list-style: none;
  margin: 8px 0 0;
  padding: 0;
}
.toc-item {
  display: flex;
  gap: 6px;
  padding: 6px 8px;
  border-radius: 6px;
  font-size: 13px;
  line-height: 1.5;
  color: var(--el-text-color-regular);
  cursor: pointer;
}
.toc-item:hover {
  background: var(--el-fill-color-light);
  color: var(--el-color-primary);
}
.toc-item.pending {
  color: var(--el-text-color-placeholder);
}
.toc-seq {
  flex: none;
  color: var(--el-color-primary);
}
.toc-text {
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
.toc-empty {
  padding: 12px 8px;
  font-size: 13px;
  color: var(--el-text-color-placeholder);
}
.doc-pane {
  min-width: 0;
}
.lesson-card {
  background: #fff;
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  padding: 28px 32px 20px;
}
.lesson-title {
  margin: 0;
  font-size: 26px;
  line-height: 1.35;
  color: var(--el-text-color-primary);
}
.lesson-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 10px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.lesson-subtitle {
  margin: 8px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 14px;
}
.lesson-summary {
  margin: 10px 0 0;
  padding: 10px 12px;
  background: var(--el-fill-color-lighter);
  border-radius: 8px;
  color: var(--el-text-color-regular);
  font-size: 14px;
  line-height: 1.75;
}
.progress-alert {
  margin-top: 16px;
}
.pre-gen {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 6px;
}
.doc-body {
  margin-top: 8px;
}
.section-block {
  margin-top: 26px;
  scroll-margin-top: 16px;
}
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
  padding-bottom: 6px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.section-title {
  font-size: 20px;
  margin: 0;
  color: var(--el-text-color-primary);
}
.section-pending {
  padding: 14px;
  border: 1px dashed var(--el-border-color);
  border-radius: 8px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
  background: var(--el-fill-color-lighter);
}
.md-content {
  font-size: 15px;
  line-height: 1.85;
  color: var(--el-text-color-primary);
  word-break: break-word;
}
.md-content :deep(p) {
  margin: 12px 0;
}
.md-content :deep(h3) {
  font-size: 17px;
  margin: 20px 0 8px;
}
.md-content :deep(ul),
.md-content :deep(ol) {
  padding-left: 24px;
}
.md-content :deep(li) {
  margin: 4px 0;
}
.md-content :deep(blockquote) {
  margin: 12px 0;
  padding: 8px 12px;
  border-left: 3px solid var(--el-border-color);
  background: var(--el-fill-color-lighter);
  color: var(--el-text-color-regular);
}
.md-content :deep(pre) {
  margin: 12px 0;
  padding: 12px 14px;
  background: #f6f8fa;
  border-radius: 8px;
  overflow: auto;
  font-size: 13px;
  line-height: 1.6;
}
.md-content :deep(code) {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 13px;
}
.md-content :deep(p code),
.md-content :deep(li code) {
  padding: 1px 5px;
  background: var(--el-fill-color-light);
  border-radius: 4px;
}
.md-content :deep(table) {
  border-collapse: collapse;
  margin: 12px 0;
  width: 100%;
  font-size: 14px;
}
.md-content :deep(th),
.md-content :deep(td) {
  border: 1px solid var(--el-border-color-light);
  padding: 6px 10px;
  text-align: left;
}
.md-content :deep(th) {
  background: var(--el-fill-color-lighter);
}
/* 正文引用角标：后端生成 <sup class="cite" data-source-id> */
.md-content :deep(sup.cite) {
  margin-left: 1px;
  padding: 0 2px;
  color: var(--el-color-primary);
  font-size: 12px;
  font-weight: 600;
  cursor: help;
  border-radius: 3px;
  transition: background 0.16s;
}
.md-content :deep(sup.cite:hover) {
  background: var(--el-color-primary-light-9);
}
.md-content :deep(sup.cite.cite-flash) {
  background: var(--el-color-warning-light-7);
  animation: cite-pulse 0.5s ease 2;
}
@keyframes cite-pulse {
  0%,
  100% {
    background: var(--el-color-warning-light-7);
  }
  50% {
    background: var(--el-color-warning-light-3);
  }
}
.lesson-footer {
  margin-top: 32px;
  padding-top: 12px;
  border-top: 1px solid var(--el-border-color-lighter);
  color: var(--el-text-color-placeholder);
  font-size: 12px;
}

@media (max-width: 1280px) {
  .learn-page {
    grid-template-columns: minmax(0, 1fr) 320px;
  }
  .left-pane {
    display: none;
  }
}
@media (max-width: 960px) {
  .learn-page {
    grid-template-columns: minmax(0, 1fr);
  }
  .right-pane {
    position: static;
    max-height: none;
  }
}
</style>
