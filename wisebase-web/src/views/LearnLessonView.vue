<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getLesson, regenerateSection, reportProgress, generateSectionSummary, getMissingSummaries, getRefreshCheck } from '@/api/teach'
import type { TeachCitation, TeachLesson, TeachSection, RefreshCheck } from '@/api/teach'
import { CaretTop, ArrowDown } from '@element-plus/icons-vue'
import { extractStandardMd, renderDepthHtml } from '@/utils/readingDepth'
import CitationPopover from '@/components/CitationPopover.vue'
import TeachSourcePanel from '@/components/TeachSourcePanel.vue'
import TeachQaPanel from '@/components/TeachQaPanel.vue'
import TeachQuizPanel from '@/components/TeachQuizPanel.vue'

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
/** 目录面板（sticky 滚动容器），用于让当前章节保持在可视范围 */
const tocPaneEl = ref<HTMLElement | null>(null)
/** 当前阅读到的章节 seq（scroll-spy） */
const activeSeq = ref<number | null>(null)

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

// 阅读进度：按"章节顶部进入视口"估算百分比，滚动后节流上报，避免频繁写库
const readPercent = ref(0)
let reportedPercent = 0
let scrollTick: number | undefined
let progressTimer: number | undefined
let userScrolled = false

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

// 右侧面板：来源 / 课中问答（不懂就问）
const rightTab = ref<'sources' | 'qa' | 'quiz'>('sources')
/** 问答仅对已有正文的文档开放 */
const canAskQa = computed(() =>
  lesson.value ? ['DONE', 'PARTIAL'].includes(lesson.value.status) : false
)
/** 随堂测验与问答使用相同的开放条件（正文生成完成） */
const canQuiz = canAskQa

/** 增量更新提醒（P3）：网页来源超过时效阈值时提示用户内容可能过期 */
const refreshCheck = ref<RefreshCheck | null>(null)
const showRefreshAlert = computed(() => !!refreshCheck.value?.stale)
/** 已检查过的文档版本：同版本不重复检查 */
const refreshCheckedVersion = ref<number | null>(null)

// ============ 三档讲解（详细/标准/速读） ============

/** 阅读档位：详细=全文；标准=正文骨架（前端确定性抽取）；速读=要点摘要（惰性生成） */
const readDepth = ref<'DETAIL' | 'STANDARD' | 'SKIM'>('DETAIL')
/** 正在生成速读摘要的章节 seq，'ALL' 表示批量生成中 */
const summaryGenerating = ref<number | 'ALL' | null>(null)

const canSwitchDepth = computed(() =>
  lesson.value ? ['DONE', 'PARTIAL'].includes(lesson.value.status) : false
)

/** 标准档骨架 HTML：按章节缓存，档位切换与轮询刷新不重复抽取 */
const standardHtmlMap = computed(() => {
  const map = new Map<number, string>()
  for (const s of sections.value) {
    if (s.status === 'DONE') {
      map.set(s.seq, renderDepthHtml(extractStandardMd(s.contentMd)))
    }
  }
  return map
})

const missingSummarySeqs = computed(() =>
  sections.value.filter((s) => s.status === 'DONE' && !s.summaryMd?.trim()).map((s) => s.seq)
)

/** 单章速读摘要生成（同步 LLM，成功后写回章节行） */
async function onGenerateSummary(seq: number) {
  if (summaryGenerating.value !== null) return
  summaryGenerating.value = seq
  try {
    const body = await generateSectionSummary(lessonId, seq)
    const section = sections.value.find((s) => s.seq === seq)
    if (section) section.summaryMd = body.data.summaryMd
  } catch {
    // 失败提示由 axios 拦截器统一弹出
  } finally {
    summaryGenerating.value = null
  }
}

/** 一键补全全部缺失速读摘要：串行逐章生成，避免并发放大费用 */
async function onGenerateAllSummaries() {
  if (summaryGenerating.value !== null) return
  summaryGenerating.value = 'ALL'
  try {
    let missing = missingSummarySeqs.value
    while (missing.length) {
      const seq = missing[0]
      const body = await generateSectionSummary(lessonId, seq)
      const section = sections.value.find((s) => s.seq === seq)
      if (section) section.summaryMd = body.data.summaryMd
      missing = missingSummarySeqs.value
    }
    ElMessage.success('全部章节速读摘要已生成')
  } catch {
    // 失败提示由 axios 拦截器统一弹出
  } finally {
    summaryGenerating.value = null
  }
}

/** 导出文档：直接以附件下载（JSON 错误场景由后端返回 4xx，浏览器仅表现为打开失败） */
function onExport(format: string) {
  window.open(`/api/teach/lessons/${lessonId}/export?format=${format}`, '_blank')
}

/** 沉淀补充章节成功后刷新章节列表：新版本包含 SUPPLEMENT 章节，目录与 scroll-spy 自动纳入 */
function onSupplemented() {
  load().catch(() => {})
}

/** 增量更新提醒检查：正文完成后调用一次（纯查询，失败不打断阅读） */
async function loadRefreshCheck() {
  try {
    const body = await getRefreshCheck(lessonId)
    refreshCheck.value = body.data
  } catch {
    // 检查失败静默跳过
  }
}

/** 点击提醒条定位到首个引用过期来源的章节 */
function onLocateStaleSection(seq: number) {
  scrollTo(seq)
}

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
    // 以服务端已存进度为基线，避免重复上报更低的百分比
    readPercent.value = Math.max(readPercent.value, body.data.readProgress || 0)
    reportedPercent = Math.max(reportedPercent, body.data.readProgress || 0)
    // 章节渲染完成后立即定位当前章节（首次进入与轮询刷新都生效）
    await nextTick()
    updateActiveSection()
    // 增量更新提醒：仅在首次加载或文档版本变化时检查（纯查询但涉及逐来源查库，
    // 轮询期间重复调用无意义）
    const version = lesson.value.version
    if (['DONE', 'PARTIAL'].includes(lesson.value.status)
        && (refreshCheckedVersion.value === null || refreshCheckedVersion.value !== version)) {
      refreshCheckedVersion.value = version
      loadRefreshCheck()
    }
  } finally {
    loading.value = false
  }
  schedulePoll()
}

/** 估算阅读百分比：章节顶部越过视口下方 80px 即视为已读到；滚动到底视为 100% */
function computeReadProgress() {
  const el = docEl.value
  if (!el || !sections.value.length) return
  const blocks = Array.from(el.querySelectorAll<HTMLElement>('.section-block'))
  if (!blocks.length) return
  // el-main 是实际滚动容器；兜底按窗口滚动计算
  const container = el.closest('.app-main') as HTMLElement | null
  const viewBottom = container ? container.getBoundingClientRect().bottom : window.innerHeight
  const seen = blocks.filter((b) => b.getBoundingClientRect().top < viewBottom - 80).length
  const atBottom = container
    ? container.scrollTop + container.clientHeight >= container.scrollHeight - 8
    : window.scrollY + window.innerHeight >= document.documentElement.scrollHeight - 8
  const percent = atBottom ? 100 : Math.round((seen / blocks.length) * 100)
  if (percent <= readPercent.value) return
  readPercent.value = percent
  scheduleProgressReport()
}

function scheduleProgressReport() {
  if (progressTimer) return
  progressTimer = window.setTimeout(() => {
    progressTimer = undefined
    flushProgress()
  }, 1500)
}

async function flushProgress() {
  if (!lesson.value || !['DONE', 'PARTIAL'].includes(lesson.value.status)) return
  const percent = readPercent.value
  if (percent <= reportedPercent) return
  reportedPercent = percent
  try {
    await reportProgress(lessonId, { progress: percent, completed: percent >= 100 })
  } catch {
    // 进度上报失败不打断阅读
  }
}

/** scroll 不冒泡，用捕获阶段监听含滚动容器的滚动事件 */
function onReadScroll() {
  userScrolled = true
  if (scrollTick) return
  scrollTick = window.setTimeout(() => {
    scrollTick = undefined
    computeReadProgress()
    updateActiveSection()
  }, 200)
}

/** scroll-spy：以"滚动容器顶部 + 140px"为参考线，取参考线上方最近的章节为当前章节 */
function updateActiveSection() {
  const el = docEl.value
  if (!el || !sections.value.length) return
  const blocks = Array.from(el.querySelectorAll<HTMLElement>('.section-block'))
  if (!blocks.length) return
  const container = el.closest('.app-main') as HTMLElement | null
  const refLine = container ? container.getBoundingClientRect().top + 140 : 140
  let current = blocks[0]
  for (const block of blocks) {
    if (block.getBoundingClientRect().top <= refLine) {
      current = block
    } else {
      break
    }
  }
  const seq = Number(current.dataset.seq)
  if (seq && seq !== activeSeq.value) {
    activeSeq.value = seq
    syncTocScroll(seq)
  }
}

/** 目录跟随：当前章节项滚出目录可视区时，将其居中回正（只滚目录面板，不牵动正文） */
function syncTocScroll(seq: number) {
  const pane = tocPaneEl.value
  if (!pane) return
  const item = pane.querySelector<HTMLElement>(`[data-toc-seq="${seq}"]`)
  if (!item) return
  const paneRect = pane.getBoundingClientRect()
  const itemRect = item.getBoundingClientRect()
  const relativeTop = itemRect.top - paneRect.top + pane.scrollTop
  const tooHigh = relativeTop < pane.scrollTop + 8
  const tooLow = relativeTop + item.offsetHeight > pane.scrollTop + pane.clientHeight - 8
  if (tooHigh || tooLow) {
    pane.scrollTo({
      top: relativeTop - pane.clientHeight / 2 + item.offsetHeight / 2,
      behavior: 'smooth'
    })
  }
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
  // 点击目录立即高亮并回正，正文平滑滚动后再由 scroll-spy 校准
  activeSeq.value = seq
  syncTocScroll(seq)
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
  window.addEventListener('scroll', onReadScroll, { passive: true, capture: true })
  window.addEventListener('resize', onReadScroll)
  await load(true)
})

onBeforeUnmount(() => {
  disposed = true
  document.removeEventListener('click', onGlobalClick)
  document.removeEventListener('keydown', onKeydown)
  window.removeEventListener('scroll', onReadScroll, { capture: true })
  window.removeEventListener('resize', onReadScroll)
  if (hoverTimer) clearTimeout(hoverTimer)
  if (hideTimer) clearTimeout(hideTimer)
  if (pollTimer) clearTimeout(pollTimer)
  if (scrollTick) clearTimeout(scrollTick)
  if (progressTimer) clearTimeout(progressTimer)
  // 离开页面时补报最后一次进度
  if (userScrolled) void flushProgress()
})
</script>

<template>
  <div class="learn-page">
    <aside ref="tocPaneEl" class="left-pane">
      <div class="toc-card">
        <div class="toc-title">目录</div>
        <div v-if="sections.length" class="toc-progress">
          <div class="toc-progress-text">
            <span>已读 {{ readPercent }}%</span>
            <span v-if="activeSeq !== null" class="toc-current">读到第 {{ activeSeq }} 章</span>
          </div>
          <el-progress :percentage="readPercent" :stroke-width="6" :show-text="false" />
        </div>
        <ul class="toc-list">
          <li
            v-for="s in sections"
            :key="s.id"
            :data-toc-seq="s.seq"
            class="toc-item"
            :class="{ pending: s.status !== 'DONE', active: activeSeq === s.seq }"
            @click="scrollTo(s.seq)"
          >
            <span class="toc-seq">{{ s.seq }}</span>
            <span class="toc-text">{{ s.title }}</span>
            <el-icon v-if="activeSeq === s.seq" class="toc-arrow"><CaretTop /></el-icon>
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
            <span v-if="lesson && ['DONE', 'PARTIAL'].includes(lesson.status)" class="meta-item">
              阅读 {{ readPercent }}%
            </span>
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
        <!-- 增量更新提醒（P3）：来源过期时提示，可定位受影响章节 -->
        <el-alert
          v-if="showRefreshAlert"
          class="progress-alert"
          type="info"
          :closable="true"
          show-icon
          :title="`本文档 ${refreshCheck!.staleCount} 个网页来源已超过 ${refreshCheck!.staleDays} 天未更新，相关章节内容可能过期`"
        >
          <template #default>
            <div class="stale-list">
              <button
                v-for="src in refreshCheck!.sources.slice(0, 5)"
                :key="src.sourceId"
                class="stale-chip"
                :title="`抓取于 ${src.fetchedAt?.slice(0, 10) || '未知'}，点击查看引用章节`"
                @click="onLocateStaleSection(src.sectionSeqs[0])"
              >
                {{ src.docName || '来源' }}（{{ src.daysOld }} 天前 · 第 {{ src.sectionSeqs.join('、') }} 章）
              </button>
              <span v-if="refreshCheck!.sources.length > 5" class="stale-more">
                等共 {{ refreshCheck!.sources.length }} 个来源
              </span>
            </div>
          </template>
        </el-alert>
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

        <!-- 三档讲解切换条：详细/标准/速读 -->
        <div v-if="canSwitchDepth" class="depth-bar">
          <el-radio-group v-model="readDepth" size="small">
            <el-radio-button value="DETAIL">详细</el-radio-button>
            <el-radio-button value="STANDARD">标准</el-radio-button>
            <el-radio-button value="SKIM">速读</el-radio-button>
          </el-radio-group>
          <span class="depth-hint">
            {{ readDepth === 'DETAIL' ? '全文精读，含引用角标'
              : readDepth === 'STANDARD' ? '小节标题 + 首段骨架'
              : 'AI 提炼的章节要点' }}
          </span>
          <el-button
            v-if="readDepth === 'SKIM' && missingSummarySeqs.length"
            size="small"
            type="primary"
            plain
            :loading="summaryGenerating === 'ALL'"
            @click="onGenerateAllSummaries"
          >
            生成全部摘要（{{ missingSummarySeqs.length }} 章待生成）
          </el-button>
          <!-- 导出（P3）：同源 GET 下载，Cookie 自动携带 -->
          <el-dropdown @command="onExport">
            <el-button size="small">
              导出<el-icon class="el-icon--right"><ArrowDown /></el-icon>
            </el-button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="pdf">PDF（打印版）</el-dropdown-item>
                <el-dropdown-item command="html">HTML（自包含）</el-dropdown-item>
                <el-dropdown-item command="md">Markdown</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>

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
              <h2 class="section-title">
                <span class="section-no">{{ s.seq }}</span>{{ s.title }}
              </h2>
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
            <!-- 详细档：全文 + 引用角标 -->
            <div
              v-if="s.status === 'DONE' && readDepth === 'DETAIL'"
              class="md-content"
              v-html="s.contentHtml"
            />
            <!-- 标准档：小节标题 + 首段骨架（无引用角标） -->
            <div
              v-else-if="s.status === 'DONE' && readDepth === 'STANDARD'"
              class="md-content depth-content"
              v-html="standardHtmlMap.get(s.seq)"
            />
            <!-- 速读档：要点摘要；未生成时提供生成入口 -->
            <template v-else-if="s.status === 'DONE' && readDepth === 'SKIM'">
              <div v-if="s.summaryMd?.trim()" class="md-content depth-content" v-html="renderDepthHtml(s.summaryMd)" />
              <div v-else class="summary-missing">
                <el-button
                  size="small"
                  type="primary"
                  plain
                  :loading="summaryGenerating === s.seq || summaryGenerating === 'ALL'"
                  @click="onGenerateSummary(s.seq)"
                >
                  生成本章摘要
                </el-button>
              </div>
            </template>
            <div v-else-if="s.status !== 'DONE'" class="section-pending">
              {{ s.status === 'FAILED' ? `本章生成失败：${s.error || '未知错误'}` : '本章生成中…' }}
            </div>
          </section>

          <el-empty v-if="!loading && !sections.length" description="暂无章节内容" />
        </article>

        <div v-if="lesson" class="lesson-footer">本内容由 AI 生成，仅供学习参考，请以官方文档为准。</div>
      </div>
    </main>

    <aside class="right-pane">
      <el-tabs v-model="rightTab" class="right-tabs">
        <el-tab-pane label="来源" name="sources">
          <TeachSourcePanel
            :lesson-id="lessonId"
            :sections="sections"
            :active-source-id="activeSourceId"
            @locate="onLocateSource"
          />
        </el-tab-pane>
        <el-tab-pane label="不懂就问" name="qa">
          <TeachQaPanel
            :lesson-id="lessonId"
            :active-seq="activeSeq"
            :can-ask="canAskQa"
            @supplemented="onSupplemented"
          />
        </el-tab-pane>
        <el-tab-pane label="随堂测验" name="quiz">
          <TeachQuizPanel
            :lesson-id="lessonId"
            :active-seq="activeSeq"
            :sections="sections"
            :can-quiz="canQuiz"
          />
        </el-tab-pane>
      </el-tabs>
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
  padding: 24px 20px 32px;
}
.left-pane,
.right-pane {
  position: sticky;
  top: calc(var(--app-header-h) + 16px);
  max-height: calc(100vh - var(--app-header-h) - 32px);
  overflow: auto;
}
/* 右栏 tab 容器：来源面板与问答面板共用外框 */
.right-tabs {
  background: #fff;
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius-lg);
  box-shadow: var(--wb-shadow-xs);
  padding: 0 12px 12px;
}
.right-tabs :deep(.el-tabs__header) {
  position: sticky;
  top: 0;
  margin-bottom: 8px;
  background: #fff;
}
.right-tabs :deep(.el-tabs__content) {
  overflow: visible;
}
.toc-card {
  background: #fff;
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius-lg);
  box-shadow: var(--wb-shadow-xs);
  padding: 14px;
}
.toc-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--el-text-color-primary);
  padding-bottom: 8px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
/* 目录区阅读进度 + 当前章节指示 */
.toc-progress {
  padding: 10px 2px 4px;
}
.toc-progress-text {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  margin-bottom: 6px;
}
.toc-current {
  color: var(--el-color-primary);
  font-weight: 600;
}
.toc-list {
  list-style: none;
  margin: 8px 0 0;
  padding: 0;
}
.toc-item {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  padding: 6px 8px;
  border-radius: 6px;
  font-size: 13px;
  line-height: 1.5;
  color: var(--el-text-color-regular);
  cursor: pointer;
  border-left: 2px solid transparent;
  transition: background 0.15s ease, color 0.15s ease;
}
.toc-item:hover {
  background: var(--el-fill-color-light);
  color: var(--el-color-primary);
}
.toc-item.pending {
  color: var(--el-text-color-placeholder);
}
.toc-item.active {
  background: var(--el-color-primary-light-9);
  border-left-color: var(--el-color-primary);
  color: var(--el-color-primary);
  font-weight: 600;
}
.toc-item.active .toc-seq {
  color: var(--el-color-primary);
}
.toc-arrow {
  flex: none;
  margin-left: auto;
  font-size: 12px;
  color: var(--el-color-primary);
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
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius-lg);
  box-shadow: var(--wb-shadow-sm);
  padding: 30px 34px 22px;
}
.lesson-title {
  margin: 0;
  font-size: 27px;
  line-height: 1.35;
  letter-spacing: 0.2px;
  color: var(--wb-text);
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
  margin-top: 40px;
  scroll-margin-top: calc(var(--app-header-h) + 16px);
}
.section-block:first-child {
  margin-top: 16px;
}
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 14px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.section-title {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 21px;
  margin: 0;
  color: var(--wb-text);
}
/* 章节序号章标：与目录序号呼应，强化"读到第几章"的感知 */
.section-no {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 26px;
  height: 26px;
  padding: 0 7px;
  border-radius: 8px;
  background: var(--wb-gradient);
  color: #fff;
  font-size: 14px;
  font-weight: 600;
}
.section-pending {
  padding: 14px;
  border: 1px dashed var(--el-border-color);
  border-radius: 8px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
  background: var(--el-fill-color-lighter);
}
/* 三档讲解切换条：详细/标准/速读 */
.depth-bar {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px;
  margin-bottom: 16px;
  border: 1px solid var(--wb-border);
  border-radius: 8px;
  background: var(--el-fill-color-lighter);
}
.depth-hint {
  flex: 1;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
/* 标准/速读档：比详细档更紧凑的概览排版 */
.depth-content {
  font-size: 14px;
  line-height: 1.8;
  padding: 10px 12px;
  border-left: 3px solid var(--el-color-primary-light-7);
  background: var(--el-fill-color-lighter);
  border-radius: 0 8px 8px 0;
}
.depth-content :deep(p) {
  margin: 6px 0;
}
.depth-content :deep(ul) {
  margin: 6px 0;
  padding-left: 20px;
}
.summary-missing {
  padding: 14px;
  border: 1px dashed var(--el-border-color);
  border-radius: 8px;
  background: var(--el-fill-color-lighter);
}
/* 增量更新提醒：过期来源标签 */
.stale-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  align-items: center;
}
.stale-chip {
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  border: none;
  padding: 2px 10px;
  border-radius: 10px;
  font-size: 12px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  cursor: pointer;
}
.stale-chip:hover {
  background: var(--el-color-primary-light-8);
}
.stale-more {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.md-content {
  font-size: 15px;
  line-height: 1.9;
  letter-spacing: 0.2px;
  color: var(--el-text-color-primary);
  word-break: break-word;
}
.md-content :deep(p) {
  margin: 14px 0;
}
/* 小节标题：左侧渐变强调条，与全站 panel-title 风格一致 */
.md-content :deep(h3) {
  position: relative;
  padding-left: 12px;
  font-size: 17px;
  font-weight: 650;
  margin: 26px 0 12px;
  color: var(--wb-text);
}
.md-content :deep(h3)::before {
  content: '';
  position: absolute;
  left: 0;
  top: 4px;
  bottom: 4px;
  width: 4px;
  border-radius: 4px;
  background: var(--wb-gradient);
}
.md-content :deep(h4) {
  font-size: 15.5px;
  font-weight: 600;
  margin: 20px 0 10px;
  color: var(--wb-text);
}
.md-content :deep(strong) {
  font-weight: 650;
  color: var(--wb-text);
}
.md-content :deep(ul),
.md-content :deep(ol) {
  padding-left: 24px;
}
.md-content :deep(li) {
  margin: 7px 0;
}
.md-content :deep(li::marker) {
  color: var(--el-color-primary);
}
.md-content :deep(blockquote) {
  margin: 14px 0;
  padding: 10px 14px;
  border-left: 3px solid var(--el-color-primary-light-5);
  border-radius: 0 8px 8px 0;
  background: var(--el-color-primary-light-9);
  color: var(--el-text-color-regular);
}
/* 代码块：深色底提高对比度，行内代码用主题色浅底 */
.md-content :deep(pre) {
  margin: 14px 0;
  padding: 14px 16px;
  background: #1e293b;
  color: #e2e8f0;
  border-radius: 10px;
  overflow: auto;
  font-size: 13px;
  line-height: 1.7;
  box-shadow: var(--wb-shadow-xs);
}
.md-content :deep(pre code) {
  background: transparent;
  padding: 0;
  color: inherit;
}
.md-content :deep(code) {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 13px;
}
.md-content :deep(p code),
.md-content :deep(li code),
.md-content :deep(td code) {
  padding: 2px 6px;
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary-dark-2);
  border-radius: 4px;
}
.md-content :deep(table) {
  border-collapse: collapse;
  margin: 14px 0;
  width: 100%;
  font-size: 14px;
}
.md-content :deep(th),
.md-content :deep(td) {
  border: 1px solid var(--el-border-color-lighter);
  padding: 8px 12px;
  text-align: left;
  line-height: 1.6;
}
.md-content :deep(th) {
  background: var(--el-fill-color-light);
  font-weight: 600;
  color: var(--wb-text);
}
.md-content :deep(tbody tr:nth-child(2n)) {
  background: var(--el-fill-color-lighter);
}
.md-content :deep(img) {
  max-width: 100%;
  border-radius: 8px;
}
.md-content :deep(hr) {
  margin: 26px 0;
  border: none;
  border-top: 1px dashed var(--el-border-color);
}
.md-content :deep(a) {
  color: var(--el-color-primary);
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
