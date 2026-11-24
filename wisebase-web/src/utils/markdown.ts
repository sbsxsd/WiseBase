import MarkdownIt from 'markdown-it'
import hljs from 'highlight.js'
import 'highlight.js/styles/github.css'

function escapeHtml(code: string): string {
  return code
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;')
}

/**
 * Markdown 渲染器：
 * - html:false  → 默认转义，防 XSS（LLM 输出不可信）
 * - highlight.js 代码高亮
 * - linkify 自动识别链接
 */
const md = new MarkdownIt({
  html: false,
  linkify: true,
  breaks: true,
  highlight(code, lang) {
    if (lang && hljs.getLanguage(lang)) {
      try {
        return `<pre class="hljs"><code>${hljs.highlight(code, { language: lang, ignoreIllegals: true }).value}</code></pre>`
      } catch { /* fallthrough */ }
    }
    return `<pre class="hljs"><code>${escapeHtml(code)}</code></pre>`
  }
})

/**
 * 把回答文本中的 [1] [2] 引用标号替换为可点击上标，
 * data-ref 属性供外层事件委托读取，点击后滚动定位到引用面板对应条目。
 * 仅匹配紧跟句读/空白/结尾（或下一个引用标号 `[`）的独立标号，
 * 避免误伤普通文本；允许后跟 `[` 是为了相邻引用 `[1][2]` 中的 `[1]` 也能渲染（S4#42）。
 */
function renderRefTags(html: string, refCount: number): string {
  if (refCount <= 0) return html
  return html.replace(/\[(\d{1,2})\](?=[\s。，,.;；:：)）\[]|$)/g, (match, num) => {
    const idx = Number(num)
    if (idx < 1 || idx > refCount) return match
    return `<sup class="ref-tag" data-ref="${idx}">[${idx}]</sup>`
  })
}

/** 流式渲染节流间隔（ms）：delta 高频到达，避免每个 token 都重排 */
export const MARKDOWN_THROTTLE_MS = 300

export function renderMarkdown(content: string, refCount = 0): string {
  const html = md.render(content || '')
  return renderRefTags(html, refCount)
}
