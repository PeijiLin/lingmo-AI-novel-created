import { flushPromises, shallowMount } from '@vue/test-utils'
import { defineComponent, h } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ChapterDraft } from '@/api/types'

const api = vi.hoisted(() => ({
  getBookInfo: vi.fn(), publishBook: vi.fn(), pageChapterDrafts: vi.fn(), updateChapter: vi.fn(),
}))
const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
vi.mock('@/api/books', async (original) => ({ ...await original<object>(), getBookInfo: api.getBookInfo, publishBook: api.publishBook }))
vi.mock('@/api/chapters', async (original) => ({ ...await original<object>(), pageChapterDrafts: api.pageChapterDrafts, updateChapter: api.updateChapter }))
vi.mock('@/api/wiki', () => ({ listWikiPages: vi.fn().mockResolvedValue([]) }))
vi.mock('@/api/governance', () => ({ getReviewOverview: vi.fn().mockResolvedValue({ counts: {} }) }))
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '1' }, query: {} }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
}))
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))

import CreatorView from '../CreatorView.vue'

/** 显式 stub 流水线面板，方便在用例里模拟采纳事件 */
const PipelinePanelStub = defineComponent({
  name: 'PipelinePanel',
  emits: ['run', 'abort', 'adopt-draft', 'adopt-note', 'dismiss-note', 'locate-note'],
  template: '<div data-test="pipeline-panel" />',
})

const doc = { type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text: '当前正文' }] }] }
const chapter: ChapterDraft = {
  id: 11, bookId: 1, number: 1, title: '第一章', content: doc, wordCount: 4, contentRevision: 2,
}
const paper = defineComponent({
  setup(_, { expose }) {
    expose({
      getDoc: () => doc,
      setDoc: () => {},
      appendText: () => {},
      replaceRange: () => {},
      getPlainText: () => '当前正文',
      getEndPos: () => 0,
      textBetween: () => '',
      scrollToAnchor: () => {},
      focus: () => {},
      wordCount: 4,
    })
    return () => h('div')
  },
})

function mountCreator() {
  return shallowMount(CreatorView, {
    global: {
      stubs: {
        CreationShell: { template: '<main><slot name="title" /><slot name="actions" /><slot name="right" /><slot /></main>' },
        DraftPaper: paper,
        PipelinePanel: PipelinePanelStub,
        Button: false,
        Dialog: {
          props: ['open'],
          template: '<section v-if="open"><slot /><slot name="footer" /></section>',
        },
      },
    },
  })
}

describe('CreatorView · 保存后发布的实际点击流程', () => {
  let wrapper: ReturnType<typeof mountCreator> | undefined
  beforeEach(() => {
    vi.useFakeTimers()
    vi.clearAllMocks()
    api.getBookInfo.mockResolvedValue({ id: 1, bookName: '测试作品' })
    api.pageChapterDrafts.mockResolvedValue({ records: [chapter], total: 1 })
    api.updateChapter.mockResolvedValue(3)
    api.publishBook.mockResolvedValue(undefined)
  })
  afterEach(() => {
    wrapper?.unmount()
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('保存请求失败时阻断发布，保留保存失败提示且恢复按钮', async () => {
    api.updateChapter.mockRejectedValue(new Error('保存不可用'))
    wrapper = mountCreator()
    await flushPromises()
    await wrapper.get('[aria-label="发布"]').trigger('click')
    await flushPromises()

    expect(api.updateChapter).toHaveBeenCalledOnce()
    expect(api.publishBook).not.toHaveBeenCalled()
    expect(toast.error).toHaveBeenCalledWith('保存失败', '保存不可用')
    expect(toast.success).not.toHaveBeenCalledWith('作品已发布', expect.anything())
    expect(wrapper.get('[aria-label="发布"]').attributes('disabled')).toBeUndefined()
  })

  it('没有章节时阻断发布，不发送保存请求', async () => {
    api.pageChapterDrafts.mockResolvedValue({ records: [], total: 0 })
    wrapper = mountCreator()
    await flushPromises()
    await wrapper.get('[aria-label="发布"]').trigger('click')
    await flushPromises()

    expect(api.updateChapter).not.toHaveBeenCalled()
    expect(api.publishBook).not.toHaveBeenCalled()
    expect(toast.warning).toHaveBeenCalledWith('请先选择或创建章节')
    expect(wrapper.get('[aria-label="发布"]').attributes('disabled')).toBeUndefined()
  })

  it('保存成功后展示章节，确认时只发送选中章节的版本', async () => {
    api.pageChapterDrafts.mockResolvedValue({ records: [
      chapter,
      { ...chapter, id: 12, number: 2 },
      { ...chapter, id: 13, number: 3, content: { type: 'doc', content: [] } },
    ], total: 3 })
    let resolveSave!: (revision: number) => void
    api.updateChapter.mockReturnValueOnce(new Promise<number>((resolve) => { resolveSave = resolve }))
    wrapper = mountCreator()
    await flushPromises()
    await wrapper.get('[aria-label="发布"]').trigger('click')
    await flushPromises()

    expect(api.updateChapter).toHaveBeenCalledExactlyOnceWith({
      id: 11, title: '第一章', content: doc, wordCount: 4, expectedContentRevision: 2,
    })
    expect(api.publishBook).not.toHaveBeenCalled()
    expect(wrapper.get('[aria-label="发布"]').attributes('disabled')).toBeDefined()
    resolveSave(3)
    await flushPromises()
    expect(api.publishBook).not.toHaveBeenCalled()
    expect(wrapper.findAll('input[type="checkbox"]')).toHaveLength(2)
    await wrapper.get('[aria-label="确认发布"]').trigger('click')
    await flushPromises()

    expect(api.publishBook).toHaveBeenCalledExactlyOnceWith(1, [{ chapterId: 11, contentRevision: 3 }])
    expect(toast.success).toHaveBeenCalledWith('作品已发布', expect.any(String))
    expect(wrapper.get('[aria-label="发布"]').attributes('disabled')).toBeUndefined()
  })

  it('单独保存失败只提示错误，后续重新保存成功仍可发布', async () => {
    api.updateChapter.mockRejectedValueOnce(new Error('保存不可用'))
    wrapper = mountCreator()
    await flushPromises()
    await wrapper.get('[aria-label="保存草稿"]').trigger('click')
    await flushPromises()
    expect(toast.error).toHaveBeenCalledWith('保存失败', '保存不可用')
    expect(api.publishBook).not.toHaveBeenCalled()

    await wrapper.get('[aria-label="发布"]').trigger('click')
    await flushPromises()
    await wrapper.get('[aria-label="确认发布"]').trigger('click')
    await flushPromises()
    expect(api.publishBook).toHaveBeenCalledExactlyOnceWith(1, [{ chapterId: 11, contentRevision: 3 }])
  })

  it('采纳 AI 整稿后自动保存，无需再点保存草稿', async () => {
    wrapper = mountCreator()
    await flushPromises()
    wrapper.findComponent(PipelinePanelStub).vm.$emit('adopt-draft', '续写正文')
    await flushPromises()

    expect(api.updateChapter).toHaveBeenCalledExactlyOnceWith({
      id: 11, title: '第一章', content: doc, wordCount: 4, expectedContentRevision: 2,
    })
    expect(toast.success).toHaveBeenCalledWith('AI 整稿已写入并自动保存')
  })

  it('自动保存失败时提示 Ctrl+S 重试，不打断编辑', async () => {
    api.updateChapter.mockRejectedValueOnce(new Error('网络断开'))
    wrapper = mountCreator()
    await flushPromises()
    wrapper.findComponent(PipelinePanelStub).vm.$emit('adopt-draft', '续写正文')
    await flushPromises()

    expect(toast.error).toHaveBeenCalledWith('AI 整稿自动保存失败', '内容仍在稿纸，请按 Ctrl+S 重试')
  })
})
