/**
 * 人物关系谱的纯计算：章节边状态、视觉映射、稳定布局与聚焦。
 * 数据取自 character_cards + character_relationships（含 intensity / chapterFrom / chapterTo），
 * 不依赖后端新接口；布局只算一次，章节滑杆只改变边的呈现，节点不重排。
 */
import type { CharacterRelationship, WikiPage } from '@/api/types'

export type EdgeState = 'active' | 'historical' | 'future'
export type RelationTone = 'enemy' | 'bond' | 'neutral'

/** 节点/边的视图模型，由页面装配后交给 RelationGraph 展示 */
export interface RelationNodeView {
  id: number
  name: string
  x: number
  y: number
  degree: number
  synced: boolean
}

export interface RelationEdgeView {
  id?: number
  from: number
  to: number
  state: EdgeState
  intensity?: number
  type?: string
  description?: string
}

export interface GraphPoint {
  id: number
  x: number
  y: number
}

/** 闭区间判定：未来边隐藏，失效边虚线，其余实线 */
export function edgeStateAt(edge: CharacterRelationship, chapter: number): EdgeState {
  if (edge.chapterFrom != null && chapter < edge.chapterFrom) return 'future'
  if (edge.chapterTo != null && chapter > edge.chapterTo) return 'historical'
  return 'active'
}

/** 强度 0–9 映射到线宽 0.8–3.95px；缺失强度用中性宽度 */
export function edgeWidth(intensity?: number): number {
  if (intensity == null || !Number.isFinite(intensity)) return 1.4
  const clamped = Math.min(9, Math.max(0, intensity))
  return Math.round((0.8 + clamped * 0.35) * 100) / 100
}

/** 线色只按关系语义分；虚线专属于「历史失效」，避免语义撞车 */
export function relationTone(type?: string): RelationTone {
  const value = (type ?? '').toLowerCase()
  if (/敌|仇|enemy|hostile|rival/.test(value)) return 'enemy'
  if (/亲|情|爱|友|师徒|family|romance|friend|mentor/.test(value)) return 'bond'
  return 'neutral'
}

/** 节点尺寸用关系度数代理（character_cards 无主角/配角字段） */
export function degreeByCharacter(edges: CharacterRelationship[]): Map<number, number> {
  const degrees = new Map<number, number>()
  for (const edge of edges) {
    for (const id of [edge.fromCharacterId, edge.toCharacterId]) {
      if (id == null) continue
      degrees.set(id, (degrees.get(id) ?? 0) + 1)
    }
  }
  return degrees
}

export function nodeRadius(degree: number): number {
  return Math.min(26, 12 + Math.max(0, degree) * 1.5)
}

/**
 * 确定性环形布局：度数最高者居中，其余按度数降序铺在外圈（每圈 10 个）。
 * 只依赖角色集合与全量关系，与滑杆章号无关。
 */
export function layoutGraph(
  cards: Array<{ id?: number }>,
  edges: CharacterRelationship[],
): GraphPoint[] {
  const degrees = degreeByCharacter(edges)
  const ids = cards.map((card) => card.id).filter((id): id is number => id != null)
  if (ids.length === 0) return []

  const sorted = [...ids].sort(
    (a, b) => (degrees.get(b) ?? 0) - (degrees.get(a) ?? 0) || a - b,
  )
  const points: GraphPoint[] = [{ id: sorted[0], x: 0, y: 0 }]
  const rest = sorted.slice(1)
  const perRing = 10
  for (let i = 0; i < rest.length; i += 1) {
    const ring = Math.floor(i / perRing) + 1
    const ringStart = (ring - 1) * perRing
    const count = Math.min(perRing, rest.length - ringStart)
    // 半步相位偏移：2 个外节点时横向铺开，避免与小图中心节点叠成一条竖线
    const angle = (Math.PI * 2 * (i - ringStart)) / count - Math.PI / 2 + Math.PI / count
    const radius = 105 * ring
    points.push({
      id: rest[i],
      x: Math.round(Math.cos(angle) * radius * 10) / 10,
      y: Math.round(Math.sin(angle) * radius * 10) / 10,
    })
  }
  return points
}

/** 一跳邻居（含自身，双向可达） */
export function neighborsOf(id: number, edges: CharacterRelationship[]): Set<number> {
  const neighbors = new Set<number>([id])
  for (const edge of edges) {
    if (edge.fromCharacterId === id && edge.toCharacterId != null) neighbors.add(edge.toCharacterId)
    if (edge.toCharacterId === id && edge.fromCharacterId != null) neighbors.add(edge.fromCharacterId)
  }
  return neighbors
}

/** 滑杆上限：章节稿数、关系区间边界取最大，至少为 1 */
export function chapterDomain(chapterCount: number, edges: CharacterRelationship[]): number {
  let max = Math.max(1, chapterCount)
  for (const edge of edges) {
    if (edge.chapterFrom != null) max = Math.max(max, edge.chapterFrom)
    if (edge.chapterTo != null) max = Math.max(max, edge.chapterTo)
  }
  return max
}

/** 按角色 ID 聚合人审待办数量（冲突 + 待证断言），忽略没有角色归属的条目 */
export function reviewFlags(items: Array<{ characterId?: number }>): Map<number, number> {
  const flags = new Map<number, number>()
  for (const item of items) {
    if (item.characterId == null || item.characterId <= 0) continue
    flags.set(item.characterId, (flags.get(item.characterId) ?? 0) + 1)
  }
  return flags
}

/** 角色 ID → 正典页映射（同一角色多页时取第一张非废弃页） */
export function wikiPageByCharacter(pages: WikiPage[]): Map<number, WikiPage> {
  const map = new Map<number, WikiPage>()
  for (const page of pages) {
    if (page.entityType !== 'CHARACTER' || page.entityId == null || page.status === 'DEPRECATED') continue
    if (!map.has(page.entityId)) map.set(page.entityId, page)
  }
  return map
}
