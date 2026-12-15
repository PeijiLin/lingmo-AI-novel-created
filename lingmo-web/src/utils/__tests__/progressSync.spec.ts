import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const progressApi = vi.hoisted(() => ({
  getBookProgress: vi.fn(),
  saveBookProgress: vi.fn(),
  listCloudAnnotations: vi.fn(),
  upsertCloudAnnotation: vi.fn(),
  deleteCloudAnnotation: vi.fn(),
}))
vi.mock('@/api/progress', () => progressApi)
vi.mock('@/utils/token', () => ({ isAuthenticated: () => true, getUserId: () => null }))

import {
  mergeProgress,
  scheduleProgressUpload,
  syncAnnotationsFromCloud,
  syncProgressFromCloud,
} from '../progressSync'
import { progressKey, type ReadingEntry } from '../readingProgress'
import { addAnnotation, listAnnotations } from '../annotations'

const localEntry: ReadingEntry = { chapterId: 11, scrollY: 100, updatedAt: 1000 }

describe('mergeProgress 按 updatedAt 取新', () => {
  it('无云端记录时保留本地并标记待上传', () => {
    expect(mergeProgress(localEntry, null)).toEqual({ entry: localEntry, upload: true })
    expect(mergeProgress(undefined, null)).toEqual({ entry: undefined, upload: false })
  })

  it('云端更新时取云端且不上行', () => {
    const cloud = { chapterId: 12, scrollY: 300, finishedAt: null, updatedAt: 2000 }
    const merged = mergeProgress(localEntry, cloud)
    expect(merged.upload).toBe(false)
    expect(merged.entry).toEqual({ chapterId: 12, scrollY: 300, updatedAt: 2000 })
  })

  it('本地更新时保留本地并上行，时间相等归云端', () => {
    const older = { chapterId: 12, scrollY: 300, finishedAt: null, updatedAt: 500 }
    expect(mergeProgress(localEntry, older)).toEqual({ entry: localEntry, upload: true })

    const equal = { chapterId: 13, scrollY: 0, finishedAt: null, updatedAt: 1000 }
    expect(mergeProgress(localEntry, equal).entry?.chapterId).toBe(13)
  })
})

describe('syncProgressFromCloud', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    progressApi.saveBookProgress.mockResolvedValue(undefined)
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('云端较新时覆盖本地并合并读完标记', async () => {
    progressApi.getBookProgress.mockResolvedValue({
      bookId: 1,
      chapterId: 12,
      scrollY: 300,
      finishedAt: 5000,
      updatedAt: 9000,
    })
    const map = { [progressKey(1, 11)]: localEntry }

    const result = await syncProgressFromCloud(1, map, {})

    expect(result.map[progressKey(1, 12)]).toEqual({ chapterId: 12, scrollY: 300, updatedAt: 9000 })
    expect(result.finishedMap[1]).toBe(5000)
    expect(progressApi.saveBookProgress).not.toHaveBeenCalled()
  })

  it('本地较新时上行本地进度（含本地读完标记）', async () => {
    progressApi.getBookProgress.mockResolvedValue({
      bookId: 1, chapterId: 12, scrollY: 300, finishedAt: null, updatedAt: 500,
    })
    const map = { [progressKey(1, 11)]: localEntry }

    await syncProgressFromCloud(1, map, { 1: 8000 })

    expect(progressApi.saveBookProgress).toHaveBeenCalledWith(1, {
      chapterId: 11,
      scrollY: 100,
      finished: true,
    })
  })

  it('无云端记录时把本地进度推上去', async () => {
    progressApi.getBookProgress.mockResolvedValue(null)
    const map = { [progressKey(1, 11)]: localEntry }

    await syncProgressFromCloud(1, map, {})

    expect(progressApi.saveBookProgress).toHaveBeenCalledWith(1, {
      chapterId: 11,
      scrollY: 100,
      finished: false,
    })
  })

  it('云端接口失败时原样返回本地状态不打扰阅读', async () => {
    progressApi.getBookProgress.mockRejectedValue(new Error('网络断开'))
    const map = { [progressKey(1, 11)]: localEntry }

    const result = await syncProgressFromCloud(1, map, { 1: 123 })

    expect(result.map).toBe(map)
    expect(result.finishedMap).toEqual({ 1: 123 })
  })

  it('scheduleProgressUpload 防抖后只上行最后一次进度', async () => {
    vi.useFakeTimers()
    scheduleProgressUpload(1, { chapterId: 11, scrollY: 10, updatedAt: 1 }, false)
    scheduleProgressUpload(1, { chapterId: 11, scrollY: 20, updatedAt: 2 }, true)
    scheduleProgressUpload(1, { chapterId: 12, scrollY: 30, updatedAt: 3 }, true)

    await vi.advanceTimersByTimeAsync(800)

    expect(progressApi.saveBookProgress).toHaveBeenCalledTimes(1)
    expect(progressApi.saveBookProgress).toHaveBeenCalledWith(1, { chapterId: 12, scrollY: 30, finished: true })
  })
})

describe('syncAnnotationsFromCloud', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    progressApi.upsertCloudAnnotation.mockResolvedValue(undefined)
  })

  it('拉取云端并入本地，再把纯本地批注推上去', async () => {
    const localOnly = addAnnotation({ bookId: 1, chapterId: 11, quote: '本地引文', note: '本地批注' })
    progressApi.listCloudAnnotations.mockResolvedValue([
      { clientId: 'cloud-1', bookId: 1, chapterId: 11, quote: '云端引文', note: '云端批注', createdAt: 100 },
    ])

    await syncAnnotationsFromCloud(1)

    const all = listAnnotations(1)
    expect(all.map((a) => a.quote).sort()).toEqual(['云端引文', '本地引文'])
    expect(progressApi.upsertCloudAnnotation).toHaveBeenCalledWith(
      1,
      expect.objectContaining({ clientId: localOnly.id, quote: '本地引文' }),
    )
  })

  it('云端拉取失败时静默跳过不影响本地', async () => {
    addAnnotation({ bookId: 1, chapterId: 11, quote: '本地引文', note: '本地批注' })
    progressApi.listCloudAnnotations.mockRejectedValue(new Error('断网'))

    await syncAnnotationsFromCloud(1)

    expect(listAnnotations(1)).toHaveLength(1)
    expect(progressApi.upsertCloudAnnotation).not.toHaveBeenCalled()
  })
})
