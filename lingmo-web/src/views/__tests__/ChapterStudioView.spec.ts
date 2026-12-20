import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { ChapterStudioVo } from '@/api/chapterStudio'

const api = vi.hoisted(() => ({
  getBookRun: vi.fn(),
  getBookPlan: vi.fn(),
  getRunActivity: vi.fn(),
  respondAuthorRequest: vi.fn(),
  resolvePlanProposal: vi.fn(),
  getRunDialogue: vi.fn(),
  postDialogueMessage: vi.fn(),
  getBookInfo: vi.fn(),
  publishBook: vi.fn(),
  listCategories: vi.fn(),
  updateBook: vi.fn(),
  listWikiPages: vi.fn(),
  getChapterStudio: vi.fn(),
  getChapterReferences: vi.fn(),
  saveChapterWorkingCopy: vi.fn(),
  decideChapter: vi.fn(),
  reReviewChapter: vi.fn(),
  adoptChapter: vi.fn(),
  addChapterAnnotation: vi.fn(),
  deleteChapterAnnotation: vi.fn(),
}))
const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }))

vi.mock('vue-router', () => ({
  useRouter: () => router,
  useRoute: () => ({ path: '/creator/24', query: {} }),
  onBeforeRouteLeave: () => {},
}))
vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn(), info: vi.fn() }),
}))
vi.mock('@/api/wholeBook', async (original) => ({
  ...(await original<object>()),
  getBookRun: api.getBookRun,
  getBookPlan: api.getBookPlan,
  getRunActivity: api.getRunActivity,
  respondAuthorRequest: api.respondAuthorRequest,
  resolvePlanProposal: api.resolvePlanProposal,
  getRunDialogue: api.getRunDialogue,
  postDialogueMessage: api.postDialogueMessage,
}))
vi.mock('@/api/books', async (original) => ({
  ...(await original<object>()),
  getBookInfo: api.getBookInfo,
  publishBook: api.publishBook,
  listCategories: api.listCategories,
  updateBook: api.updateBook,
}))
vi.mock('@/api/wiki', () => ({ listWikiPages: api.listWikiPages }))
vi.mock('@/api/chapterStudio', () => ({
  getChapterStudio: api.getChapterStudio,
  getChapterReferences: api.getChapterReferences,
  saveChapterWorkingCopy: api.saveChapterWorkingCopy,
  decideChapter: api.decideChapter,
  reReviewChapter: api.reReviewChapter,
  adoptChapter: api.adoptChapter,
  addChapterAnnotation: api.addChapterAnnotation,
  deleteChapterAnnotation: api.deleteChapterAnnotation,
}))

import ChapterStudioView from '../ChapterStudioView.vue'

const studioFixture: ChapterStudioVo = {
  chapter: {
    ordinal: 1,
    chapterKey: 'k1',
    title: '铜铃',
    status: 'READY',
    targetWords: 3000,
    actualWords: 200,
  },
  versions: { candidateId: 11, candidateRevision: 2, hasCandidate: true },
  workingCopy: { revision: 0, content: '当前正文', wordCount: 4, dirty: false },
  review: {
    status: 'READY',
    stale: false,
    overallScore: 7.2,
    approved: true,
    dimensions: [],
    issueCount: 0,
    highCount: 0,
  },
  issues: [],
  capabilities: {
    canEdit: true,
    canAdopt: true,
    canPublish: false,
    primaryAction: 'ADOPT',
    blockedReasons: [],
  },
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

const slotStub = (name: string) => ({
  name,
  template: '<div><slot /></div>',
})

function mountView(props: Record<string, unknown>) {
  return mount(ChapterStudioView, {
    props: { bookId: 24, runId: 20, chapterKey: 'k1', ...props },
    global: {
      stubs: {
        CreationShell: CreationShellStub,
        StudioMoreMenu: MoreMenuStub,
        StudioPaper: {
          name: 'StudioPaper',
          template: '<div data-studio-paper />',
          methods: { locateParagraph() {} },
        },
        StudioReviewPane: true,
        StudioTaskPane: true,
        StudioProcessPane: true,
        StudioReaderPreview: true,
        StudioActionDialog: true,
        DialoguePanel: true,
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
        Tabs: slotStub('Tabs'),
        TabsList: slotStub('TabsList'),
        TabsTrigger: slotStub('TabsTrigger'),
        TabsPane: slotStub('TabsPane'),
        Loader2: true,
      },
    },
  })
}

describe('ChapterStudioView · 嵌入 /creator/:id 与旧能力入口', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.getBookRun.mockResolvedValue({
      run: { id: 20, planId: 3, version: 1 },
      chapters: [
        { chapterKey: 'k1', ordinal: 1, status: 'READY' },
        { chapterKey: 'k2', ordinal: 2, status: 'PENDING' },
      ],
      totalTokens: 0,
      usage: { usedTokens: 0, reservedTokens: 0, uncertainTokens: 0 },
    })
    api.getBookPlan.mockResolvedValue({
      id: 3,
      content: { chapters: [{ chapterKey: 'k1', title: '铜铃' }] },
    })
    api.getRunActivity.mockResolvedValue({ events: [] })
    api.getRunDialogue.mockResolvedValue({ items: [], pendingRequest: null, pendingProposal: null })
    api.getBookInfo.mockResolvedValue({ id: 24, bookName: '无畏' })
    api.listCategories.mockResolvedValue([])
    api.listWikiPages.mockResolvedValue([])
    api.getChapterStudio.mockResolvedValue(studioFixture)
    api.getChapterReferences.mockResolvedValue([])
  })

  it('嵌入模式切章发出事件，不跳 /studio 深链', async () => {
    const wrapper = mountView({ embedded: true })
    await flushPromises()

    const items = wrapper.findAll('nav[aria-label="章目列表"] button')
    expect(items).toHaveLength(2)
    await items[1].trigger('click')
    await flushPromises()

    expect(wrapper.emitted('switch-chapter')).toEqual([['k2']])
    expect(router.push).not.toHaveBeenCalled()
    expect(router.replace).not.toHaveBeenCalled()
  })

  it('深链模式切章仍跳 /studio 路由', async () => {
    const wrapper = mountView({})
    await flushPromises()

    const items = wrapper.findAll('nav[aria-label="章目列表"] button')
    await items[1].trigger('click')
    await flushPromises()

    expect(router.push).toHaveBeenCalledWith({
      name: 'chapterStudio',
      params: { bookId: 24, runId: 20, chapterKey: 'k2' },
    })
    expect(wrapper.emitted('switch-chapter')).toBeUndefined()
  })

  it('嵌入模式返回工作台；深链模式返回整书创作', async () => {
    const embedded = mountView({ embedded: true })
    await flushPromises()
    await embedded.get('button[aria-label="返回工作台"]').trigger('click')
    expect(router.push).toHaveBeenCalledWith('/workbench')
    embedded.unmount()

    router.push.mockClear()
    const deep = mountView({})
    await flushPromises()
    await deep.get('button[aria-label="返回整书创作"]').trigger('click')
    expect(router.push).toHaveBeenCalledWith('/creation/24')
    deep.unmount()
  })

  it('更多菜单保留 AI 流水线（旧创作台）与整书创作入口', async () => {
    const wrapper = mountView({ embedded: true })
    await flushPromises()

    const menu = wrapper.findComponent(MoreMenuStub)
    menu.vm.$emit('open-pipeline')
    await flushPromises()
    expect(router.push).toHaveBeenCalledWith({ path: '/creator/24', query: { mode: 'pipeline' } })

    router.push.mockClear()
    menu.vm.$emit('open-creation')
    await flushPromises()
    expect(router.push).toHaveBeenCalledWith('/creation/24')
  })

  it('更多菜单可打开作品信息、正典与人审抽屉', async () => {
    const wrapper = mountView({ embedded: true })
    await flushPromises()

    const menu = wrapper.findComponent(MoreMenuStub)
    expect(wrapper.find('[data-wiki-panel]').exists()).toBe(false)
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
})
