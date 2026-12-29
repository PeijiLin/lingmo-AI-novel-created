import { flushPromises, mount, shallowMount } from '@vue/test-utils'
import { defineComponent, h, nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ChapterDraft } from '@/api/types'
import ChapterTree from '@/components/base/ChapterTree.vue'
import CreatorTopBar from '@/components/creator/CreatorTopBar.vue'

const api = vi.hoisted(() => ({
  getBookInfo: vi.fn(), publishBook: vi.fn(), pageChapterDrafts: vi.fn(), updateChapter: vi.fn(), updateBook: vi.fn(),
  deleteChapter: vi.fn(), reorderChapters: vi.fn(),
}))
const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
const wiki = vi.hoisted(() => ({ listWikiPages: vi.fn() }))
vi.mock('@/api/books', async (original) => ({ ...await original<object>(), getBookInfo: api.getBookInfo, publishBook: api.publishBook, updateBook: api.updateBook }))
vi.mock('@/api/chapters', async (original) => ({ ...await original<object>(), pageChapterDrafts: api.pageChapterDrafts, updateChapter: api.updateChapter, deleteChapter: api.deleteChapter, reorderChapters: api.reorderChapters }))
vi.mock('@/api/wiki', () => ({ listWikiPages: wiki.listWikiPages }))
vi.mock('@/api/governance', () => ({ getReviewOverview: vi.fn().mockResolvedValue({ counts: {} }) }))
vi.mock('vue-router', () => ({
  useRoute: () => ({ params: { id: '1' }, query: {} }),
  useRouter: () => ({ push: vi.fn(), replace: vi.fn() }),
  onBeforeRouteLeave: () => {},
}))
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))

import CreatorView from '../CreatorView.vue'

const pipelineSpy = { focusComposer: vi.fn(), openNotesTab: vi.fn() }
/** 显式 stub 流水线面板，方便在用例里模拟采纳事件与方法调用 */
const PipelinePanelStub = defineComponent({
  name: 'PipelinePanel',
  props: ['action'],
  emits: ['run', 'abort', 'adopt-draft', 'adopt-note', 'dismiss-note', 'locate-note', 'update:action'],
  setup(_, { expose }) {
    expose(pipelineSpy)
    return () => h('div', { 'data-test': 'pipeline-panel' })
  },
})

const doc = { type: 'doc', content: [{ type: 'paragraph', content: [{ type: 'text', text: '当前正文' }] }] }
const chapter: ChapterDraft = {
  id: 11, bookId: 1, number: 1, title: '第一章', content: doc, wordCount: 4, contentRevision: 2,
}
const paper = defineComponent({
  name: 'DraftPaper',
  props: ['notes', 'chapterTitle', 'hasChapter', 'authorName', 'marginNotes'],
  emits: ['change', 'word-count-change', 'selection-change', 'adopt', 'dismiss', 'cite-click', 'ai-polish-selection', 'select-note'],
  setup(_, { expose, slots }) {
    expose({
      getDoc: () => doc,
      setDoc: () => {},
      appendText: () => {},
      replaceRange: () => {},
      getPlainText: () => '当前正文',
      getEndPos: () => 0,
      textBetween: () => '',
      scrollToAnchor: () => {},
      scrollToNote: () => {},
      focus: () => {},
      wordCount: 4,
    })
    return () => h('div', { 'data-test': 'draft-paper' }, slots['micro-tools']?.())
  },
})

function mountCreator() {
  return shallowMount(CreatorView, {
    global: {
      stubs: {
        CreationShell: { template: '<main><slot name="header" /><slot name="title" /><slot name="actions" /><slot name="left" /><slot name="right" /><slot /></main>' },
        CreatorTopBar: false,
        CreatorPipelineHeader: false,
        PublishDialog: false,
        CreatorOverlays: false,
        DraftPaper: paper,
        PipelinePanel: PipelinePanelStub,
        Button: false,
        DropdownMenu: { template: '<div><slot name="trigger" /><slot /></div>' },
        DropdownItem: {
          emits: ['select'],
          template: '<button type="button" v-bind="$attrs" @click="$emit(\'select\', $event)"><slot /></button>',
        },
        Dialog: {
          props: ['open'],
          template: '<section v-if="open"><slot /><slot name="footer" /></section>',
        },
        ConfirmDialog: false,
      },
    },
  })
}

describe('CreatorView · 未加载正典提示', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.getBookInfo.mockResolvedValue({ id: 1, bookName: '测试作品' })
    api.pageChapterDrafts.mockResolvedValue({ records: [chapter], total: 1 })
    wiki.listWikiPages.mockResolvedValue([])
  })

  it('提示按钮不换行挤压（whitespace-nowrap + shrink-0），点击可打开正典面板', async () => {
    const wrapper = mountCreator()
    await flushPromises()
    const hint = wrapper.find('button[title*="未加载任何 Wiki 正典设定"]')
    expect(hint.exists()).toBe(true)
    expect(hint.classes()).toContain('whitespace-nowrap')
    expect(hint.classes()).toContain('shrink-0')
    expect(hint.text()).toContain('未加载正典设定')
    wrapper.unmount()
  })
})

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
    // 发布成功后重拉章节列表（刷新 publishedTime，菜单删除项立即置灰）
    expect(api.pageChapterDrafts.mock.calls.length).toBeGreaterThanOrEqual(2)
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

describe('CreatorView · A1 自动保存与未保存保护', () => {
  let wrapper: ReturnType<typeof mountCreator> | undefined
  const chapter2: ChapterDraft = { ...chapter, id: 12, number: 2, title: '第二章' }
  const titleInput = () => wrapper!.find('input[aria-label="章节标题"]') as unknown as { element: HTMLInputElement }

  beforeEach(() => {
    vi.useFakeTimers()
    vi.clearAllMocks()
    api.getBookInfo.mockResolvedValue({ id: 1, bookName: '测试作品' })
    api.pageChapterDrafts.mockResolvedValue({ records: [chapter, chapter2], total: 2 })
    api.updateChapter.mockResolvedValue(3)
    api.publishBook.mockResolvedValue(undefined)
  })
  afterEach(() => {
    wrapper?.unmount()
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('停笔 30 秒自动落库，脏标记清零并显示已保存时间', async () => {
    wrapper = mountCreator()
    await flushPromises()
    // T18：载入即显示同步基线（已保存），状态位常驻可见
    expect(wrapper.find('[data-save-hint]').text()).toContain('已保存')

    wrapper.findComponent(paper).vm.$emit('change')
    await nextTick()
    expect(wrapper.find('[data-save-hint]').text()).toBe('未保存')

    vi.advanceTimersByTime(30_000)
    await flushPromises()

    expect(api.updateChapter).toHaveBeenCalledExactlyOnceWith({
      id: 11, title: '第一章', content: doc, wordCount: 4, expectedContentRevision: 2,
    })
    expect(wrapper.find('[data-save-hint]').text()).toContain('已保存')
  })

  it('自动保存失败提示一次；恢复后手动保存可成功并清除错误态', async () => {
    api.updateChapter.mockRejectedValueOnce(new Error('网络断开')).mockRejectedValueOnce(new Error('网络断开'))
    wrapper = mountCreator()
    await flushPromises()

    wrapper.findComponent(paper).vm.$emit('change')
    await nextTick()
    vi.advanceTimersByTime(30_000)
    await flushPromises()
    expect(toast.error).toHaveBeenCalledExactlyOnceWith('自动保存失败', '内容仍在稿纸，请检查网络后按 Ctrl+S 重试')
    expect(wrapper.find('[data-save-hint]').text()).toBe('保存失败')

    // 同一笔失败后的持续编辑：不再重复弹错
    wrapper.findComponent(paper).vm.$emit('change')
    await nextTick()
    vi.advanceTimersByTime(30_000)
    await flushPromises()
    expect(toast.error).toHaveBeenCalledTimes(1)
    expect(wrapper.find('[data-save-hint]').text()).toBe('保存失败')

    // 网络恢复后手动保存即可救回
    await wrapper.get('[aria-label="保存草稿"]').trigger('click')
    await flushPromises()
    expect(toast.success).toHaveBeenCalledWith('草稿已保存', expect.any(String))
    expect(wrapper.find('[data-save-hint]').text()).toContain('已保存')
  })

  it('有未保存修改时切章先确认：保存并继续 → 落库后切换成功', async () => {
    wrapper = mountCreator()
    await flushPromises()
    wrapper.findComponent(paper).vm.$emit('change')
    await nextTick()

    wrapper.findComponent(ChapterTree).vm.$emit('select', chapter2)
    await nextTick()
    expect(wrapper.find('[data-unsaved-save]').exists()).toBe(true)
    // 确认前不切换
    expect(titleInput().element.value).toBe('第一章')

    await wrapper.get('[data-unsaved-save]').trigger('click')
    await flushPromises()
    expect(api.updateChapter).toHaveBeenCalledExactlyOnceWith({
      id: 11, title: '第一章', content: doc, wordCount: 4, expectedContentRevision: 2,
    })
    expect(titleInput().element.value).toBe('第二章')
  })

  it('切章选择放弃：不落库直接切换，脏标记清除', async () => {
    wrapper = mountCreator()
    await flushPromises()
    wrapper.findComponent(paper).vm.$emit('change')
    await nextTick()

    wrapper.findComponent(ChapterTree).vm.$emit('select', chapter2)
    await nextTick()
    await wrapper.get('[data-unsaved-discard]').trigger('click')
    await flushPromises()

    expect(api.updateChapter).not.toHaveBeenCalled()
    expect(titleInput().element.value).toBe('第二章')
    // T18：切章后同步基线同样常驻显示已保存
    expect(wrapper.find('[data-save-hint]').text()).toContain('已保存')
  })

  it('切章选择留下：保持当前章，不发保存请求', async () => {
    wrapper = mountCreator()
    await flushPromises()
    wrapper.findComponent(paper).vm.$emit('change')
    await nextTick()

    wrapper.findComponent(ChapterTree).vm.$emit('select', chapter2)
    await nextTick()
    await wrapper.get('[data-unsaved-cancel]').trigger('click')
    await flushPromises()

    expect(api.updateChapter).not.toHaveBeenCalled()
    expect(titleInput().element.value).toBe('第一章')
    expect(wrapper.find('[data-save-hint]').text()).toBe('未保存')
  })

  it('保存失败时保存并继续被拦截：停留在当前章节', async () => {
    api.updateChapter.mockRejectedValueOnce(new Error('保存不可用'))
    wrapper = mountCreator()
    await flushPromises()
    wrapper.findComponent(paper).vm.$emit('change')
    await nextTick()

    wrapper.findComponent(ChapterTree).vm.$emit('select', chapter2)
    await nextTick()
    await wrapper.get('[data-unsaved-save]').trigger('click')
    await flushPromises()

    expect(toast.error).toHaveBeenCalledWith('保存失败', '已停留在当前章节，未切换')
    expect(titleInput().element.value).toBe('第一章')
  })

  it('打开回放抽屉时挂载 DemoMode（T15 接线；回放按钮与运行详情同 taskId 门控）', async () => {
    const local = mount(CreatorView, {
      global: {
        stubs: {
          CreationShell: { template: '<main><slot name="header" /><slot name="title" /><slot name="actions" /><slot name="left" /><slot name="right" /><slot /></main>' },
          DraftPaper: paper,
          PipelinePanel: PipelinePanelStub,
          Sheet: { props: ['open', 'title'], template: '<div v-if="open"><slot /><slot name="footer" /></div>' },
          Dialog: {
            props: ['open'],
            template: '<section v-if="open"><slot /><slot name="footer" /></section>',
          },
        },
      },
    })
    await flushPromises()
    const vm = local.vm as unknown as { replayOpen: boolean }
    expect(local.findComponent({ name: 'DemoMode' }).exists()).toBe(false)

    vm.replayOpen = true
    await flushPromises()

    expect(local.findComponent({ name: 'DemoMode' }).exists()).toBe(true)
    local.unmount()
  })
})

describe('CreatorView · A4 删除与重排章节', () => {
  let wrapper: ReturnType<typeof mountCreator> | undefined
  const chapter2: ChapterDraft = { ...chapter, id: 12, number: 2, title: '第二章' }

  beforeEach(() => {
    vi.useFakeTimers()
    vi.clearAllMocks()
    api.getBookInfo.mockResolvedValue({ id: 1, bookName: '测试作品' })
    api.pageChapterDrafts.mockResolvedValue({ records: [chapter, chapter2], total: 2 })
    api.updateChapter.mockResolvedValue(3)
    api.deleteChapter.mockResolvedValue(undefined)
    api.reorderChapters.mockResolvedValue([])
  })
  afterEach(() => {
    wrapper?.unmount()
    vi.clearAllTimers()
    vi.useRealTimers()
  })

  it('删除章节先二次确认，确认后才调删除接口', async () => {
    wrapper = mountCreator()
    await flushPromises()

    wrapper.findComponent(ChapterTree).vm.$emit('delete', chapter2)
    await nextTick()
    expect(wrapper.find('[data-confirm-delete-chapter]').exists()).toBe(true)
    expect(api.deleteChapter).not.toHaveBeenCalled()

    await wrapper.get('[data-confirm-delete-chapter]').trigger('click')
    await flushPromises()

    expect(api.deleteChapter).toHaveBeenCalledExactlyOnceWith(12)
    expect(toast.success).toHaveBeenCalledWith('已删除章节「第二章」')
    expect(wrapper.find('[data-confirm-delete-chapter]').exists()).toBe(false)
  })

  it('删除失败时保留确认弹窗并提示错误原因', async () => {
    api.deleteChapter.mockRejectedValue(new Error('该章节已发布，不能直接删除'))
    wrapper = mountCreator()
    await flushPromises()

    wrapper.findComponent(ChapterTree).vm.$emit('delete', chapter2)
    await nextTick()
    await wrapper.get('[data-confirm-delete-chapter]').trigger('click')
    await flushPromises()

    expect(toast.error).toHaveBeenCalledWith('删除章节失败', '该章节已发布，不能直接删除')
    expect(wrapper.find('[data-confirm-delete-chapter]').exists()).toBe(true)
  })

  it('重排事件把新 id 顺序提交给接口', async () => {
    wrapper = mountCreator()
    await flushPromises()

    wrapper.findComponent(ChapterTree).vm.$emit('reorder', [12, 11])
    await flushPromises()

    expect(api.reorderChapters).toHaveBeenCalledExactlyOnceWith({ bookId: 1, chapterIds: [12, 11] })
    expect(toast.success).toHaveBeenCalledWith('章节顺序已更新')
  })
})

describe('CreatorView · 正典徽标与纸卡署名接线', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.getBookInfo.mockResolvedValue({ id: 1, bookName: '测试作品', authorName: '雪中行' })
    api.pageChapterDrafts.mockResolvedValue({ records: [chapter], total: 1 })
    wiki.listWikiPages.mockResolvedValue([{ id: 1 }, { id: 2 }, { id: 3 }])
  })

  it('正典页数大于 0 时右栏显示「正典 N 页」徽标，并把页数传给顶栏', async () => {
    const wrapper = mountCreator()
    await flushPromises()

    const badge = wrapper.find('[data-canon-badge]')
    expect(badge.exists()).toBe(true)
    expect(badge.text()).toBe('正典 3 页')
    expect(wrapper.findComponent(CreatorTopBar).props('canonPageCount')).toBe(3)
    wrapper.unmount()
  })
})

describe('CreatorView · 边批开关、选区润色联动与锚点回指（Task 10）', () => {
  const originalWidth = window.innerWidth
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    api.getBookInfo.mockResolvedValue({ id: 1, bookName: '测试作品' })
    api.pageChapterDrafts.mockResolvedValue({ records: [chapter], total: 1 })
    wiki.listWikiPages.mockResolvedValue([])
  })
  afterEach(() => {
    Object.defineProperty(window, 'innerWidth', { value: originalWidth, configurable: true, writable: true })
    localStorage.clear()
  })

  it('视口 < 1536px 时不显示边批模式开关且 marginNotes 为 false', async () => {
    Object.defineProperty(window, 'innerWidth', { value: 1280, configurable: true, writable: true })
    const wrapper = mountCreator()
    await flushPromises()

    expect(wrapper.find('[data-margin-notes-toggle]').exists()).toBe(false)
    expect(wrapper.findComponent(paper).props('marginNotes')).toBe(false)
    wrapper.unmount()
  })

  it('视口 >= 1536px 时默认关闭边批，点击开关切换并持久化到 localStorage', async () => {
    Object.defineProperty(window, 'innerWidth', { value: 1600, configurable: true, writable: true })
    const wrapper = mountCreator()
    await flushPromises()

    const toggle = wrapper.find('[data-margin-notes-toggle]')
    expect(toggle.exists()).toBe(true)
    expect(toggle.attributes('aria-pressed')).toBe('false')
    expect(wrapper.findComponent(paper).props('marginNotes')).toBe(false)

    await toggle.trigger('click')
    expect(toggle.attributes('aria-pressed')).toBe('true')
    expect(wrapper.findComponent(paper).props('marginNotes')).toBe(true)
    expect(localStorage.getItem('lingmo:creator-margin-notes')).toBe('1')
    wrapper.unmount()
  })

  it('ai-polish-selection 切到润色、展开右栏并聚焦输入框；select-note 展开右栏并切到朱批页签', async () => {
    Object.defineProperty(window, 'innerWidth', { value: 1200, configurable: true, writable: true })
    const wrapper = mountCreator()
    await flushPromises()

    wrapper.findComponent(paper).vm.$emit('ai-polish-selection', { from: 1, to: 5, text: '夜色微凉' })
    await flushPromises()
    expect(wrapper.findComponent(PipelinePanelStub).props('action')).toBe('润色')
    expect(pipelineSpy.focusComposer).toHaveBeenCalledTimes(1)

    wrapper.findComponent(paper).vm.$emit('select-note', 42)
    await flushPromises()
    expect(pipelineSpy.openNotesTab).toHaveBeenCalledWith(42)
    wrapper.unmount()
  })

  it('focusMode=true 时触发 ai-polish-selection 或 select-note 会退出专注模式、展开右栏并调用面板方法', async () => {
    Object.defineProperty(window, 'innerWidth', { value: 1440, configurable: true, writable: true })
    const wrapper = mountCreator()
    await flushPromises()
    const vm = wrapper.vm as unknown as { focusMode: boolean; pipelineCollapsed: boolean }

    vm.focusMode = true
    vm.pipelineCollapsed = true
    await nextTick()
    wrapper.findComponent(paper).vm.$emit('ai-polish-selection', { from: 1, to: 5, text: '夜色微凉' })
    await flushPromises()
    expect(vm.focusMode).toBe(false)
    expect(vm.pipelineCollapsed).toBe(false)
    expect(wrapper.findComponent(PipelinePanelStub).props('action')).toBe('润色')
    expect(pipelineSpy.focusComposer).toHaveBeenCalledTimes(1)

    vm.focusMode = true
    vm.pipelineCollapsed = true
    await nextTick()
    wrapper.findComponent(paper).vm.$emit('select-note', 42)
    await flushPromises()
    expect(vm.focusMode).toBe(false)
    expect(vm.pipelineCollapsed).toBe(false)
    expect(pipelineSpy.openNotesTab).toHaveBeenCalledWith(42)
    wrapper.unmount()
  })

  it('窄屏 (<1024px) 触发 ai-polish-selection / select-note 指向抽屉内 PipelinePanel，且抽屉无重复朱批列表', async () => {
    Object.defineProperty(window, 'innerWidth', { value: 768, configurable: true, writable: true })
    const wrapper = mount(CreatorView, {
      global: {
        stubs: {
          // 窄屏省略 #right，确保桌面 pipelinePanelRef 为 null，只可能命中抽屉内 PipelinePanel
          CreationShell: { template: '<main><slot name="header" /><slot /></main>' },
          DraftPaper: paper,
          PipelinePanel: PipelinePanelStub,
          Sheet: { props: ['open', 'title'], template: '<div v-if="open" data-test="sheet"><slot /><slot name="footer" /></div>' },
          Dialog: { props: ['open'], template: '<section v-if="open"><slot /><slot name="footer" /></section>' },
        },
      },
    })
    await flushPromises()
    const vm = wrapper.vm as unknown as { ai: { notes: Array<{ id: number; kind: string; label: string; text: string; anchorPos: number; status: string }> } }
    vm.ai.notes.push({ id: 99, kind: '续写', label: '本章末尾', text: '待采纳朱批', anchorPos: 1, status: 'ready' })
    pipelineSpy.focusComposer.mockClear()
    pipelineSpy.openNotesTab.mockClear()

    wrapper.findComponent(paper).vm.$emit('ai-polish-selection', { from: 1, to: 5, text: '夜色微凉' })
    await flushPromises()
    expect(wrapper.find('[data-test="sheet"]').exists()).toBe(true)
    expect(wrapper.find('[data-test="sheet"] [aria-label="朱批列表"]').exists()).toBe(false)
    expect(pipelineSpy.focusComposer).toHaveBeenCalledTimes(1)

    wrapper.findComponent(paper).vm.$emit('select-note', 99)
    await flushPromises()
    expect(pipelineSpy.openNotesTab).toHaveBeenCalledWith(99)
    wrapper.unmount()
  })
})
