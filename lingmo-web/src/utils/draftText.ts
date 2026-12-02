/** 正文兜底清洗：历史草稿与流式预览里可能残留的内部标记，读写两端共用同一口径。 */
const COMPLETE_COMMENT = /<!--[\s\S]*?-->/g
const CHAPTER_TITLE = /^第[一二三四五六七八九十百千零〇两0-9]+[章节回卷部篇].{0,30}$/

import type { JSONContent } from '@tiptap/core'
import { textToTiptapDoc } from '@/utils/tiptap'

/** 清洗整个 Tiptap 文档（含历史草稿）：只处理文本节点，保留结构。 */
export function sanitizeTiptapContent(content: unknown): JSONContent {
  if (typeof content === 'string') {
    if (!content.trim()) return { type: 'doc', content: [] }
    try {
      return sanitizeTiptapContent(JSON.parse(content))
    } catch {
      return textToTiptapDoc(sanitizeDraftText(content))
    }
  }
  if (!content || typeof content !== 'object') return { type: 'doc', content: [] }
  const cloned = JSON.parse(JSON.stringify(content)) as Record<string, unknown>
  walkClean(cloned)
  return cloned as JSONContent
}

function walkClean(node: Record<string, unknown>): void {
  if (node.type === 'text' && typeof node.text === 'string') {
    node.text = sanitizeDraftText(node.text)
  }
  const children = node.content
  if (Array.isArray(children)) {
    for (const child of children) {
      if (child && typeof child === 'object') walkClean(child as Record<string, unknown>)
    }
  }
}

export function sanitizeDraftText(text: string): string {
  if (!text) return text
  let out = text.replace(COMPLETE_COMMENT, '')

  const unclosed = out.lastIndexOf('<!--')
  if (unclosed >= 0 && out.indexOf('-->', unclosed) < 0) {
    out = out.slice(0, unclosed)
  } else {
    // 跨 chunk 的半截 "<", "<!", "<!-" 也先扣住，等后续内容补齐再判断
    const partial = out.match(/<(!|-){0,2}$/)
    if (partial) out = out.slice(0, out.length - partial[0].length)
  }

  const lines = out.split(/\r?\n/)
  const cleaned: string[] = []
  for (const line of lines) {
    let stripped = line.replace(/^\s{0,3}#{1,6}\s+/, '')
    stripped = stripped.replace(/\*\*([^*]+?)\*\*/g, '$1').replace(/\*([^*\n]+?)\*/g, '$1')
    if (stripped !== line && CHAPTER_TITLE.test(stripped.trim())) continue
    cleaned.push(stripped)
  }
  let result = cleaned.join('\n')
  if (/\r?\n$/.test(out)) result += '\n'
  return result
}
