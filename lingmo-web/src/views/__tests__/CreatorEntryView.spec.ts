import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const api = vi.hoisted(() => ({
  listBookRuns: vi.fn(),
  getBookRun: vi.fn(),
  pageChapterDrafts: vi.fn(),
}))
const route = vi.hoisted(() => ({
  current: { params: { id: '24' }, query: {} as Record<string, unknown>, path: '/creator/24' },
}))
const router = vi.hoisted(() => ({ push: vi.fn(), replace: vi.fn() }))

vi.mock('@/api/wholeBook', async (original) => ({
  ...(await original<object>()),
  listBookRuns: api.listBookRuns,
  getBookRun: api.getBookRun,
}))
vi.mock('@/api/chapters', async (original) => ({
  ...(await original<object>()),
  pageChapterDrafts: api.pageChapterDrafts,
}))
vi.mock('vue-router', () => ({
  useRoute: () => route.current,
  useRouter: () => router,
}))

import CreatorEntryView from '../CreatorEntryView.vue'

const StudioStub = {
  name: 'ChapterStudioView',
  props: {
    bookId: [Number, String],
    runId: [Number, String],
    chapterKey: String,
    embedded: { type: Boolean, default: false },
  },
  emits: ['switch-chapter'],
  template:
    '<div data-studio :data-book="bookId" :data-run="runId" :data-key="chapterKey" :data-embedded="String(embedded)" />',
}

const LegacyStub = {
  name: 'CreatorView',
  props: ['studioEntry'],
  template: '<div data-legacy :data-studio-entry="studioEntry" />',
}

function mountEntry() {
  return mount(CreatorEntryView, {
    props: { id: '24' },
    global: {
      stubs: {
        ChapterStudioView: StudioStub,
        CreatorView: LegacyStub,
        Loader2: true,
      },
    },
  })
}

describe('CreatorEntryView · /creator/:id 直接呈现章节创作台', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    route.current = { params: { id: '24' }, query: {}, path: '/creator/24' }
    api.listBookRuns.mockResolvedValue([
      { id: 26, bookId: 24, status: 'WAITING_CONFIRMATION' },
      { id: 20, bookId: 24, status: 'READY' },
    ])
    api.getBookRun.mockImplementation(async (_bookId: number, runId: number) => {
      if (runId === 26) {
        return {
          run: { id: 26 },
          chapters: [{ chapterKey: 'k5', ordinal: 5, status: 'PENDING' }],
        }
      }
      return {
        run: { id: 20 },
        chapters: [
          { chapterKey: 'k1', ordinal: 1, status: 'READY' },
          { chapterKey: 'k2', ordinal: 2, status: 'PENDING' },
        ],
      }
    })
    api.pageChapterDrafts.mockResolvedValue({ records: [], total: 0 })
  })

  it('有整书任务时在当前 URL 渲染章节创作台，不跳 /studio', async () => {
    const wrapper = mountEntry()
    await flushPromises()

    const studio = wrapper.find('[data-studio]')
    expect(studio.exists()).toBe(true)
    expect(studio.attributes('data-book')).toBe('24')
    expect(studio.attributes('data-run')).toBe('20')
    expect(studio.attributes('data-key')).toBe('k1')
    expect(studio.attributes('data-embedded')).toBe('true')
    expect(router.replace).not.toHaveBeenCalled()
    expect(router.push).not.toHaveBeenCalled()
    expect(wrapper.find('[data-legacy]').exists()).toBe(false)
  })

  it('没有整书任务时回退旧创作台，保留手动流水线能力', async () => {
    api.listBookRuns.mockResolvedValue([])
    const wrapper = mountEntry()
    await flushPromises()

    expect(wrapper.find('[data-studio]').exists()).toBe(false)
    const legacy = wrapper.find('[data-legacy]')
    expect(legacy.exists()).toBe(true)
    expect(legacy.attributes('data-studio-entry')).toBe('false')
  })

  it('整书能力查询失败时回退旧创作台', async () => {
    api.listBookRuns.mockRejectedValue(new Error('未开启'))
    const wrapper = mountEntry()
    await flushPromises()

    expect(wrapper.find('[data-studio]').exists()).toBe(false)
    expect(wrapper.find('[data-legacy]').exists()).toBe(true)
  })

  it('?mode=pipeline 时渲染旧创作台，并告知可切回章节创作台', async () => {
    route.current.query = { mode: 'pipeline' }
    const wrapper = mountEntry()
    await flushPromises()

    expect(wrapper.find('[data-studio]').exists()).toBe(false)
    const legacy = wrapper.find('[data-legacy]')
    expect(legacy.exists()).toBe(true)
    expect(legacy.attributes('data-studio-entry')).toBe('true')
  })

  it('?chapter={草稿id} 映射为章序并定位到对应任务的章节', async () => {
    route.current.query = { chapter: '11' }
    api.pageChapterDrafts.mockResolvedValue({
      records: [{ id: 11, number: 5, title: '第五章' }],
      total: 1,
    })
    const wrapper = mountEntry()
    await flushPromises()

    const studio = wrapper.find('[data-studio]')
    expect(studio.exists()).toBe(true)
    expect(studio.attributes('data-run')).toBe('26')
    expect(studio.attributes('data-key')).toBe('k5')
  })

  it('切章由子组件事件驱动并更新查询参数，路径仍为 /creator/:id', async () => {
    const wrapper = mountEntry()
    await flushPromises()

    wrapper.findComponent(StudioStub).vm.$emit('switch-chapter', 'k2')
    await flushPromises()

    expect(router.replace).toHaveBeenCalledWith({
      path: '/creator/24',
      query: { chapter: 'k2' },
    })
    expect(router.push).not.toHaveBeenCalled()
    expect(wrapper.find('[data-studio]').attributes('data-key')).toBe('k2')
  })
})
