import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  addChapter: vi.fn(),
  updateChapter: vi.fn(),
  updateChapterMeta: vi.fn(),
  pageChapterDrafts: vi.fn(),
}))

vi.mock('@/api/chapters', () => api)

import { useChapters } from '../useChapters'

describe('useChapters · S1 章节三要素', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.updateChapter.mockResolvedValue(undefined)
    api.updateChapterMeta.mockResolvedValue(undefined)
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
})
