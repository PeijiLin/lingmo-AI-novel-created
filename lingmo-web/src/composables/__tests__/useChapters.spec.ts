import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  addChapter: vi.fn(),
  updateChapter: vi.fn(),
  updateChapterMeta: vi.fn(),
  pageChapterDrafts: vi.fn(),
  deleteChapter: vi.fn(),
  reorderChapters: vi.fn(),
}))

vi.mock('@/api/chapters', () => api)

import { useChapters } from '../useChapters'

describe('useChapters · S1 章节三要素', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.updateChapter.mockResolvedValue(undefined)
    api.updateChapterMeta.mockResolvedValue(undefined)
    api.deleteChapter.mockResolvedValue(undefined)
    api.reorderChapters.mockResolvedValue([])
  })

  it('章号取最大章号加一，并把简介/正文透传给新增接口', async () => {
    api.pageChapterDrafts.mockResolvedValue({
      records: [
        { id: 1, number: 3, title: '第3章' },
        { id: 2, number: 1, title: '第1章' },
        { id: 3, number: 7, title: '第7章' },
      ],
      total: 3,
      size: 200,
      current: 1,
    })
    api.addChapter.mockImplementation(async (payload: Record<string, unknown>) => ({
      id: 9,
      ...payload,
    }))

    const c = useChapters(1)
    await c.loadAll()
    expect(c.nextNumber()).toBe(8)

    const doc = { type: 'doc', content: [] }
    const draft = await c.create({ title: '第8章', synopsis: '新章简介', content: doc, wordCount: 12 })

    expect(api.addChapter).toHaveBeenCalledWith({
      bookId: 1,
      number: 8,
      title: '第8章',
      synopsis: '新章简介',
      content: doc,
      wordCount: 12,
    })
    expect(draft.number).toBe(8)
    expect(c.currentChapter.value?.synopsis).toBe('新章简介')
  })

  it('loadAll 跨页拉满全部章节（不再受单页 200 上限）', async () => {
    api.pageChapterDrafts.mockImplementation(async ({ pageNum }: { pageNum: number }) =>
      pageNum === 1
        ? { records: [{ id: 2, number: 2, title: '第二章' }, { id: 1, number: 1, title: '第一章' }], total: 3, size: 2, current: 1 }
        : { records: [{ id: 3, number: 3, title: '第三章' }], total: 3, size: 2, current: 2 })
    const c = useChapters(1)
    await c.loadAll()
    expect(c.chapters.value.map((ch) => ch.number)).toEqual([1, 2, 3])
    expect(api.pageChapterDrafts).toHaveBeenCalledTimes(2)
  })

  it('无章节时章号从一开始', async () => {
    api.pageChapterDrafts.mockResolvedValue({ records: [], total: 0, size: 200, current: 1 })
    const c = useChapters(1)
    await c.loadAll()
    expect(c.nextNumber()).toBe(1)
  })

  it('meta-only 保存不携带正文也不触发全文保存', async () => {
    api.pageChapterDrafts.mockResolvedValue({
      records: [{ id: 5, number: 2, title: '旧标题', synopsis: '旧简介', content: { type: 'doc' } }],
      total: 1,
      size: 200,
      current: 1,
    })
    const c = useChapters(1)
    await c.loadAll()
    const before = c.currentChapter.value

    await c.saveMeta({ id: 5, title: '新标题', synopsis: '新简介' })

    expect(api.updateChapterMeta).toHaveBeenCalledWith({ id: 5, title: '新标题', synopsis: '新简介' })
    expect(api.updateChapter).not.toHaveBeenCalled()
    expect(c.chapters.value[0]?.synopsis).toBe('新简介')
    expect(c.currentChapter.value).toBe(before)
    expect(c.currentChapter.value?.title).toBe('新标题')
  })

  it('采纳朱批后可仅更新本地字数，不触发保存也不替换正文', async () => {
    api.pageChapterDrafts.mockResolvedValue({
      records: [{ id: 5, number: 2, title: '第2章', wordCount: 100, content: { type: 'doc' } }],
      total: 1,
      size: 200,
      current: 1,
    })
    const c = useChapters(1)
    await c.loadAll()
    const doc = c.currentChapter.value?.content

    c.updateLocalWordCount(5, 150)

    expect(c.chapters.value[0]?.wordCount).toBe(150)
    expect(c.currentChapter.value?.wordCount).toBe(150)
    expect(c.currentChapter.value?.content).toBe(doc)
    expect(api.updateChapter).not.toHaveBeenCalled()
  })

  it('全文保存保留 content 且不会误用简介接口', async () => {
    api.pageChapterDrafts.mockResolvedValue({
      records: [{ id: 5, number: 2, title: '第2章', synopsis: '简介' }],
      total: 1,
      size: 200,
      current: 1,
    })
    const c = useChapters(1)
    await c.loadAll()

    const doc = { type: 'doc', content: [{ type: 'paragraph' }] }
    await c.save({ id: 5, title: '第2章', wordCount: 30, content: doc })

    expect(api.updateChapter).toHaveBeenCalledWith({ id: 5, title: '第2章', wordCount: 30, content: doc })
    expect(api.updateChapterMeta).not.toHaveBeenCalled()
    expect(c.currentChapter.value?.content).toEqual(doc)
  })

  it('保存时提交当前版本并使用服务端返回的新版本', async () => {
    api.pageChapterDrafts.mockResolvedValue({
      records: [{ id: 5, number: 2, title: '第2章', contentRevision: 7 }],
      total: 1,
      size: 200,
      current: 1,
    })
    api.updateChapter.mockResolvedValueOnce(8)
    api.updateChapterMeta.mockResolvedValueOnce(9)
    const c = useChapters(1)
    await c.loadAll()

    await c.save({ id: 5, title: '第2章', wordCount: 2, content: '正文' })
    await c.saveMeta({ id: 5, title: '新标题', synopsis: '' })

    expect(api.updateChapter).toHaveBeenCalledWith(expect.objectContaining({ expectedContentRevision: 7 }))
    expect(api.updateChapterMeta).toHaveBeenCalledWith(expect.objectContaining({ expectedContentRevision: 8 }))
    expect(c.currentChapter.value?.contentRevision).toBe(9)
    expect(c.chapters.value[0]?.contentRevision).toBe(9)
  })

  /** A4：三章未发布稿，默认当前章为第 1 章 */
  async function loadThree() {
    api.pageChapterDrafts.mockResolvedValue({
      records: [
        { id: 1, number: 1, title: '第一章', content: { type: 'doc' } },
        { id: 2, number: 2, title: '第二章', content: { type: 'doc' } },
        { id: 3, number: 3, title: '第三章', content: { type: 'doc' } },
      ],
      total: 3,
      size: 200,
      current: 1,
    })
    const c = useChapters(6)
    await c.loadAll()
    return c
  }

  it('删除非当前章节不影响当前章与剩余章号', async () => {
    const c = await loadThree()

    await c.remove(3)

    expect(api.deleteChapter).toHaveBeenCalledWith(3)
    expect(c.chapters.value.map((ch) => ch.id)).toEqual([1, 2])
    expect(c.chapters.value.map((ch) => ch.number)).toEqual([1, 2])
    expect(c.currentChapter.value?.id).toBe(1)
  })

  it('删除当前章节后选中下一章（同位顺延）', async () => {
    const c = await loadThree()
    c.select(c.chapters.value[1]!)

    await c.remove(2)

    expect(c.currentChapter.value?.id).toBe(3)
    expect(c.chapters.value.map((ch) => ch.id)).toEqual([1, 3])
    expect(c.chapters.value.map((ch) => ch.number)).toEqual([1, 3])
  })

  it('删除末尾当前章节后选中前一章；删空后当前章为空', async () => {
    const c = await loadThree()
    c.select(c.chapters.value[2]!)

    await c.remove(3)
    expect(c.currentChapter.value?.id).toBe(2)

    await c.remove(2)
    await c.remove(1)
    expect(c.currentChapter.value).toBeNull()
    expect(c.chapters.value).toEqual([])
  })

  it('删除失败时本地列表与当前章保持不变', async () => {
    const c = await loadThree()
    api.deleteChapter.mockRejectedValueOnce(new Error('该章节已发布，不能直接删除'))

    await expect(c.remove(1)).rejects.toThrow('该章节已发布')

    expect(c.chapters.value.map((ch) => ch.id)).toEqual([1, 2, 3])
    expect(c.currentChapter.value?.id).toBe(1)
  })

  it('重排把服务端新顺序与章号同步到本地并保持当前章引用与正文', async () => {
    const c = await loadThree()
    const currentBefore = c.currentChapter.value
    const docBefore = currentBefore?.content
    api.reorderChapters.mockResolvedValue([
      { id: 3, number: 1, title: '第三章', contentRevision: 5 },
      { id: 1, number: 2, title: '第一章', contentRevision: 6 },
      { id: 2, number: 3, title: '第二章', contentRevision: 4 },
    ])

    await c.reorder([3, 1, 2])

    expect(api.reorderChapters).toHaveBeenCalledWith({ bookId: 6, chapterIds: [3, 1, 2] })
    expect(c.chapters.value.map((ch) => ch.id)).toEqual([3, 1, 2])
    expect(c.chapters.value.map((ch) => ch.number)).toEqual([1, 2, 3])
    // 当前章对象引用不能被替换：CreatorView 的 watch 会在引用变化时 setDoc 覆盖用户未保存正文
    expect(c.currentChapter.value).toBe(currentBefore)
    expect(c.currentChapter.value?.content).toBe(docBefore)
    expect(c.currentChapter.value?.number).toBe(2)
    expect(c.currentChapter.value?.contentRevision).toBe(6)
  })

  it('重排失败时本地顺序保持不变', async () => {
    const c = await loadThree()
    api.reorderChapters.mockRejectedValueOnce(new Error('章节列表不完整'))

    await expect(c.reorder([3, 2, 1])).rejects.toThrow('章节列表不完整')

    expect(c.chapters.value.map((ch) => ch.id)).toEqual([1, 2, 3])
  })
})
