/**
 * 世界关系图 v2（P2 切片 A）：章节出现索引、章节过滤、关系上下文与带入写作的 sessionStorage 交接。
 * 纯函数，不触碰网络；缺失字段一律安全降级，不抛异常。
 */
import type { WikiAnchor, WikiGraphData, WikiGraphEdge, WikiGraphNode, WikiPage } from '@/api/types'

/** sessionStorage 交接键：关系谱 → 创作台的「带入本章上下文」 */
export const PENDING_CONTEXT_KEY = 'novel_graph_context'

/**
 * 按章号聚合出场 pageId。chapterNum 必须是正有限整数，pageId 必须有限；
 * anchor 本身不要求 pageId 在 pages 中存在（无正典页的出场不参与图谱但保留章信息）。
 * 返回 Map<chapterNum, Set<pageId>>；`pages` 参数仅用于类型契约，未参与过滤。
 */
export function buildChapterIndex(_pages: WikiPage[], anchors: WikiAnchor[]): Map<number, Set<number>> {
  const index = new Map<number, Set<number>>()
  for (const anchor of anchors) {
    const chapterNum = anchor.chapterNum
    if (typeof chapterNum !== 'number' || !Number.isFinite(chapterNum) || chapterNum <= 0) continue
    const pageId = anchor.pageId
    if (typeof pageId !== 'number' || !Number.isFinite(pageId)) continue
    const bucket = index.get(chapterNum) ?? new Set<number>()
    bucket.add(pageId)
    index.set(chapterNum, bucket)
  }
  return index
}

/** anchors 批量装载约束：总页上限 + 并发上限，单页失败静默跳过 */
export const ANCHOR_MAX_PAGES = 60
export const ANCHOR_CONCURRENCY = 6

/**
 * 为一批页批量拉取 anchors 并构建章节索引。`fetchAnchors(pageId)` 单页失败不影响其他页。
 */
export async function loadChapterIndex(
  pages: WikiPage[],
  fetchAnchors: (pageId: number) => Promise<WikiAnchor[]>,
): Promise<Map<number, Set<number>>> {
  const slice = pages.filter((p) => p.id != null).slice(0, ANCHOR_MAX_PAGES)
  const collected: WikiAnchor[] = []
  let cursor = 0
  async function worker() {
    while (cursor < slice.length) {
      const page = slice[cursor++]
      try {
        const anchors = await fetchAnchors(page.id!)
        for (const anchor of anchors ?? []) {
          collected.push({ ...anchor, pageId: anchor.pageId ?? page.id })
        }
      } catch {
        /* 单页失败不影响其他页 */
      }
    }
  }
  const workers = Array.from({ length: Math.min(ANCHOR_CONCURRENCY, slice.length) }, worker)
  await Promise.all(workers)
  return buildChapterIndex(slice, collected)
}

/**
 * 「只看本章」过滤：只保留当前章 anchors 命中的节点，以及两端都保留的边。
 * `chapter === null` 或 `onlyCurrent=false` 时原样返回（引用相等，供调用方跳过重算）。
 */
export function filterGraphByChapter(
  data: WikiGraphData,
  chapter: number | null,
  onlyCurrent: boolean,
  presentIds: Set<number>,
): WikiGraphData {
  if (chapter === null || !onlyCurrent) return data
  const nodes = data.nodes.filter((node) => node.id != null && presentIds.has(node.id))
  const kept = new Set<number>()
  for (const node of nodes) if (node.id != null) kept.add(node.id)
  const edges = data.edges.filter(
    (edge) => edge.from != null && edge.to != null && kept.has(edge.from) && kept.has(edge.to),
  )
  return { nodes, edges }
}

function titleOf(node: WikiGraphNode): string {
  return node.title?.trim() || '未命名'
}

/**
 * 生成「本章关系上下文」文本，供带入创作台。只包含两端都被选中的边；无选中返回空串。
 */
export function buildContextSnippet(selected: WikiGraphNode[], edges: WikiGraphEdge[]): string {
  if (selected.length === 0) return ''
  const kept = new Set<number>()
  for (const node of selected) if (node.id != null) kept.add(node.id)
  const lines: string[] = selected.map((node) => {
    const type = node.entityType ? `（${node.entityType}）` : ''
    return `- ${titleOf(node)}${type}`
  })
  const relations = edges.filter(
    (edge) => edge.from != null && edge.to != null && kept.has(edge.from) && kept.has(edge.to),
  )
  const byId = new Map<number, WikiGraphNode>()
  for (const node of selected) if (node.id != null) byId.set(node.id, node)
  const relationLines = relations.map((edge) => {
    const from = titleOf(byId.get(edge.from!) ?? {})
    const to = titleOf(byId.get(edge.to!) ?? {})
    const type = edge.relationType?.trim() || '相关'
    const desc = edge.description?.trim() ? `：${edge.description.trim()}` : ''
    return `- ${from} —[${type}]— ${to}${desc}`
  })
  return [
    '本章关系上下文',
    '涉及实体：',
    ...lines,
    ...(relationLines.length ? ['关系：', ...relationLines] : []),
  ].join('\n')
}

export function setPendingContext(text: string): void {
  try {
    sessionStorage.setItem(PENDING_CONTEXT_KEY, JSON.stringify({ text }))
  } catch {
    /* 无 sessionStorage / 超额时静默降级 */
  }
}

export function consumePendingContext(): string | null {
  try {
    const raw = sessionStorage.getItem(PENDING_CONTEXT_KEY)
    if (raw == null) return null
    sessionStorage.removeItem(PENDING_CONTEXT_KEY)
    const parsed: unknown = JSON.parse(raw)
    if (parsed && typeof parsed === 'object' && typeof (parsed as { text?: unknown }).text === 'string') {
      return (parsed as { text: string }).text
    }
    return null
  } catch {
    try {
      sessionStorage.removeItem(PENDING_CONTEXT_KEY)
    } catch {
      /* ignore */
    }
    return null
  }
}
