/**
 * 旧创作台入口（/creator/:id）到章节创作台（/studio/...）的落点选择。
 *
 * 规则：
 * - 指定章序（来自 ?chapter= 的草稿章号）在任一任务范围内时，优先进入该章；
 * - 否则按任务顺序找第一个有内容状态的章（READY > RUNNING > NEEDS_ATTENTION > ADOPTED）；
 * - 全部待写时退回第一个任务的首章，保证仍能进入新界面；
 * - 没有任务或任务无章节时返回 null（保持旧创作台）。
 */
export interface StudioRunChapters {
  runId: number
  chapters: Array<{ chapterKey: string; ordinal: number; status: string }>
}

export interface StudioEntry {
  runId: number
  chapterKey: string
}

const PREFERRED = ['READY', 'RUNNING', 'NEEDS_ATTENTION', 'ADOPTED'] as const

export function pickStudioEntry(
  runs: StudioRunChapters[] | null | undefined,
  requestedOrdinal?: number | null,
): StudioEntry | null {
  let fallback: StudioEntry | null = null
  for (const run of runs ?? []) {
    const items = run?.chapters ?? []
    if (!items.length) continue
    fallback ??= { runId: run.runId, chapterKey: items[0].chapterKey }
    if (requestedOrdinal != null) {
      const match = items.find((chapter) => chapter.ordinal === requestedOrdinal)
      if (match) return { runId: run.runId, chapterKey: match.chapterKey }
    }
    for (const status of PREFERRED) {
      const target = items.find((chapter) => chapter.status === status)
      if (target) return { runId: run.runId, chapterKey: target.chapterKey }
    }
  }
  return fallback
}
