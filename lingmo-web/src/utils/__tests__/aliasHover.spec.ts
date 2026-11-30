import { describe, expect, it } from 'vitest'
import type { WikiPage, WikiPageDetail } from '@/api/types'
import { aliasSummary, buildAliasIndex, segmentByAliases } from '../aliasHover'

const page: WikiPage = {
  id: 100,
  entityType: 'CHARACTER',
  title: '李三',
  canonical: '持剑的游侠',
  status: 'CANON',
}

describe('aliasHover · 别名索引', () => {
  it('只收录正典角色页，别名至少两字且去重', () => {
    const details: Record<number, WikiPageDetail> = {
      100: { page, aliases: ['李三', '三郎', '李', '李三'] },
    }
    const entries = buildAliasIndex([page], details, [page])
    expect(entries.map((e) => e.alias).sort()).toEqual(['三郎', '李三'])
    expect(entries[0].summary).toBe('持剑的游侠')
  })

  it('摘要回退到 attrs 或标题', () => {
    const p = { ...page, canonical: undefined, attrs: { description: '眉间有旧疤' } }
    expect(aliasSummary(p)).toBe('眉间有旧疤')
    expect(aliasSummary({ id: 1, title: '王五' })).toBe('王五')
  })
})

describe('aliasHover · 正文标注', () => {
  const entries = [
    { alias: '李三', title: '李三', summary: '持剑的游侠' },
    { alias: '三郎', title: '李三', summary: '持剑的游侠' },
    { alias: '王五', title: '王五', summary: '书生' },
  ]

  it('长别名优先，互不重叠', () => {
    const segments = segmentByAliases('李三遇见三郎，王五在旁。', entries)
    expect(segments.filter((s) => s.entry).map((s) => s.text)).toEqual(['李三', '三郎', '王五'])
    expect(segments.map((s) => s.text).join('')).toBe('李三遇见三郎，王五在旁。')
  })

  it('单字别名不标注', () => {
    const segments = segmentByAliases('李三的剑', [{ alias: '剑', title: '剑', summary: '' }])
    expect(segments.some((s) => s.entry)).toBe(false)
  })

  it('无别名时原样返回', () => {
    expect(segmentByAliases('正文', [])).toEqual([{ text: '正文' }])
  })
})
