import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiClientError } from '@/utils/http'

const api = vi.hoisted(() => ({
  getChapterStudio: vi.fn(),
  saveChapterWorkingCopy: vi.fn(),
}))
vi.mock('@/api/chapterStudio', () => api)

import { useChapterStudio } from '../useChapterStudio'

function studio(overrides: Record<string, unknown> = {}) {
  return {
    chapter: {
      ordinal: 4,
      chapterKey: 'k4',
      title: '雨夜来客',
      status: 'READY',
      targetWords: 2000,
      actualWords: 6,
    },
    versions: {
      candidateId: 11,
      candidateRevision: 2,
      finalDraftId: null,
      finalRevision: null,
      hasCandidate: true,
    },
    workingCopy: {
      revision: 0,
      content: '原始候选正文。',
      wordCount: 6,
      updatedAt: null,
      baseCandidateId: null,
      dirty: false,
    },
    review: {
      status: 'READY',
      stale: false,
      overallScore: 7,
      approved: true,
      summary: '',
      dimensions: [],
      issueCount: 0,
      highCount: 0,
      reviewedRevision: null,
    },
    issues: [],
    capabilities: {
      canEdit: true,
      canAdopt: false,
      canPublish: false,
      primaryAction: 'WAIT',
      blockedReasons: [],
    },
    ...overrides,
  }
}

describe('useChapterStudio · 可编辑工作副本', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    api.getChapterStudio.mockResolvedValue(studio())
    api.saveChapterWorkingCopy.mockResolvedValue({
      revision: 1,
      content: '作者新写的正文。',
      wordCount: 7,
      updatedAt: '2026-12-20T08:00:00Z',
      baseCandidateId: 11,
      dirty: true,
    })
  })

  afterEach(() => {
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('加载聚合数据并回填正文与字数', async () => {
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')

    expect(api.getChapterStudio).toHaveBeenCalledWith(8, 31, 'k4')
    expect(s.studio.value?.chapter.ordinal).toBe(4)
    expect(s.draftText.value).toBe('原始候选正文。')
    expect(s.wordCount.value).toBe(6)
    expect(s.dirty.value).toBe(false)
    expect(s.canEdit.value).toBe(true)
    expect(s.error.value).toBeNull()
  })

  it('编辑后停笔 1.8 秒自动保存，并推进工作副本版本', async () => {
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')

    s.markEdited('作者新写的正文。')
    expect(s.dirty.value).toBe(true)
    expect(api.saveChapterWorkingCopy).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(1799)
    expect(api.saveChapterWorkingCopy).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(1)
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledWith(8, 31, 'k4', {
      expectedRevision: 0,
      content: '作者新写的正文。',
    })
    expect(s.studio.value?.workingCopy.revision).toBe(1)
    expect(s.dirty.value).toBe(false)
    expect(s.savedAt.value).toBe('2026-12-20T08:00:00Z')
    expect(s.saving.value).toBe(false)
  })

  it('flushSave 立即保存并取消尚未触发的防抖计时器', async () => {
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')
    s.markEdited('作者新写的正文。')

    await s.flushSave()
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(5000)
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledTimes(1)
  })

  it('无修改时 flushSave 不发请求', async () => {
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')

    await s.flushSave()
    expect(api.saveChapterWorkingCopy).not.toHaveBeenCalled()
  })

  it('409 冲突时保留本地正文并标记 conflict', async () => {
    api.saveChapterWorkingCopy.mockRejectedValueOnce(new ApiClientError(40900, '工作副本已在其他位置更新'))
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')
    s.markEdited('本地修改。')

    await s.flushSave()

    expect(s.conflict.value).toBe(true)
    expect(s.draftText.value).toBe('本地修改。')
    expect(s.dirty.value).toBe(true)
    expect(s.saveError.value).toBeNull()
  })

  it('保留本地修改时拉取最新 revision 后覆盖保存', async () => {
    api.getChapterStudio
      .mockResolvedValueOnce(studio())
      .mockResolvedValueOnce(studio({
        workingCopy: {
          revision: 5,
          content: '别处改过的正文。',
          wordCount: 7,
          updatedAt: '2026-12-20T07:00:00Z',
          baseCandidateId: 11,
          dirty: true,
        },
      }))
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')
    s.markEdited('本地修改。')

    await s.keepLocalAndSave()

    expect(api.saveChapterWorkingCopy).toHaveBeenCalledWith(8, 31, 'k4', {
      expectedRevision: 5,
      content: '本地修改。',
    })
    expect(s.conflict.value).toBe(false)
  })

  it('普通保存失败时保留 dirty 并给出错误提示', async () => {
    api.saveChapterWorkingCopy.mockRejectedValueOnce(new ApiClientError(50000, '服务异常'))
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')
    s.markEdited('本地修改。')

    await s.flushSave()

    expect(s.saveError.value).toBe('服务异常')
    expect(s.dirty.value).toBe(true)
    expect(s.conflict.value).toBe(false)
  })

  it('保存在途期间继续输入：旧保存完成后自动补存最新正文', async () => {
    let resolveFirst!: (value: unknown) => void
    const first = new Promise((resolve) => {
      resolveFirst = resolve
    })
    api.saveChapterWorkingCopy
      .mockReturnValueOnce(first)
      .mockResolvedValueOnce({
        revision: 2,
        content: '第二版正文。',
        wordCount: 6,
        updatedAt: '2026-12-20T08:01:00Z',
        baseCandidateId: 11,
        dirty: true,
      })
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')

    s.markEdited('第一版正文。')
    await vi.advanceTimersByTimeAsync(1800)
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledTimes(1)

    s.markEdited('第二版正文。')
    await vi.advanceTimersByTimeAsync(1800)
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledTimes(1)

    resolveFirst({
      revision: 1,
      content: '第一版正文。',
      wordCount: 6,
      updatedAt: '2026-12-20T08:00:00Z',
      baseCandidateId: 11,
      dirty: true,
    })
    await vi.advanceTimersByTimeAsync(0)
    expect(s.studio.value?.workingCopy.revision).toBe(1)
    expect(s.dirty.value).toBe(true)

    await vi.advanceTimersByTimeAsync(1800)
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledTimes(2)
    expect(api.saveChapterWorkingCopy).toHaveBeenLastCalledWith(8, 31, 'k4', {
      expectedRevision: 1,
      content: '第二版正文。',
    })
    expect(s.studio.value?.workingCopy.revision).toBe(2)
    expect(s.dirty.value).toBe(false)
  })

  it('保存期间切换章节：旧响应不覆盖新章节工作副本', async () => {
    let resolveFirst!: (value: unknown) => void
    const first = new Promise((resolve) => {
      resolveFirst = resolve
    })
    api.saveChapterWorkingCopy.mockReturnValueOnce(first)
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')
    s.markEdited('第四章修改。')
    await vi.advanceTimersByTimeAsync(1800)

    api.getChapterStudio.mockResolvedValueOnce(studio({
      chapter: { ordinal: 5, chapterKey: 'k5', title: '第五章', status: 'READY', targetWords: 2000, actualWords: 5 },
      workingCopy: {
        revision: 9,
        content: '第五章正文。',
        wordCount: 5,
        updatedAt: '2026-12-20T07:30:00Z',
        baseCandidateId: 12,
        dirty: false,
      },
    }))
    await s.load(8, 31, 'k5')

    resolveFirst({
      revision: 1,
      content: '第四章修改。',
      wordCount: 6,
      updatedAt: '2026-12-20T08:00:00Z',
      baseCandidateId: 11,
      dirty: true,
    })
    await vi.advanceTimersByTimeAsync(0)

    expect(s.studio.value?.chapter.chapterKey).toBe('k5')
    expect(s.studio.value?.workingCopy.revision).toBe(9)
    expect(s.studio.value?.workingCopy.content).toBe('第五章正文。')
    expect(s.draftText.value).toBe('第五章正文。')
    expect(s.dirty.value).toBe(false)
  })
})
