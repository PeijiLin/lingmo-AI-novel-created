import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  pageChapterDrafts: vi.fn(),
  updateChapter: vi.fn(),
  publishBook: vi.fn(),
  getBookInfo: vi.fn(),
  listCategories: vi.fn(),
  updateBook: vi.fn(),
  listWikiPages: vi.fn(),
}))
const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }))
const toast = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }))

vi.mock('vue-router', () => ({
  useRouter: () => router,
  useRoute: () => ({ path: '/creator/17', query: {} }),
  onBeforeRouteLeave: () => {},
}))
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))
vi.mock('@/api/chapters', async (original) => ({
  ...(await original<object>()),
  pageChapterDrafts: api.pageChapterDrafts,
  updateChapter: api.updateChapter,
}))
vi.mock('@/api/books', async (original) => ({
  ...(await original<object>()),
  publishBook: api.publishBook,
  getBookInfo: api.getBookInfo,
  listCategories: api.listCategories,
  updateBook: api.updateBook,
}))
vi.mock('@/api/wiki', () => ({ listWikiPages: api.listWikiPages }))

import ManualChapterStudioView from '../ManualChapterStudioView.vue'

function doc(text: string) {
  return {
    type: 'doc',
    content: text ? [{ type: 'paragraph', content: [{ type: 'text', text }] }] : [],
  }
}

function draft(overrides: Record<string, unknown> = {}) {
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

const CreationShellStub = {
  name: 'CreationShell',
  props: ['bookTitle', 'chapterTitle', 'focusMode', 'rightCollapsed', 'mobilePanel'],
  emits: ['back', 'update:mobilePanel'],
  template:
    '<div><slot name="header" /><slot name="left" /><slot /><slot name="right" /><slot name="mobile-nav" /></div>',
}
const MoreMenuStub = {
  name: 'StudioMoreMenu',
  emits: ['open-pipeline', 'edit-book', 'open-canon', 'open-review', 'open-creation'],
  template: '<button type="button" data-more-menu>更多</button>',
}
const PaperStub = {
  name: 'StudioPaper',
  props: {
    studio: Object,
    draftText: String,
    wordCount: Number,
    dirty: Boolean,
    saving: Boolean,
    savedAt: [String, null],
    saveError: [String, null],
    conflict: Boolean,
    nextChapter: Object,
    manual: { type: Boolean, default: false },
  },
  emits: ['edit', 'selection', 'reloadServer', 'keepLocal'],
  template: '<div data-studio-paper :data-manual="String(manual)" :data-text="draftText" />',
}
const ReviewStub = {
  name: 'StudioReviewPane',
  props: {
    studio: Object,
    manual: { type: Boolean, default: false },
    actionError: [String, null],
  },
  emits: ['open-pipeline'],
  template: '<div data-review-pane :data-manual="String(manual)" />',
}
const ActionDialogStub = {
  name: 'StudioActionDialog',
  props: {
    open: Boolean,
    mode: String,
    studio: Object,
    adoptedChapters: Number,
    totalChapters: Number,
    busy: Boolean,
    manual: { type: Boolean, default: false },
  },
  emits: ['close', 'confirm'],
  template:
    '<div data-action-dialog :data-open="String(open)" :data-mode="mode" :data-manual="String(manual)" :data-total="totalChapters" />',
}

function mountView(props: Record<string, unknown> = {}) {
  return mount(ManualChapterStudioView, {
    props: { bookId: 17, chapterKey: '45', ...props },
    global: {
      stubs: {
        CreationShell: CreationShellStub,
        StudioMoreMenu: MoreMenuStub,
        StudioPaper: PaperStub,
        StudioReviewPane: ReviewStub,
        StudioReaderPreview: true,
        StudioActionDialog: ActionDialogStub,
        ReviewSheet: {
          name: 'ReviewSheet',
          props: ['open', 'bookId'],
          template: '<div data-review-sheet :data-open="open" />',
        },
        WikiPanel: { name: 'WikiPanel', props: ['bookId'], template: '<div data-wiki-panel />' },
        BookEditDialog: {
          name: 'BookEditDialog',
          props: ['open', 'book', 'saving', 'categoryOptions'],
          template: '<div data-book-edit-dialog :data-open="open" />',
        },
        Sheet: {
          name: 'Sheet',
          props: ['open', 'title'],
          template: '<div v-if="open" data-sheet><slot /><slot name="footer" /></div>',
        },
        Loader2: true,
      },
    },
  })
}

describe('ManualChapterStudioView · 无整书任务书的新版章节创作台', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.pageChapterDrafts.mockResolvedValue({
      records: [
        draft(),
        draft({ id: 49, number: 2, title: '第二章 渡口', contentRevision: 2, content: doc('第二章正文') }),
      ],
      total: 2,
    })
    api.updateChapter.mockResolvedValue(4)
    api.publishBook.mockResolvedValue(null)
    api.getBookInfo.mockResolvedValue({ id: 17, bookName: '星空之旅' })
    api.listCategories.mockResolvedValue([])
    api.listWikiPages.mockResolvedValue([])
  })

  it('加载手动章节并渲染新版稿纸、章目与审校面板', async () => {
    const wrapper = mountView()
    await flushPromises()

    expect(api.pageChapterDrafts).toHaveBeenCalledWith({ bookId: 17, pageNum: 1, pageSize: 200 })
    expect(wrapper.find('[data-studio-paper]').attributes('data-text')).toBe('第一段正文')
    expect(wrapper.find('[data-studio-paper]').attributes('data-manual')).toBe('true')
    expect(wrapper.find('[data-review-pane]').attributes('data-manual')).toBe('true')
    const items = wrapper.findAll('nav[aria-label="章目列表"] button')
    expect(items).toHaveLength(2)
    expect(items[0].text()).toContain('第一章 启程')
    expect(items[0].text()).toContain('草稿')
    expect(items[1].text()).toContain('第二章 渡口')
    expect(wrapper.find('[data-primary-action]').text()).toContain('发布本章')
  })

  it('切章前先保存当前修改，并发出 switch-chapter 事件', async () => {
    const wrapper = mountView()
    await flushPromises()

    wrapper.findComponent(PaperStub).vm.$emit('edit', '改后的正文', doc('改后的正文'))
    await flushPromises()
    const items = wrapper.findAll('nav[aria-label="章目列表"] button')
    await items[1].trigger('click')
    await flushPromises()

    expect(api.updateChapter).toHaveBeenCalledWith({
      id: 45,
      title: '第一章 启程',
      content: doc('改后的正文'),
      wordCount: 5,
      expectedContentRevision: 3,
    })
    expect(wrapper.emitted('switch-chapter')).toEqual([['49']])
    expect(router.push).not.toHaveBeenCalled()
  })

  it('chapterKey 变化时载入对应章节', async () => {
    const wrapper = mountView()
    await flushPromises()
    await wrapper.setProps({ chapterKey: '49' })
    await flushPromises()

    expect(wrapper.find('[data-studio-paper]').attributes('data-text')).toBe('第二章正文')
    expect(wrapper.findAll('nav[aria-label="章目列表"] button')[1].attributes('aria-current')).toBe('page')
  })

  it('发布本章先弹确认，再按最新版本调用发布接口并转为已发布禁用态', async () => {
    const wrapper = mountView()
    await flushPromises()

    await wrapper.find('[data-primary-action]').trigger('click')
    await flushPromises()
    const dialog = wrapper.findComponent(ActionDialogStub)
    expect(dialog.props('open')).toBe(true)
    expect(dialog.props('mode')).toBe('publish')
    expect(dialog.props('manual')).toBe(true)
    expect(dialog.props('totalChapters')).toBe(2)

    dialog.vm.$emit('confirm')
    await flushPromises()

    expect(api.publishBook).toHaveBeenCalledWith(17, [{ chapterId: 45, contentRevision: 3 }])
    expect(toast.success).toHaveBeenCalled()
    expect(wrapper.find('[data-action-dialog]').exists()).toBe(false)
    const primary = wrapper.find('[data-primary-action]')
    expect(primary.text()).toContain('已发布')
    expect(primary.attributes('disabled')).toBeDefined()
  })

  it('更多菜单保留 AI 流水线、作品信息、正典、人审与整书创作入口', async () => {
    const wrapper = mountView()
    await flushPromises()
    const menu = wrapper.findComponent(MoreMenuStub)

    menu.vm.$emit('open-pipeline')
    await flushPromises()
    expect(router.push).toHaveBeenCalledWith({ path: '/creator/17', query: { mode: 'pipeline' } })

    router.push.mockClear()
    menu.vm.$emit('open-creation')
    await flushPromises()
    expect(router.push).toHaveBeenCalledWith('/creation/17')

    menu.vm.$emit('open-canon')
    await flushPromises()
    expect(wrapper.find('[data-wiki-panel]').exists()).toBe(true)

    menu.vm.$emit('edit-book')
    await flushPromises()
    expect(wrapper.find('[data-book-edit-dialog]').attributes('data-open')).toBe('true')

    menu.vm.$emit('open-review')
    await flushPromises()
    expect(wrapper.find('[data-review-sheet]').attributes('data-open')).toBe('true')
  })

  it('审校面板的手动提示可直达 AI 流水线；返回按钮回工作台', async () => {
    const wrapper = mountView()
    await flushPromises()

    wrapper.findComponent(ReviewStub).vm.$emit('open-pipeline')
    await flushPromises()
    expect(router.push).toHaveBeenCalledWith({ path: '/creator/17', query: { mode: 'pipeline' } })

    await wrapper.find('button[aria-label="返回工作台"]').trigger('click')
    expect(router.push).toHaveBeenCalledWith('/workbench')
  })

  it('没有章节时展示空态错误', async () => {
    api.pageChapterDrafts.mockResolvedValue({ records: [], total: 0 })
    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('还没有章节')
    expect(wrapper.find('[data-studio-paper]').exists()).toBe(false)
  })
})
