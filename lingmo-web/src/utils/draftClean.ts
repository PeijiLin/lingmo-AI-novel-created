/**
 * 正文内部标记与标题行的共用清洗规则。
 * tiptap 解析器（结构）与纯文本出口（draftText / 后端 DraftTextSanitizer）共用同一口径，
 * 避免「解析保留、出口剥除」两套规则分叉（共享样例见 shared/format-cases.json）。
 */
export const COMPLETE_COMMENT = /<!--[\s\S]*?-->/g
export const CHAPTER_TITLE = /^第[一二三四五六七八九十百千零〇两0-9]+[章节回卷部篇].{0,30}$/

/** 删除完整 HTML 注释、未闭合注释与跨 chunk 的半截 "<" / "<!" / "<!-" 尾巴 */
export function stripDraftComments(text: string): string {
  if (!text) return text
  let out = text.replace(COMPLETE_COMMENT, '')
  const unclosed = out.lastIndexOf('<!--')
  if (unclosed >= 0 && out.indexOf('-->', unclosed) < 0) {
    out = out.slice(0, unclosed)
  } else {
    const partial = out.match(/<(!|-){0,2}$/)
    if (partial) out = out.slice(0, out.length - partial[0].length)
  }
  return out
}

/** 独立行分隔线（仅 3+ 个 "-" 视为水平线） */
export function isRuleLine(line: string): boolean {
  return /^\s{0,3}-{3,}\s*$/.test(line)
}

/** 行首引用前缀（纯文本口径时剥除） */
export function stripQuotePrefix(line: string): string {
  return line.replace(/^\s{0,3}>\s?/, '')
}

/** 去掉行首标题与强调标记（纯文本口径）；[wiki:id] 引文标记一并剥离 */
export function stripInlineMarkers(line: string): string {
  return line
    .replace(/^\s{0,3}#{1,6}\s+/, '')
    .replace(/\*\*([^*]+?)\*\*/g, '$1')
    .replace(/\*([^*\n]+?)\*/g, '$1')
    .replace(/\[wiki:\d+\]/g, '')
}

/** 纯文本出口的一行：剥引用/标题/强调标记 */
export function plainLine(line: string): string {
  return stripInlineMarkers(stripQuotePrefix(line))
}

/** 带标记的章节标题行（Outline 已单独存）在正文里丢弃 */
export function isDuplicateChapterTitle(line: string): boolean {
  const stripped = stripInlineMarkers(line)
  return stripped !== line && CHAPTER_TITLE.test(stripped.trim())
}
