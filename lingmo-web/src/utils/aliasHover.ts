/**
 * 角色名悬浮卡的纯计算：从 wiki 正典页 + 别名详情建索引，再把正文切成「普通 / 命中别名」片段。
 * 只读前端数据，不改动原文；别名至少两字，长别名优先且片段互不重叠。
 */
import type { WikiPage, WikiPageDetail } from '@/api/types'

export interface AliasEntry {
  alias: string
  title: string
  summary: string
  pageId?: number
}

export interface AliasSegment {
  text: string
  entry?: AliasEntry
}

/** 一句话设定：canonical → attrs.description → attrs.personality → 标题 */
export function aliasSummary(page: WikiPage): string {
  if (page.canonical && page.canonical.trim()) return page.canonical
  const attrs = typeof page.attrs === 'string' ? safeParse(page.attrs) : page.attrs
  for (const key of ['description', 'personality', 'summary']) {
    const value = attrs?.[key]
    if (typeof value === 'string' && value.trim()) return value
  }
  return page.title ?? ''
}

function safeParse(raw: string): Record<string, unknown> | null {
  try {
    const value: unknown = JSON.parse(raw)
    return value && typeof value === 'object' ? (value as Record<string, unknown>) : null
  } catch {
    return null
  }
}

/**
 * pages：books 的角色页列表；details：pageId → getWikiPage 结果；fallback：无详情时可用的页面标题。
 * 只有 CANON 角色页参与标注，避免草稿/废弃设定误伤正文。
 */
export function buildAliasIndex(
  pages: WikiPage[],
  details: Record<number, WikiPageDetail> = {},
  fallback: WikiPage[] = [],
): AliasEntry[] {
  const byPage = new Map<number, AliasEntry[]>()
  const sources = [...pages, ...fallback]
  for (const page of sources) {
    if (page.id == null || page.status !== 'CANON' || page.entityType !== 'CHARACTER') continue
    const summary = aliasSummary(page)
    const title = page.title ?? ''
    const detailAliases = details[page.id]?.aliases ?? []
    const aliases = [...new Set([title, ...detailAliases])].filter(
      (alias) => typeof alias === 'string' && alias.trim().length >= 2,
    )
    const entries = aliases.map((alias) => ({ alias, title: title || alias, summary, pageId: page.id }))
    byPage.set(page.id, entries)
  }
  return [...byPage.values()]
    .flat()
    // 长别名优先：同位置命中更具体的那条
    .sort((a, b) => b.alias.length - a.alias.length || a.alias.localeCompare(b.alias))
}

/** 按别名切分正文；贪婪左到右取最长匹配，不回退、不重叠 */
export function segmentByAliases(text: string, entries: AliasEntry[]): AliasSegment[] {
  if (!text) return []
  const sorted = [...entries].sort((a, b) => b.alias.length - a.alias.length)
  const out: AliasSegment[] = []
  let cursor = 0
  let plain = ''

  const flushPlain = () => {
    if (plain) {
      out.push({ text: plain })
      plain = ''
    }
  }

  while (cursor < text.length) {
    let hit: AliasEntry | undefined
    for (const entry of sorted) {
      if (entry.alias.length < 2) continue
      if (text.startsWith(entry.alias, cursor)) {
        hit = entry
        break
      }
    }
    if (!hit) {
      plain += text[cursor]
      cursor += 1
      continue
    }
    flushPlain()
    out.push({ text: hit.alias, entry: hit })
    cursor += hit.alias.length
  }
  flushPlain()
  return out
}
