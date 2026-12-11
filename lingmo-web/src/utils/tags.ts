/** 作品标签的文本框解析/回填（B5）：逗号（中英文）分隔，逐项 trim、丢弃空白、按序去重。 */

export function parseTagsInput(text: string | null | undefined): string[] {
  if (!text) return []
  const seen = new Set<string>()
  const tags: string[] = []
  for (const part of text.split(/[,，]/)) {
    const tag = part.trim()
    if (!tag || seen.has(tag)) continue
    seen.add(tag)
    tags.push(tag)
  }
  return tags
}

export function formatTagsInput(tags: string[] | null | undefined): string {
  return (tags ?? []).filter((t) => t?.trim()).join('，')
}
