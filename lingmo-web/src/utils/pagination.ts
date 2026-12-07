import type { Page } from '@/api/types'

/**
 * 分页拉取全部记录（L7）：替代「大 pageSize 一次拉全量」的固定上限写法。
 * 终止条件：累计达到 total、达到 pages 上限、或返回空页；total 缺失/为 0 时以单页为准。
 */
export async function fetchAllPages<T>(
  fetchPage: (pageNum: number, pageSize: number) => Promise<Page<T>>,
  pageSize = 200,
): Promise<T[]> {
  const all: T[] = []
  let pageNum = 1
  for (;;) {
    const page = await fetchPage(pageNum, pageSize)
    const records = page.records ?? []
    all.push(...records)
    if (records.length === 0) break
    const total = page.total ?? 0
    if (total > 0 && all.length >= total) break
    if (total <= 0) break
    if (page.pages != null && pageNum >= page.pages) break
    pageNum++
  }
  return all
}
