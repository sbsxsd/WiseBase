import { renderMarkdown } from './markdown'

/**
 * 三档讲解（详细/标准/速读）的正文派生工具：
 * - 详细档直接使用后端渲染好的 contentHtml；
 * - 标准档从 contentMd 确定性抽取「骨架」：保留开篇引言首段与每个 H2/H3 小节标题+首段，
 *   砍掉代码块、列表、表格等细节（零 LLM 成本）；
 * - 速读档使用后端惰性生成的 summaryMd。
 *
 * 标准/速读档是概览视图，不携带 [Sn] 引用角标（引用交互只在详细档生效）。
 */

/** 标准/速读档渲染：剥离 [Sn] 引用标记后复用统一 Markdown 渲染 */
export function renderDepthHtml(md: string | null | undefined): string {
  if (!md) return ''
  return renderMarkdown(stripCitationMarks(md))
}

/** 去掉正文中的 [S1] 等引用标记（标准/速读档为概览，不带角标） */
export function stripCitationMarks(md: string): string {
  return md.replace(/\[S\d+]/g, '')
}

/**
 * 标准档骨架抽取：Markdown → 小节标题 + 每节首段。
 * 规则：
 * - 第一个 H2 之前的开篇内容保留首段（引言）；
 * - 每个 H2/H3 小节保留标题行与其后的第一段（跳过代码块/表格/列表块）；
 * - H1 行（章节内标题）丢弃，章节标题由外层 section-head 呈现。
 */
export function extractStandardMd(md: string | null | undefined): string {
  if (!md) return ''
  const lines = md.split('\n')
  const out: string[] = []
  let inCode = false
  let pendingTitle: string | null = null
  let gotFirstPara = false // 当前小节是否已取到首段
  let gotIntro = false // 开篇引言首段是否已取

  for (const raw of lines) {
    const line = raw.trimEnd()
    // 代码块围栏内原样跳过
    if (/^```/.test(line.trim())) {
      inCode = !inCode
      continue
    }
    if (inCode) continue

    const h2h3 = line.match(/^(#{2,3})\s+(.*)$/)
    const h1 = /^#\s+/.test(line)
    if (h2h3 || h1) {
      // 命中标题：H2/H3 保留为新小节标题；H1 丢弃
      pendingTitle = h2h3 ? line : null
      gotFirstPara = false
      if (pendingTitle) {
        out.push(pendingTitle)
      }
      continue
    }
    // 表格行跳过
    if (/^\|/.test(line.trim())) continue
    // 列表/引用/分隔线不属于「首段」，跳过但不结束段落状态
    if (/^[-*+]\s|^>\s|^---+\s*$/.test(line.trim())) continue

    if (!line.trim()) {
      // 空行结束当前段落等待
      continue
    }
    // 取段落的时机：开篇未取首段，或当前小节未取首段
    const needIntro = pendingTitle === null && !gotIntro
    const needSectionPara = pendingTitle !== null && !gotFirstPara
    if (needIntro || needSectionPara) {
      out.push(line)
      if (needIntro) gotIntro = true
      if (needSectionPara) gotFirstPara = true
    }
  }
  return out.join('\n\n')
}
