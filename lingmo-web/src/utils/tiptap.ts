/**
 * 稿纸文档工具（规范 5.4）
 *
 * 修复旧版 textToTiptapDoc 段落丢失缺陷：旧实现把全部空白（含换行）压成单空格，
 * AI 产出的段落结构被压扁成一段。新实现按换行拆段、段内空白压单空格、过滤空段。
 *
 * 最小格式（P0）：只识别五类 Markdown 子集——行首 `## ` → heading(H2)、`**粗**`、
 * `*斜*`、行首 `> ` → blockquote（连续行合并）、独立行 `---` → horizontalRule。
 * 其余标记按字面保留；不做列表/链接/表格/行内代码。
 */
import type { JSONContent } from '@tiptap/vue-3'
import { isDuplicateChapterTitle, isRuleLine, stripDraftComments } from './draftClean'

const HEADING = /^\s{0,3}#{1,6}\s+(.*)$/
const QUOTE = /^\s{0,3}>\s?(.*)$/

interface MarkedText extends JSONContent {
  marks?: Array<{ type: string; attrs?: Record<string, unknown> }>
}

/** 行内解析选项：invalidCiteIds 为校验未通过的 wiki 页 id（cite mark 标 invalid 失败态）。 */
export interface InlineParseOptions {
  invalidCiteIds?: ReadonlySet<string>
}

const CITE_MARKER = /^\[wiki:(\d+)\]/

/** 找与起始标记配对的闭合位置；斜体跳过 `**` 对，粗体只认 `**` */
function findClosing(text: string, from: number, bold: boolean): number {
  for (let i = from; i < text.length; i += 1) {
    if (text[i] !== '*') continue
    const double = text[i + 1] === '*'
    if (bold && double) return i
    if (!bold && !double) return i
    if (!bold && double) i += 1
  }
  return -1
}

/**
 * 行内解析：把一段文本切成 text / text+bold / text+italic 节点序列。
 * 未闭合标记按字面保留；`**` 优先于 `*`；粗体内可再嵌套斜体。
 */
export function parseInline(text: string, options?: InlineParseOptions): JSONContent[] {
  const nodes: JSONContent[] = []
  if (!text) return nodes

  let buffer = ''
  const flush = () => {
    if (!buffer) return
    nodes.push({ type: 'text', text: buffer })
    buffer = ''
  }

  let i = 0
  while (i < text.length) {
    if (text[i] === '[') {
      const cite = CITE_MARKER.exec(text.slice(i))
      if (cite) {
        flush()
        nodes.push({
          type: 'text',
          text: '设定引用',
          marks: [
            {
              type: 'cite',
              attrs: {
                pageId: cite[1],
                state: options?.invalidCiteIds?.has(cite[1]) ? 'invalid' : 'ok',
              },
            },
          ],
        })
        i += cite[0].length
        continue
      }
    }
    if (text[i] === '*') {
      const bold = text[i + 1] === '*'
      const markerLength = bold ? 2 : 1
      const start = i + markerLength
      const close = findClosing(text, start, bold)
      if (close > start) {
        const children = parseInline(text.slice(start, close), options) as MarkedText[]
        const mark = { type: bold ? 'bold' : 'italic' }
        flush()
        for (const child of children) {
          const marks = [...(child.marks ?? [])]
          if (!marks.some((item) => item.type === mark.type)) marks.push(mark)
          nodes.push(marks.length ? { ...child, marks } : child)
        }
        i = close + markerLength
        continue
      }
    }
    buffer += text[i]
    i += 1
  }
  flush()
  return nodes
}

/** 纯文本 → Tiptap 文档（块级识别 + 行内解析；空行分段） */
export function textToTiptapDoc(text: string, options?: InlineParseOptions): JSONContent {
  const lines = stripDraftComments(text ?? '').split(/\r?\n/)
  const content: JSONContent[] = []
  let quote: JSONContent[] | null = null

  const flushQuote = () => {
    if (quote?.length) content.push({ type: 'blockquote', content: quote })
    quote = null
  }

  for (const raw of lines) {
    const line = raw.replace(/[ \t]+/g, ' ').trim()
    if (!line) {
      flushQuote()
      continue
    }
    if (isDuplicateChapterTitle(line)) continue
    if (isRuleLine(line)) {
      flushQuote()
      content.push({ type: 'horizontalRule' })
      continue
    }
    const heading = HEADING.exec(line)
    if (heading) {
      flushQuote()
      content.push({
        type: 'heading',
        attrs: { level: 2 },
        content: parseInline(heading[1].trim(), options),
      })
      continue
    }
    const quoted = QUOTE.exec(line)
    if (quoted) {
      if (!quote) quote = []
      quote.push({ type: 'paragraph', content: parseInline(quoted[1].trim(), options) })
      continue
    }
    flushQuote()
    content.push({ type: 'paragraph', content: parseInline(line, options) })
  }
  flushQuote()

  return { type: 'doc', content }
}

/** Tiptap 文档 → 纯文本（段落间以空行分隔，供保存摘要 / 字数统计 / AI 续写上文） */
export function tiptapDocToPlainText(doc: JSONContent | null | undefined): string {
  if (!doc) return ''
  const paragraphs: string[] = []

  function walk(node: JSONContent) {
    if (node.type === 'paragraph' || node.type === 'heading' || node.type === 'codeBlock') {
      const text = collectText(node)
      if (text.length > 0) paragraphs.push(text)
      return
    }
    if (node.type === 'text') return
    if (Array.isArray(node.content)) node.content.forEach(walk)
  }

  function collectText(node: JSONContent): string {
    if (node.type === 'text') {
      // cite 角标的占位文字不进纯文本出口（发布/阅读/RAG 与后端 ChapterText 同口径剥离）
      if ((node.marks ?? []).some((mark) => mark.type === 'cite')) return ''
      return typeof node.text === 'string' ? node.text : ''
    }
    if (node.type === 'hardBreak') return '\n'
    if (Array.isArray(node.content)) return node.content.map(collectText).join('')
    return ''
  }

  walk(doc)
  return paragraphs.join('\n\n')
}

/** 中文字数统计（汉字逐字、字母数字连续串计 1） */
export function countWords(text: string): number {
  if (!text) return 0
  const cjk = text.match(/[\u4e00-\u9fff\u3400-\u4dbf]/g)?.length ?? 0
  const words = text.match(/[a-zA-Z0-9]+/g)?.length ?? 0
  return cjk + words
}
