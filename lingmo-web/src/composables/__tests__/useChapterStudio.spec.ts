import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiClientError } from '@/utils/http'

const api = vi.hoisted(() => ({
  getChapterStudio: vi.fn(),
  saveChapterWorkingCopy: vi.fn(),
  decideChapter: vi.fn(),
  reReviewChapter: vi.fn(),
  adoptChapter: vi.fn(),
  addChapterAnnotation: vi.fn(),
  deleteChapterAnnotation: vi.fn(),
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

  it('裁定前先 flush 未保存修改，再携带最新 revision 提交方案并刷新聚合数据', async () => {
    const pendingDecision = {
      issueId: 'continuity:c1',
      checkId: 'c1',
      kicker: '待你裁定 · 连续性',
      title: '设定冲突：季节',
      description: '候选写春三月',
      resolved: false,
      options: [],
    }
    const resolved = studio({
      workingCopy: {
        revision: 2,
        content: '第一段平静。',
        wordCount: 5,
        updatedAt: '2026-12-20T08:05:00Z',
        baseCandidateId: 11,
        dirty: true,
      },
      decision: { ...pendingDecision, resolved: true, resolvedPlan: 'A', resolvedNote: '删去冲突句' },
      capabilities: {
        canEdit: true, canAdopt: true, canPublish: false, primaryAction: 'ADOPT', blockedReasons: [],
      },
    })
    api.getChapterStudio.mockResolvedValue(studio({ decision: pendingDecision }))
    api.saveChapterWorkingCopy.mockResolvedValue({
      revision: 1,
      content: '作者改后的正文。',
      wordCount: 7,
      updatedAt: '2026-12-20T08:04:00Z',
      baseCandidateId: 11,
      dirty: true,
    })
    api.decideChapter.mockResolvedValue(resolved)
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')
    s.markEdited('作者改后的正文。')

    const ok = await s.decide('A')

    expect(ok).toBe(true)
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledWith(8, 31, 'k4', {
      expectedRevision: 0,
      content: '作者改后的正文。',
    })
    expect(api.decideChapter).toHaveBeenCalledWith(8, 31, 'k4', {
      expectedRevision: 1,
      issueId: 'continuity:c1',
      plan: 'A',
    })
    expect(s.studio.value?.decision?.resolved).toBe(true)
    expect(s.draftText.value).toBe('第一段平静。')
    expect(s.dirty.value).toBe(false)
    expect(s.deciding.value).toBe(false)
    expect(s.actionError.value).toBeNull()
  })

  it('裁定失败时保留当前稿纸并暴露 actionError', async () => {
    const pendingDecision = {
      issueId: 'continuity:c1',
      checkId: 'c1',
      kicker: '待你裁定 · 连续性',
      title: '设定冲突：季节',
      description: '候选写春三月',
      resolved: false,
      options: [],
    }
    api.getChapterStudio.mockResolvedValue(studio({ decision: pendingDecision }))
    api.decideChapter.mockRejectedValueOnce(new ApiClientError(40900, '任务版本已变化，请刷新后重试'))
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')

    const ok = await s.decide('B')

    expect(ok).toBe(false)
    expect(s.actionError.value).toBe('任务版本已变化，请刷新后重试')
    expect(s.conflict.value).toBe(true)
    expect(s.draftText.value).toBe('原始候选正文。')
    expect(s.deciding.value).toBe(false)
  })

  it('重新审校前先保存，再携带当前 revision 请求并刷新评分', async () => {
    api.getChapterStudio.mockResolvedValue(studio())
    api.saveChapterWorkingCopy.mockResolvedValue({
      revision: 1,
      content: '作者改后的正文。',
      wordCount: 7,
      updatedAt: '2026-12-20T08:04:00Z',
      baseCandidateId: 11,
      dirty: true,
    })
    api.reReviewChapter.mockResolvedValue(studio({
      workingCopy: {
        revision: 1,
        content: '作者改后的正文。',
        wordCount: 7,
        updatedAt: '2026-12-20T08:06:00Z',
        baseCandidateId: 11,
        dirty: true,
      },
      review: {
        status: 'READY', stale: false, overallScore: 9, approved: true, summary: '更稳了',
        dimensions: [], issueCount: 0, highCount: 0, reviewedRevision: 1,
      },
      capabilities: {
        canEdit: true, canAdopt: true, canPublish: false, primaryAction: 'ADOPT', blockedReasons: [],
      },
    }))
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')
    s.markEdited('作者改后的正文。')

    const ok = await s.reReview()

    expect(ok).toBe(true)
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledWith(8, 31, 'k4', {
      expectedRevision: 0,
      content: '作者改后的正文。',
    })
    expect(api.reReviewChapter).toHaveBeenCalledWith(8, 31, 'k4', { expectedRevision: 1 })
    expect(s.studio.value?.review.overallScore).toBe(9)
    expect(s.reReviewing.value).toBe(false)
    expect(s.actionError.value).toBeNull()
  })

  it('没有工作副本时拒绝重新审校且不发请求', async () => {
    api.getChapterStudio.mockResolvedValue(studio())
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')

    const ok = await s.reReview()

    expect(ok).toBe(false)
    expect(api.reReviewChapter).not.toHaveBeenCalled()
    expect(s.actionError.value).toBe('正文没有改动，候选稿的审校结果仍然有效')
  })

  it('采用候选先保存，再携带任务版本提交并切换到定稿视图', async () => {
    api.getChapterStudio.mockResolvedValue(studio())
    api.saveChapterWorkingCopy.mockResolvedValue({
      revision: 1,
      content: '作者改后的正文。',
      wordCount: 7,
      updatedAt: '2026-12-20T08:04:00Z',
      baseCandidateId: 11,
      dirty: true,
    })
    api.adoptChapter.mockResolvedValue(studio({
      workingCopy: {
        revision: 1,
        content: '定稿正文。',
        wordCount: 5,
        updatedAt: '2026-12-20T08:10:00Z',
        baseCandidateId: 11,
        dirty: false,
      },
      versions: {
        candidateId: 11, candidateRevision: 2, finalDraftId: 51, finalRevision: 3, hasCandidate: false,
      },
      capabilities: {
        canEdit: false, canAdopt: false, canPublish: true, primaryAction: 'PUBLISH', blockedReasons: [],
      },
    }))
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')
    s.markEdited('作者改后的正文。')

    const ok = await s.adopt(12)

    expect(ok).toBe(true)
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledWith(8, 31, 'k4', {
      expectedRevision: 0,
      content: '作者改后的正文。',
    })
    expect(api.adoptChapter).toHaveBeenCalledWith(8, 31, 'k4', { expectedVersion: 12 })
    expect(s.studio.value?.capabilities.primaryAction).toBe('PUBLISH')
    expect(s.draftText.value).toBe('定稿正文。')
    expect(s.adopting.value).toBe(false)
  })

  it('新增标注先保存正文，再提交段落/引文/批注并刷新聚合数据', async () => {
    api.getChapterStudio.mockResolvedValue(studio())
    api.saveChapterWorkingCopy.mockResolvedValue({
      revision: 1,
      content: '作者改后的正文。',
      wordCount: 7,
      updatedAt: '2026-12-20T08:04:00Z',
      baseCandidateId: 11,
      dirty: true,
    })
    api.addChapterAnnotation.mockResolvedValue(studio({
      annotations: [{ id: 5, paragraph: 1, quote: '第二段', note: '节奏太慢', createdAt: null }],
    }))
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')
    s.markEdited('作者改后的正文。')

    const ok = await s.annotate(1, '第二段', '  节奏太慢  ')

    expect(ok).toBe(true)
    expect(api.saveChapterWorkingCopy).toHaveBeenCalledTimes(1)
    expect(api.addChapterAnnotation).toHaveBeenCalledWith(8, 31, 'k4', {
      paragraph: 1,
      quote: '第二段',
      note: '节奏太慢',
    })
    expect(s.studio.value?.annotations?.[0]?.note).toBe('节奏太慢')
    expect(s.annotating.value).toBe(false)
  })

  it('空批注直接拒绝且不发请求；删除标注失败时暴露错误', async () => {
    api.getChapterStudio.mockResolvedValue(studio())
    api.deleteChapterAnnotation.mockRejectedValueOnce(new ApiClientError(40400, '标注不存在或已删除'))
    const s = useChapterStudio()
    await s.load(8, 31, 'k4')

    expect(await s.annotate(0, null, '   ')).toBe(false)
    expect(api.addChapterAnnotation).not.toHaveBeenCalled()
    expect(s.actionError.value).toBe('批注内容不能为空')

    expect(await s.removeAnnotation(5)).toBe(false)
    expect(api.deleteChapterAnnotation).toHaveBeenCalledWith(8, 31, 'k4', 5)
    expect(s.actionError.value).toBe('标注不存在或已删除')
    expect(s.annotating.value).toBe(false)
  })
})
