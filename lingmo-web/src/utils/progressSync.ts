/**
 * 阅读进度/批注云同步（C4）：
 * - 进度：本地（localStorage）与云端按 updatedAt 取新合并；本地较新或云端缺失时上行；
 * - 读完标记只进不退：本地或云端任一已盖章即为已读完，缺失的一侧补齐；
 * - 批注：按 clientId 幂等合并（云端缺失的并入本地，纯本地的上行）；
 * - 未登录或接口失败时全部静默降级为纯本地模式，绝不打扰阅读。
 */
import {
  deleteCloudAnnotation,
  getBookProgress,
  listCloudAnnotations,
  saveBookProgress,
  upsertCloudAnnotation,
} from '@/api/progress'
import { isAuthenticated } from '@/utils/token'
import {
  getLatestEntry,
  setEntry,
  type ReadingEntry,
  type ReadingProgressMap,
} from './readingProgress'
import {
  listAnnotations,
  mergeCloudAnnotations,
  type Annotation,
} from './annotations'
import { markFinished as markFinishedEntry, type FinishedMap } from './readingFinish'

export interface CloudProgress {
  chapterId: number
  scrollY: number
  finishedAt: number | null
  updatedAt: number
}

/** 纯合并决策：本地条目与云端记录取新；时间相等归云端（云端是服务端时钟写入的 updatedAt） */
export function mergeProgress(
  local: ReadingEntry | undefined,
  cloud: CloudProgress | null | undefined,
): { entry: ReadingEntry | undefined; upload: boolean } {
  if (!cloud) {
    return { entry: local, upload: local != null }
  }
  const cloudEntry: ReadingEntry = {
    chapterId: cloud.chapterId,
    scrollY: cloud.scrollY,
    updatedAt: cloud.updatedAt,
  }
  if (!local || cloud.updatedAt >= local.updatedAt) {
    return { entry: cloudEntry, upload: false }
  }
  return { entry: local, upload: true }
}

/** 进入阅读器时拉云端与本地合并；返回合并后的进度图与读完图（调用方负责写回本地存储） */
export async function syncProgressFromCloud(
  bookId: number,
  localMap: ReadingProgressMap,
  finishedMap: FinishedMap,
): Promise<{ map: ReadingProgressMap; finishedMap: FinishedMap }> {
  if (!isAuthenticated()) return { map: localMap, finishedMap }
  try {
    const cloud = await getBookProgress(bookId)
    const localLatest = getLatestEntry(localMap, bookId)
    const localFinishedAt = finishedMap[bookId] ?? null
    const cloudProgress: CloudProgress | null = cloud
      ? {
          chapterId: cloud.chapterId ?? 0,
          scrollY: cloud.scrollY ?? 0,
          finishedAt: cloud.finishedAt ?? null,
          updatedAt: cloud.updatedAt ?? 0,
        }
      : null
    const { entry, upload } = mergeProgress(localLatest, cloudProgress)
    let map = localMap
    if (entry && (cloudProgress || entry !== localLatest)) {
      map = setEntry(localMap, bookId, entry)
    }
    // 读完标记取并集：任一侧盖章即视为已读完（时间取较早盖章方，但本地图只认有无，保留较早秒即可）
    const finishedAt = cloudProgress?.finishedAt ?? localFinishedAt
    const mergedFinished = finishedAt != null ? markFinishedEntry(finishedMap, bookId, finishedAt) : finishedMap
    const needFinishedUpload = localFinishedAt != null && !(cloudProgress?.finishedAt != null)
    if (entry && (upload || needFinishedUpload)) {
      await saveBookProgress(bookId, {
        chapterId: entry.chapterId,
        scrollY: entry.scrollY,
        finished: finishedAt != null,
      }).catch(() => undefined)
    }
    return { map, finishedMap: mergedFinished }
  } catch {
    return { map: localMap, finishedMap }
  }
}

const uploadTimers = new Map<number, ReturnType<typeof setTimeout>>()

/** 阅读中保存进度：防抖 800ms 上行最后一次（失败静默，下次保存会再试） */
export function scheduleProgressUpload(bookId: number, entry: ReadingEntry, finished: boolean): void {
  if (!isAuthenticated()) return
  const existing = uploadTimers.get(bookId)
  if (existing) clearTimeout(existing)
  const timer = setTimeout(() => {
    uploadTimers.delete(bookId)
    void saveBookProgress(bookId, {
      chapterId: entry.chapterId,
      scrollY: entry.scrollY,
      finished,
    }).catch(() => undefined)
  }, 800)
  uploadTimers.set(bookId, timer)
}

/** 进入阅读器时合并批注：云端缺失的并入本地，纯本地的逐条上行（单条失败不影响其余） */
export async function syncAnnotationsFromCloud(bookId: number): Promise<void> {
  if (!isAuthenticated()) return
  try {
    const cloud = await listCloudAnnotations(bookId)
    const cloudIds = new Set<string>()
    const incoming: Annotation[] = []
    for (const item of cloud ?? []) {
      if (!item?.clientId) continue
      cloudIds.add(item.clientId)
      incoming.push({
        id: item.clientId,
        bookId: item.bookId ?? bookId,
        chapterId: item.chapterId ?? 0,
        quote: item.quote ?? '',
        note: item.note ?? '',
        createdAt: item.createdAt ?? 0,
      })
    }
    mergeCloudAnnotations(incoming)
    for (const ann of listAnnotations(bookId)) {
      if (!cloudIds.has(ann.id)) {
        await uploadAnnotationCloud(ann).catch(() => undefined)
      }
    }
  } catch {
    /* 静默降级纯本地 */
  }
}

export async function uploadAnnotationCloud(ann: Annotation): Promise<void> {
  if (!isAuthenticated()) return
  await upsertCloudAnnotation(ann.bookId, {
    clientId: ann.id,
    chapterId: ann.chapterId,
    quote: ann.quote,
    note: ann.note,
  })
}

export async function deleteAnnotationCloud(bookId: number, clientId: string): Promise<void> {
  if (!isAuthenticated()) return
  await deleteCloudAnnotation(bookId, clientId).catch(() => undefined)
}
