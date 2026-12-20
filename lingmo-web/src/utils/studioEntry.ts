/**
 * 章节创作台入口（/creator/:id）的落点选择。
 *
 * 规则：
 * - 指定 chapterKey 时优先在所有任务中精确命中；
 * - 指定章序（来自 ?chapter= 的草稿章号或章序）时跨任务命中；
 * - 否则按状态优先 READY > RUNNING > NEEDS_ATTENTION > ADOPTED 选章；
 * - 全部待写时退回第一个任务的首章；没有任务或章节时返回 null（回退旧创作台）。
 */
export interface StudioRunChapters {
  runId: number
  chapters: Array<{ chapterKey: string; ordinal: number; status: string }>
}

export interface StudioEntry {
  runId: number
  chapterKey: string
}

export interface StudioEntryRequest {
  ordinal?: number | null
  chapterKey?: string | null
}

const PREFERRED = ['READY', 'RUNNING', 'NEEDS_ATTENTION', 'ADOPTED'] as const

export function pickStudioEntry(
  runs: StudioRunChapters[] | null | undefined,
  requested?: StudioEntryRequest | null,
): StudioEntry | null {
  const list = runs ?? []
  if (requested?.chapterKey) {
    for (const run of list) {
      const hit = run.chapters?.find((chapter) => chapter.chapterKey === requested.chapterKey)
      if (hit) return { runId: run.runId, chapterKey: hit.chapterKey }
    }
  }
  if (requested?.ordinal != null) {
    for (const run of list) {
      const hit = run.chapters?.find((chapter) => chapter.ordinal === requested.ordinal)
      if (hit) return { runId: run.runId, chapterKey: hit.chapterKey }
    }
  }
  for (const status of PREFERRED) {
    for (const run of list) {
      const hit = run.chapters?.find((chapter) => chapter.status === status)
      if (hit) return { runId: run.runId, chapterKey: hit.chapterKey }
    }
  }
  for (const run of list) {
    const first = run.chapters?.[0]
    if (first) return { runId: run.runId, chapterKey: first.chapterKey }
  }
  return null
}
