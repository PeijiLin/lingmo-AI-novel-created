import { describe, expect, it } from 'vitest'
import {
  chapterDomain,
  degreeByCharacter,
  edgeStateAt,
  edgeWidth,
  layoutGraph,
  neighborsOf,
  nodeRadius,
  relationTone,
  reviewFlags,
  wikiPageByCharacter,
} from '../relationGraph'
import type { CharacterRelationship, WikiPage } from '@/api/types'

function rel(patch: Partial<CharacterRelationship> = {}): CharacterRelationship {
  return { id: 1, fromCharacterId: 10, toCharacterId: 11, relationshipType: '师徒', ...patch }
}

describe('relationGraph · 章节边状态', () => {
  it('无区间为长期有效', () => {
    expect(edgeStateAt(rel(), 7)).toBe('active')
  })

  it('chapterFrom 边界含端点，之前为未来', () => {
    expect(edgeStateAt(rel({ chapterFrom: 5 }), 4)).toBe('future')
    expect(edgeStateAt(rel({ chapterFrom: 5 }), 5)).toBe('active')
  })

  it('chapterTo 边界含端点，之后为历史失效', () => {
    expect(edgeStateAt(rel({ chapterTo: 8 }), 8)).toBe('active')
    expect(edgeStateAt(rel({ chapterTo: 8 }), 9)).toBe('historical')
  })
})

describe('relationGraph · 视觉映射', () => {
  it('线宽随强度 0..9 增长并收敛越界值', () => {
    expect(edgeWidth(0)).toBe(0.8)
    expect(edgeWidth(9)).toBe(3.95)
    expect(edgeWidth(99)).toBe(3.95)
    expect(edgeWidth(-2)).toBe(0.8)
    expect(edgeWidth(undefined)).toBe(1.4)
  })

  it('关系色调：敌对 / 亲密 / 中性', () => {
    expect(relationTone('宿敌')).toBe('enemy')
    expect(relationTone('ENEMY')).toBe('enemy')
    expect(relationTone('亲属')).toBe('bond')
    expect(relationTone('师徒')).toBe('bond')
    expect(relationTone('同僚')).toBe('neutral')
    expect(relationTone(undefined)).toBe('neutral')
  })

  it('节点半径按度数放大但不超过上限', () => {
    expect(nodeRadius(0)).toBe(12)
    expect(nodeRadius(2)).toBe(15)
    expect(nodeRadius(99)).toBe(26)
  })

  it('度数统计双向，缺失端点不产生伪节点', () => {
    const degrees = degreeByCharacter([
      rel(),
      rel({ id: 2, fromCharacterId: 10, toCharacterId: 12 }),
      rel({ id: 3, fromCharacterId: 99, toCharacterId: undefined }),
    ])
    expect(degrees.get(10)).toBe(2)
    expect(degrees.get(11)).toBe(1)
    expect(degrees.get(12)).toBe(1)
    expect(degrees.get(99)).toBe(1)
    expect(degrees.size).toBe(4)
  })

  it('wiki 页映射按角色 ID，忽略非角色与废弃页', () => {
    const pages: WikiPage[] = [
      { id: 100, entityType: 'CHARACTER', entityId: 10, status: 'CANON', title: '甲' },
      { id: 101, entityType: 'LOCATION', entityId: 10, status: 'CANON' },
      { id: 102, entityType: 'CHARACTER', entityId: 11, status: 'DEPRECATED' },
    ]
    const map = wikiPageByCharacter(pages)
    expect(map.get(10)?.id).toBe(100)
    expect(map.has(11)).toBe(false)
  })
})

describe('relationGraph · 布局与聚焦', () => {
  it('布局确定性：同输入得到同坐标', () => {
    const cards = [{ id: 10 }, { id: 11 }, { id: 12 }]
    const edges = [rel(), rel({ id: 2, fromCharacterId: 10, toCharacterId: 12 })]
    expect(layoutGraph(cards, edges)).toEqual(layoutGraph(cards, edges))
    expect(layoutGraph(cards, edges)).toHaveLength(3)
  })

  it('度数最高的角色放在中心', () => {
    const cards = [{ id: 10 }, { id: 11 }, { id: 12 }, { id: 13 }]
    const edges = [
      rel(),
      rel({ id: 2, fromCharacterId: 10, toCharacterId: 12 }),
      rel({ id: 3, fromCharacterId: 10, toCharacterId: 13 }),
    ]
    const center = layoutGraph(cards, edges).find((p) => p.x === 0 && p.y === 0)
    expect(center?.id).toBe(10)
  })

  it('一跳邻居含自身且双向可达', () => {
    const edges = [rel(), rel({ id: 2, fromCharacterId: 12, toCharacterId: 10 })]
    const neighbors = neighborsOf(10, edges)
    expect([...neighbors].sort()).toEqual([10, 11, 12].sort())
  })

  it('章节上限取章节数与关系区间的最大值且至少为 1', () => {
    expect(chapterDomain(12, [rel({ chapterTo: 20 }), rel({ chapterFrom: 30 })])).toBe(30)
    expect(chapterDomain(0, [])).toBe(1)
  })
})

describe('relationGraph · 冲突标记', () => {
  it('按角色聚合冲突与待证断言数量，忽略无角色归属的条目', () => {
    const flags = reviewFlags([
      { characterId: 10 },
      { characterId: 10 },
      { characterId: 11 },
      { characterId: undefined },
    ])
    expect(flags.get(10)).toBe(2)
    expect(flags.get(11)).toBe(1)
    expect(flags.has(0)).toBe(false)
  })
})
