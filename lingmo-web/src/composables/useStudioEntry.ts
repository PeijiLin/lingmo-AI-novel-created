/**
 * 旧创作台入口（/creator/:id）到章节创作台的跳转编排：
 * 拉取该书整书任务 → 选出落点 → 路由替换。整书能力未启用或查询失败时保持旧创作台。
 */
import { getBookRun, listBookRuns } from '@/api/wholeBook'
import { pickStudioEntry, type StudioRunChapters } from '@/utils/studioEntry'

interface EntryRoute {
  query: Record<string, unknown>
}

interface EntryRouter {
  replace(to: {
    name: string
    params: { bookId: number; runId: number; chapterKey: string }
  }): Promise<unknown> | unknown
}

export function useStudioEntry(bookId: number, route: EntryRoute, router: EntryRouter) {
  /**
   * @param chapters create_book 草稿（用于把 ?chapter={id} 映射为章序）
   * @return 是否已跳转
   */
  async function redirectToStudio(
    chapters: Array<{ id?: number; number?: number }> = [],
  ): Promise<boolean> {
    if (route.query.wholebook === '1') return false
    try {
      const runs = await listBookRuns(bookId, 5)
      if (!runs?.length) return false
      const requested = Number(route.query.chapter)
      const requestedOrdinal =
        Number.isFinite(requested) && requested > 0
          ? chapters.find((chapter) => chapter.id === requested)?.number ?? null
          : null
      const entries: StudioRunChapters[] = []
      // 已取消的任务只在没有其他任务时兜底，不优先把作者带进作废任务。
      const ordered = [...runs].sort(
        (a, b) => Number(a.status === 'CANCELLED') - Number(b.status === 'CANCELLED'),
      )
      for (const summary of ordered) {
        const detail = await getBookRun(bookId, summary.id)
        entries.push({ runId: summary.id, chapters: detail?.chapters ?? [] })
      }
      const entry = pickStudioEntry(entries, requestedOrdinal)
      if (!entry) return false
      await router.replace({
        name: 'chapterStudio',
        params: { bookId, runId: entry.runId, chapterKey: entry.chapterKey },
      })
      return true
    } catch {
      return false
    }
  }

  return { redirectToStudio }
}
