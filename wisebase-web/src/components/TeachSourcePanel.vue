<script setup lang="ts">
import { computed, reactive } from 'vue'
import { ElMessage } from 'element-plus'
import { getSnapshotUrl } from '@/api/teach'
import type { TeachCitation, TeachSection } from '@/api/teach'

/**
 * 来源面板：把各章节的 SectionVO.citations 按 sourceId 聚合成去重来源列表。
 * 同一来源可能被多个章节引用，条目上标注其出现的章节，点击后由父组件滚动定位。
 * 网页来源附「快照」入口：向后端申请短时效预签名链接后新窗口打开原文快照。
 */
const props = defineProps<{
  /** 所属讲解文档 ID，用于申请快照预签名链接 */
  lessonId: number
  sections: TeachSection[]
  /** 当前高亮的来源（正文角标点击或面板点击） */
  activeSourceId?: number | null
}>()

const emit = defineEmits<{ locate: [sourceId: number] }>()

/** 快照申请中的来源集合，避免重复点击重复请求 */
const snapshotLoading = reactive(new Set<number>())

async function openSnapshot(citation: TeachCitation) {
  if (!citation.snapshotKey || snapshotLoading.has(citation.sourceId)) return
  snapshotLoading.add(citation.sourceId)
  try {
    const body = await getSnapshotUrl(props.lessonId, citation.sourceId)
    if (body.data?.url) {
      window.open(body.data.url, '_blank', 'noopener')
    }
  } catch {
    // 失败提示已由 axios 拦截器统一弹出
  } finally {
    snapshotLoading.delete(citation.sourceId)
  }
}

/** 抓取时间展示：今天/昨天之外只显示日期 */
function fetchedText(value?: string | null) {
  if (!value) return null
  const date = new Date(value.replace(' ', 'T'))
  if (Number.isNaN(date.getTime())) return null
  const now = new Date()
  const sameDay = date.toDateString() === now.toDateString()
  const yesterday = new Date(now)
  yesterday.setDate(now.getDate() - 1)
  const time = `${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`
  if (sameDay) return `抓取于今天 ${time}`
  if (date.toDateString() === yesterday.toDateString()) return `抓取于昨天 ${time}`
  return `抓取于 ${date.toLocaleDateString('zh-CN')}`
}

interface SourceGroup {
  sourceId: number
  citation: TeachCitation
  /** 引用该来源的章节标题，按章节顺序 */
  sectionTitles: string[]
  /** 该来源被引用的次数 */
  count: number
}

const groups = computed<SourceGroup[]>(() => {
  const map = new Map<number, SourceGroup>()
  for (const section of props.sections) {
    for (const citation of section.citations || []) {
      const existing = map.get(citation.sourceId)
      if (existing) {
        existing.count += 1
        if (!existing.sectionTitles.includes(section.title)) {
          existing.sectionTitles.push(section.title)
        }
      } else {
        map.set(citation.sourceId, {
          sourceId: citation.sourceId,
          citation,
          sectionTitles: [section.title],
          count: 1
        })
      }
    }
  }
  return [...map.values()]
})

const totalCitations = computed(() =>
  props.sections.reduce((sum, section) => sum + (section.citations?.length || 0), 0)
)

function relevanceText(value?: number | null) {
  if (value === null || value === undefined) return null
  return `${Math.round(value * 100)}%`
}

/** 权威等级文案：1 官方文档 / 2 权威机构 / 3 知名社区 / 4 一般网页 */
function authorityText(level?: number | null) {
  if (level === null || level === undefined) return null
  if (level <= 1) return '官方文档'
  if (level === 2) return '权威机构'
  if (level === 3) return '知名社区'
  return '一般网页'
}

function authorityType(level?: number | null) {
  if (level === null || level === undefined) return 'info'
  if (level <= 1) return 'success'
  if (level === 2) return 'primary'
  if (level === 3) return 'info'
  return 'warning'
}

function isWeb(citation: TeachCitation) {
  return citation.sourceType === 'WEB'
}
</script>

<template>
  <aside class="source-panel">
    <header class="panel-head">
      <span class="panel-title">引用来源</span>
      <span class="panel-count">来源 {{ groups.length }} · 引用 {{ totalCitations }}</span>
    </header>

    <el-empty v-if="!groups.length" description="本文档暂无引用来源" :image-size="60" />

    <ul v-else class="source-list">
      <li
        v-for="group in groups"
        :key="group.sourceId"
        class="source-item"
        :class="{ active: group.sourceId === activeSourceId }"
        @click="emit('locate', group.sourceId)"
      >
        <div class="item-head">
          <span class="item-badge">[S{{ group.citation.index }}]</span>
          <a
            v-if="isWeb(group.citation) && group.citation.url"
            class="item-doc item-link"
            :href="group.citation.url"
            target="_blank"
            rel="noopener noreferrer"
            :title="group.citation.docName || ''"
            @click.stop
          >
            {{ group.citation.docName || group.citation.domain || '网页来源' }}
          </a>
          <span v-else class="item-doc" :title="group.citation.docName || ''">
            {{ group.citation.docName || '未知文档' }}
          </span>
        </div>
        <div v-if="group.citation.locator" class="item-locator">{{ group.citation.locator }}</div>
        <div v-if="group.citation.quote" class="item-quote">{{ group.citation.quote }}</div>
        <div class="item-meta">
          <el-tag v-if="group.citation.sourceType === 'KB_CHUNK'" size="small" type="info" effect="plain">
            你的资料
          </el-tag>
          <template v-else-if="isWeb(group.citation)">
            <el-tag size="small" type="info" effect="plain">网页来源</el-tag>
            <el-tag
              v-if="authorityText(group.citation.authorityLevel)"
              size="small"
              :type="authorityType(group.citation.authorityLevel)"
              effect="plain"
            >
              {{ authorityText(group.citation.authorityLevel) }}
            </el-tag>
            <el-tag
              v-if="(group.citation.authorityLevel ?? 0) >= 4"
              size="small"
              type="warning"
              effect="light"
            >
              未经权威验证
            </el-tag>
            <span v-if="group.citation.domain" class="meta-item">{{ group.citation.domain }}</span>
          </template>
          <span v-if="relevanceText(group.citation.relevance)" class="meta-item">
            相关度 {{ relevanceText(group.citation.relevance) }}
          </span>
          <span v-if="fetchedText(group.citation.fetchedAt)" class="meta-item">
            {{ fetchedText(group.citation.fetchedAt) }}
          </span>
          <span class="meta-item">被引 {{ group.count }} 次</span>
          <a
            v-if="isWeb(group.citation) && group.citation.snapshotKey"
            class="snapshot-link"
            :class="{ loading: snapshotLoading.has(group.sourceId) }"
            title="查看抓取时的原文快照"
            @click.stop="openSnapshot(group.citation)"
          >
            {{ snapshotLoading.has(group.sourceId) ? '快照加载中…' : '查看快照' }}
          </a>
        </div>
        <div class="item-sections">章节：{{ group.sectionTitles.join('、') }}</div>
      </li>
    </ul>
  </aside>
</template>

<style scoped>
.source-panel {
  background: #fff;
  border: 1px solid var(--wb-border);
  border-radius: var(--wb-radius-lg);
  box-shadow: var(--wb-shadow-xs);
  padding: 14px 16px;
}
.panel-head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--el-border-color-lighter);
}
.panel-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.panel-count {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.source-list {
  list-style: none;
  margin: 0;
  padding: 0;
}
.source-item {
  padding: 10px;
  margin-top: 8px;
  border-radius: 8px;
  border: 1px solid transparent;
  cursor: pointer;
  transition: background 0.16s, border-color 0.16s;
}
.source-item:hover {
  background: var(--el-fill-color-lighter);
}
.source-item.active {
  background: var(--el-color-primary-light-9);
  border-color: var(--el-color-primary-light-5);
}
.item-head {
  display: flex;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
}
.item-badge {
  flex: none;
  font-size: 12px;
  font-weight: 600;
  color: var(--el-color-primary);
}
.item-doc {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary);
}
.item-link {
  color: var(--el-color-primary);
  text-decoration: none;
}
.item-link:hover {
  text-decoration: underline;
}
.item-locator {
  margin-top: 2px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.item-quote {
  margin-top: 6px;
  padding: 6px 8px;
  max-height: 96px;
  overflow: hidden;
  background: var(--el-fill-color-lighter);
  border-radius: 4px;
  font-size: 12px;
  line-height: 1.65;
  color: var(--el-text-color-regular);
  display: -webkit-box;
  -webkit-line-clamp: 3;
  -webkit-box-orient: vertical;
}
.item-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 6px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.item-sections {
  margin-top: 4px;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.snapshot-link {
  flex: none;
  margin-left: auto;
  font-size: 12px;
  color: var(--el-color-primary);
  cursor: pointer;
  user-select: none;
}
.snapshot-link:hover {
  text-decoration: underline;
}
.snapshot-link.loading {
  color: var(--el-text-color-secondary);
  cursor: wait;
}
</style>
