<script setup lang="ts">
import { computed } from 'vue'
import type { TeachCitation, TeachSection } from '@/api/teach'

/**
 * 来源面板：把各章节的 SectionVO.citations 按 sourceId 聚合成去重来源列表。
 * 同一来源可能被多个章节引用，条目上标注其出现的章节，点击后由父组件滚动定位。
 */
const props = defineProps<{
  sections: TeachSection[]
  /** 当前高亮的来源（正文角标点击或面板点击） */
  activeSourceId?: number | null
}>()

const emit = defineEmits<{ locate: [sourceId: number] }>()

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
          <span class="item-doc" :title="group.citation.docName || ''">
            {{ group.citation.docName || '未知文档' }}
          </span>
        </div>
        <div v-if="group.citation.locator" class="item-locator">{{ group.citation.locator }}</div>
        <div v-if="group.citation.quote" class="item-quote">{{ group.citation.quote }}</div>
        <div class="item-meta">
          <el-tag v-if="group.citation.sourceType === 'KB_CHUNK'" size="small" type="info" effect="plain">
            知识库切片
          </el-tag>
          <span v-if="relevanceText(group.citation.relevance)" class="meta-item">
            相关度 {{ relevanceText(group.citation.relevance) }}
          </span>
          <span class="meta-item">被引 {{ group.count }} 次</span>
        </div>
        <div class="item-sections">章节：{{ group.sectionTitles.join('、') }}</div>
      </li>
    </ul>
  </aside>
</template>

<style scoped>
.source-panel {
  background: #fff;
  border: 1px solid var(--el-border-color-light);
  border-radius: 10px;
  padding: 12px 14px;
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
</style>
