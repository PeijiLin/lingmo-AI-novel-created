/** 正文兜底清洗：历史草稿与流式预览里可能残留的内部标记，读写两端共用同一口径。 */
import type { JSONContent } from '@tiptap/core'
import { textToTiptapDoc, parseInline } from '@/utils/tiptap'
import { isDuplicateChapterTitle, isRuleLine, plainLine, stripDraftComments } from '@/utils/draftClean'

function mergeMarks(existing: unknown[], parsed: unknown[]): unknown[] {
  const out = [...existing]
  for (const mark of parsed) {
    const type = (mark as { type?: string } | null)?.type
    if (!out.some((item) => (item as { type?: string } | null)?.type === type)) out.push(mark)
  }
  return out
}

/**
 * 清洗整个 Tiptap 文档（含历史草稿）：保留结构，文本节点只删内部注释，
 * 再把老草稿里的字面 `**` / `*` 就地转成 mark（幂等，无需数据迁移）。
 */
export function sanitizeTiptapContent(content: unknown): JSONContent {
  if (typeof content === 'string') {
    if (!content.trim()) return { type: 'doc', content: [] }
    try {
      return sanitizeTiptapContent(JSON.parse(content))
    } catch {
      return textToTiptapDoc(content)
    }
  }
  if (!content || typeof content !== 'object') return { type: 'doc', content: [] }
  const cloned = JSON.parse(JSON.stringify(content)) as Record<string, unknown>
  walkClean(cloned)
  return cloned as JSONContent
}

function walkClean(node: Record<string, unknown>): void {
  const children = node.content
  if (!Array.isArray(children)) {
    if (node.type === 'text' && typeof node.text === 'string') {
      node.text = stripDraftComments(node.text)
    }
    return
  }
  const next: unknown[] = []
  for (const child of children) {
    if (!child || typeof child !== 'object') {
      next.push(child)
      continue
    }
    const record = child as Record<string, unknown>
    if (record.type === 'text' && typeof record.text === 'string') {
      const clean = stripDraftComments(record.text)
      if (!clean) continue
      const existing = Array.isArray(record.marks) ? record.marks : []
      const parsed = parseInline(clean) as Array<Record<string, unknown>>
      for (const piece of parsed) {
        const marks = mergeMarks(existing, Array.isArray(piece.marks) ? piece.marks : [])
        next.push(marks.length ? { ...piece, marks } : piece)
      }
      continue
    }
    walkClean(record)
    next.push(record)
  }
  node.content = next
}

/**
 * 纯文本出口清洗：删内部注释、行首引用/标题标记与强调标记；
 * 独立行 `---` 与带标记的章节标题行丢弃。格式只存在于 Tiptap 结构里，
 * 一切纯文本出口（阅读端、字数、定稿事件、RAG chunk）一律拍平。
 */
export function sanitizeDraftText(text: string): string {
  if (!text) return text
  const out = stripDraftComments(text)
  const lines = out.split(/\r?\n/)
  const cleaned: string[] = []
  for (const line of lines) {
    if (isRuleLine(line)) {
      cleaned.push('')
      continue
    }
    if (isDuplicateChapterTitle(line)) continue
    cleaned.push(plainLine(line))
  }
  let result = cleaned.join('\n').replace(/\n{3,}/g, '\n\n')
  if (/\r?\n$/.test(out)) result += '\n'
  return result
}
