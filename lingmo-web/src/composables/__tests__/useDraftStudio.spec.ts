import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { ApiClientError } from '@/utils/http'

const api = vi.hoisted(() => ({
  pageChapterDrafts: vi.fn(),
  updateChapter: vi.fn(),
  publishBook: vi.fn(),
}))
vi.mock('@/api/chapters', () => ({
  pageChapterDrafts: api.pageChapterDrafts,
  updateChapter: api.updateChapter,
}))
vi.mock('@/api/books', () => ({ publishBook: api.publishBook }))

import { useDraftStudio } from '../useDraftStudio'

function doc(text: string) {
  return {
    type: 'doc',
    content: text ? [{ type: 'paragraph', content: [{ type: 'text', text }] }] : [],
  }
}

function chapter(overrides: Record<string, unknown> = {}) {
  return {
    id: 45,
    bookId: 17,
    number: 1,
    title: '第一章 启程',
    contentRevision: 3,
    content: doc('第一段正文'),
    wordCount: 5,
    publishedTime: null,
    updateTime: '2026-12-20T08:00:00Z',
    ...overrides,
  }
}

describe('useDraftStudio · 无整书任务书的手动稿件数据层', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    api.pageChapterDrafts.mockResolvedValue({
      records: [
        chapter(),
        chapter({ id: 49, number: 2, title: '第二章 渡口', contentRevision: 2, content: doc('第二章正文') }),
      ],
      total: 2,
    })
    api.updateChapter.mockResolvedValue(4)
    api.publishBook.mockResolvedValue(null)
  })

  afterEach(() => {
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('加载章节草稿并映射为手动创作台读模型', async () => {
    const s = useDraftStudio(() => 17)
    await s.load()

    expect(api.pageChapterDrafts).toHaveBeenCalledWith({ bookId: 17, pageNum: 1, pageSize: 200 })
    expect(s.chapters.value).toHaveLength(2)
    expect(s.current.value?.id).toBe(45)
    expect(s.draftText.value).toBe('第一段正文')
    expect(s.wordCount.value).toBe(5)
    expect(s.studio.value?.chapter.ordinal).toBe(1)
    expect(s.studio.value?.chapter.chapterKey).toBe('45')
    expect(s.studio.value?.chapter.title).toBe('第一章 启程')
    expect(s.studio.value?.capabilities.canEdit).toBe(true)
    expect(s.studio.value?.capabilities.primaryAction).toBe('PUBLISH')
    expect(s.studio.value?.versions.hasCandidate).toBe(false)
    expect(s.studio.value?.published?.published).toBe(false)
    expect(s.error.value).toBeNull()
  })

  it('按草稿 id 定位章节；没有章节时给出空态错误', async () => {
    const s = useDraftStudio(() => 17)
    await s.load(49)
    expect(s.current.value?.id).toBe(49)
    expect(s.draftText.value).toBe('第二章正文')

    api.pageChapterDrafts.mockResolvedValueOnce({ records: [], total: 0 })
    const empty = useDraftStudio(() => 17)
    await empty.load()
    expect(empty.current.value).toBeNull()
    expect(empty.studio.value).toBeNull()
    expect(empty.error.value).toBe('还没有章节')
  })

  it('编辑后停笔 1.8 秒自动保存，推进版本并清除脏标记', async () => {
    const s = useDraftStudio(() => 17)
    await s.load()

    s.markEdited('改后的正文')
    expect(s.dirty.value).toBe(true)
    expect(api.updateChapter).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(1799)
    expect(api.updateChapter).not.toHaveBeenCalled()
    await vi.advanceTimersByTimeAsync(1)

    expect(api.updateChapter).toHaveBeenCalledWith({
      id: 45,
      title: '第一章 启程',
      content: doc('改后的正文'),
      wordCount: 5,
      expectedContentRevision: 3,
    })
    expect(s.studio.value?.workingCopy.revision).toBe(4)
    expect(s.current.value?.contentRevision).toBe(4)
    expect(s.dirty.value).toBe(false)
    expect(s.saving.value).toBe(false)
    expect(s.savedAt.value).not.toBeNull()
  })

  it('flushSave 立即保存并取消待触发的自动保存；无修改时不发请求', async () => {
    const s = useDraftStudio(() => 17)
    await s.load()
    await s.flushSave()
    expect(api.updateChapter).not.toHaveBeenCalled()

    s.markEdited('改后的正文')
    await s.flushSave()
    expect(api.updateChapter).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(5000)
    expect(api.updateChapter).toHaveBeenCalledTimes(1)
  })

  it('409 冲突时保留本地正文；保留本地保存会取最新版本号覆盖写入', async () => {
    api.updateChapter.mockRejectedValueOnce(new ApiClientError(40900, '章节已被更新'))
    const s = useDraftStudio(() => 17)
    await s.load()
    s.markEdited('本地修改')

    await s.flushSave()
    expect(s.conflict.value).toBe(true)
    expect(s.draftText.value).toBe('本地修改')
    expect(s.dirty.value).toBe(true)
    expect(s.saveError.value).toBeNull()

    api.pageChapterDrafts.mockResolvedValueOnce({
      records: [chapter({ contentRevision: 8, content: doc('别处改过') })],
      total: 1,
    })
    api.updateChapter.mockResolvedValueOnce(9)
    const ok = await s.keepLocalAndSave()
    expect(ok).toBe(true)
    expect(api.updateChapter).toHaveBeenLastCalledWith({
      id: 45,
      title: '第一章 启程',
      content: doc('本地修改'),
      wordCount: 4,
      expectedContentRevision: 8,
    })
    expect(s.conflict.value).toBe(false)
    expect(s.dirty.value).toBe(false)
    expect(s.studio.value?.workingCopy.revision).toBe(9)
  })

  it('冲突时重新加载服务端版本会丢弃本地修改', async () => {
    api.updateChapter.mockRejectedValueOnce(new ApiClientError(40900, '章节已被更新'))
    const s = useDraftStudio(() => 17)
    await s.load()
    s.markEdited('本地修改')
    await s.flushSave()
    expect(s.conflict.value).toBe(true)

    api.pageChapterDrafts.mockResolvedValueOnce({
      records: [chapter({ contentRevision: 8, content: doc('服务端最新正文') })],
      total: 1,
    })
    await s.reloadServer()
    expect(s.draftText.value).toBe('服务端最新正文')
    expect(s.conflict.value).toBe(false)
    expect(s.dirty.value).toBe(false)
    expect(s.current.value?.contentRevision).toBe(8)
  })

  it('发布前先落库，再按最新版本单章发布并标记已发布', async () => {
    const s = useDraftStudio(() => 17)
    await s.load()
    s.markEdited('准备发布的正文')

    const ok = await s.publish()
    expect(ok).toBe(true)
    expect(api.updateChapter).toHaveBeenCalledTimes(1)
    expect(api.publishBook).toHaveBeenCalledWith(17, [{ chapterId: 45, contentRevision: 4 }])
    expect(s.current.value?.publishedTime).toBeTruthy()
    expect(s.studio.value?.published?.published).toBe(true)
    expect(s.studio.value?.capabilities.primaryAction).toBe('PUBLISHED')
    expect(s.studio.value?.capabilities.canPublish).toBe(false)
    expect(s.publishing.value).toBe(false)
  })

  it('空正文拒绝发布并给出提示', async () => {
    api.pageChapterDrafts.mockResolvedValueOnce({
      records: [chapter({ content: doc('') })],
      total: 1,
    })
    const s = useDraftStudio(() => 17)
    await s.load()

    const ok = await s.publish()
    expect(ok).toBe(false)
    expect(api.publishBook).not.toHaveBeenCalled()
    expect(s.actionError.value).toBe('本章还没有正文')
  })

  it('保存在途时切换章节：旧响应不覆盖新章节', async () => {
    let resolveFirst!: (value: unknown) => void
    const first = new Promise((resolve) => {
      resolveFirst = resolve
    })
    api.updateChapter.mockReturnValueOnce(first)
    const s = useDraftStudio(() => 17)
    await s.load()
    s.markEdited('第一章修改')
    await vi.advanceTimersByTimeAsync(1800)
    expect(api.updateChapter).toHaveBeenCalledTimes(1)

    await s.load(49)
    expect(s.current.value?.id).toBe(49)
    resolveFirst(4)
    await vi.advanceTimersByTimeAsync(0)

    expect(s.current.value?.id).toBe(49)
    expect(s.draftText.value).toBe('第二章正文')
    expect(s.studio.value?.workingCopy.revision).toBe(2)
    expect(s.dirty.value).toBe(false)
  })
})
