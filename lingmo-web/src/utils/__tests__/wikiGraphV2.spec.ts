import { describe, expect, it, beforeEach } from 'vitest'
import {
  buildChapterIndex,
  loadChapterIndex,
  filterGraphByChapter,
  buildContextSnippet,
  setPendingContext,
  consumePendingContext,
} from '../wikiGraphV2'
import type { WikiAnchor, WikiPage, WikiGraphData, WikiGraphNode, WikiGraphEdge } from '@/api/types'

const pages: WikiPage[] = [
  { id: 1, entityType: 'CHARACTER', title: '甲', status: 'CANON' },
  { id: 2, entityType: 'LOCATION', title: '青云山', status: 'CANON' },
]

describe('wikiGraphV2 · buildChapterIndex', () => {
  it('按章号聚合 pageId，忽略无效章号与无效 pageId', () => {
    const anchors: WikiAnchor[] = [
      { pageId: 1, chapterNum: 2 },
      { pageId: 1, chapterNum: 2 },
      { pageId: 2, chapterNum: 3 },
      { pageId: 2, sourceId: 3, sourceType: 'CHAPTER' }, // 无 chapterNum，不可映射
      { chapterNum: 4 }, // 无 pageId
      { pageId: 99, chapterNum: 1 }, // pageId 不在 pages 中，仍计入 pageId 集合
    ]
    const index = buildChapterIndex(pages, anchors)
    expect(index.get(1)).toEqual(new Set([99]))
    expect(index.get(2)).toEqual(new Set([1]))
    expect(index.get(3)).toEqual(new Set([2]))
    expect(index.has(4)).toBe(false)
    expect(index.size).toBe(3)
  })

  it('空 anchors 返回空 Map', () => {
    expect(buildChapterIndex(pages, []).size).toBe(0)
  })
})

describe('wikiGraphV2 · filterGraphByChapter', () => {
  const data: WikiGraphData = {
    nodes: [
      { id: 1, pageId: 1, title: '甲', entityType: 'CHARACTER' },
      { id: 2, pageId: 2, title: '青云山', entityType: 'LOCATION' },
      { id: 3, pageId: 3, title: '乙', entityType: 'CHARACTER' },
    ],
    edges: [
      { from: 1, to: 2, relationType: 'LOCATION', source: 'WIKI' },
      { from: 1, to: 3, relationType: 'ALLY', source: 'RELATIONSHIP' },
    ],
  }

  it('chapter 为 null 时原样返回（按引用相等）', () => {
    expect(filterGraphByChapter(data, null, true, new Set([1]))).toBe(data)
  })

  it('onlyCurrent=false 时不过滤', () => {
    expect(filterGraphByChapter(data, 2, false, new Set())).toBe(data)
  })

  it('onlyCurrent=true 时只留本章出现的节点及两端都在结果集内的边', () => {
    const present = new Set([1, 2])
    const out = filterGraphByChapter(data, 2, true, present)
    expect(out.nodes.map((n) => n.id)).toEqual([1, 2])
    expect(out.edges).toEqual([{ from: 1, to: 2, relationType: 'LOCATION', source: 'WIKI' }])
  })

  it('本章无出现的节点时返回空图（不崩）', () => {
    const out = filterGraphByChapter(data, 99, true, new Set())
    expect(out.nodes).toEqual([])
    expect(out.edges).toEqual([])
  })
})

describe('wikiGraphV2 · buildContextSnippet', () => {
  it('2 个节点 + 1 条边生成「本章关系上下文」文本', () => {
    const selected: WikiGraphNode[] = [
      { id: 1, pageId: 1, title: '甲', entityType: 'CHARACTER' },
      { id: 2, pageId: 2, title: '青云山', entityType: 'LOCATION' },
    ]
    const edges: WikiGraphEdge[] = [{ from: 1, to: 2, relationType: '常驻', source: 'WIKI' }]
    const snippet = buildContextSnippet(selected, edges)
    expect(snippet).toContain('本章关系上下文')
    expect(snippet).toContain('甲')
    expect(snippet).toContain('青云山')
    expect(snippet).toContain('常驻')
  })

  it('无选中节点返回空串；不在选中集合内的边不包含', () => {
    expect(buildContextSnippet([], [])).toBe('')
    const snippet = buildContextSnippet(
      [{ id: 1, title: '甲' }],
      [{ from: 1, to: 9, relationType: '敌对' }],
    )
    expect(snippet).not.toContain('敌对')
  })
})

describe('wikiGraphV2 · loadChapterIndex', () => {
  it('批量取 anchors 限流，单页失败不影响其他页，总页上限 60', async () => {
    const manyPages: WikiPage[] = Array.from({ length: 70 }, (_, i) => ({ id: i + 1, title: `p${i}` }))
    const seen: number[] = []
    let inFlight = 0
    let maxInFlight = 0
    const fetchAnchors = async (pageId: number): Promise<WikiAnchor[]> => {
      seen.push(pageId)
      inFlight += 1
      maxInFlight = Math.max(maxInFlight, inFlight)
      await new Promise((r) => setTimeout(r, 1))
      inFlight -= 1
      if (pageId === 2) throw new Error('single page failed')
      return [{ pageId, chapterNum: pageId === 1 ? 3 : 0 }]
    }
    const index = await loadChapterIndex(manyPages, fetchAnchors)
    expect(seen.length).toBe(60) // 总页上限
    expect(maxInFlight).toBeLessThanOrEqual(6) // 并发上限
    expect(index.get(3)).toEqual(new Set([1])) // 单页失败不影响其他页；无效章号忽略
  })
})

describe('wikiGraphV2 · pending context handoff', () => {
  beforeEach(() => sessionStorage.clear())

  it('写入后可读一次，第二次为 null', () => {
    setPendingContext('本章关系上下文：甲 —[常驻]— 青云山')
    expect(consumePendingContext()).toBe('本章关系上下文：甲 —[常驻]— 青云山')
    expect(consumePendingContext()).toBeNull()
  })

  it('损坏数据返回 null', () => {
    sessionStorage.setItem('novel_graph_context', 'not json at all')
    expect(consumePendingContext()).toBeNull()
  })
})
