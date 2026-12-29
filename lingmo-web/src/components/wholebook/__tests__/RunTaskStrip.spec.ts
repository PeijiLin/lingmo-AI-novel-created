import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'

const api = vi.hoisted(() => ({
  listBookPlans: vi.fn(),
  listBookRuns: vi.fn(),
  getBookPlan: vi.fn(),
  getCreationCapabilities: vi.fn(),
  getRunActivity: vi.fn(),
  getBookRun: vi.fn(),
  getBookReview: vi.fn(),
  getRunChapterCandidate: vi.fn(),
  pauseBookRun: vi.fn(),
  resumeBookRun: vi.fn(),
  cancelBookRun: vi.fn(),
  rebuildBookRun: vi.fn(),
  createBookRun: vi.fn(),
  retryRunChapter: vi.fn(),
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/api/wholeBookStream', () => ({
  streamBookRun: vi.fn(() => new Promise(() => {})),
}))
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import RunTaskStrip from '../RunTaskStrip.vue'
import { provideWholeBook } from '@/composables/useWholeBookStore'
import type { BookPlanVo, BookRunChapter, BookRunDetail } from '@/api/wholeBook'

function plan(): BookPlanVo {
  return {
    id: 31, bookId: 8, revision: 2, version: 3, status: 'CONFIRMED',
    intent: { synopsis: '雨夜小城', targetTotalWords: 30000, chapterCount: 3, targetChapterWords: 2500 },
    content: {
      mainPlot: '一封迟到二十年的信',
      volumes: [{ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 3, goal: '雾港初冬。' }],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
        { chapterKey: 'k3', title: '灯下故人', objective: '认出故人', plotTurn: '问起铜铃', targetWords: 2500 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
  } as BookPlanVo
}

function chapter(ordinal: number, status: BookRunChapter['status'], extra: Partial<BookRunChapter> = {}): BookRunChapter {
  return {
    chapterKey: `k${ordinal}`,
    ordinal,
    status,
    attempt: 1,
    continuityReady: status === 'READY' || status === 'ADOPTED',
    targetWords: 2500,
    actualWords: status === 'ADOPTED' ? 2400 : 0,
    ...extra,
  } as BookRunChapter
}

function runDetail(
  chapters: BookRunChapter[],
  extra: Record<string, unknown> = {},
): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 3, version: 1,
      startOrdinal: 1, endOrdinal: 3, status: 'RUNNING', trialEnabled: false, trialConfirmed: false,
      actions: ['pause', 'resume', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...extra,
    },
    chapters,
    totalTokens: 100,
    usage: { usedTokens: 1200, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

async function mountStrip(detail: BookRunDetail) {
  localStorage.setItem('guest:lingmo:book-plan:8', '31')
  api.getBookPlan.mockResolvedValue(plan())
  api.listBookRuns.mockResolvedValue([{ id: 7, status: detail.run.status }])
  api.getBookRun.mockResolvedValue(detail)
  api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
  api.getBookReview.mockResolvedValue(null)
  const Host = defineComponent({
    setup() {
      const store = provideWholeBook(8)
      void store.init()
      return () => h(RunTaskStrip)
    },
  })
  const wrapper = mount(Host, { attachTo: document.body })
  await flushPromises()
  return wrapper
}

describe('RunTaskStrip · 全局任务胶囊条', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    api.listBookPlans.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
  })

  it('单行胶囊：状态 / 进度 / 卡点徽章 / 操作，旧 currentLine 不再常驻任务条', async () => {
    const wrapper = await mountStrip(runDetail([
      chapter(1, 'ADOPTED'),
      chapter(2, 'NEEDS_ATTENTION', { failureReason: '连续性检查未通过' }),
      chapter(3, 'RUNNING'),
    ]))

    const strip = wrapper.find('[data-run-header]')
    expect(strip.exists()).toBe(true)
    expect(strip.find('[data-run-status]').text()).toContain('生成中')
    expect(strip.find('[data-run-meta]').text()).toContain('第 1–3 章')
    expect(strip.find('[data-run-progress-count]').text()).toContain('已采用 1 / 3')
    expect(strip.find('[data-run-tokens]').text()).toContain('1,200')
    expect(strip.find('[data-run-current-line]').exists()).toBe(false)

    const blocked = strip.find('[data-run-blocked-count]')
    expect(blocked.attributes('aria-label')).toBe('有 1 个卡点待处理，定位到第 2 章')
    await blocked.trigger('click')
    expect(wrapper.findComponent(RunTaskStrip).emitted('select-chapter')?.[0]).toEqual([2])

    // 高频主操作常驻；低频/危险操作收进 ⋯ 菜单
    expect(strip.find('[data-run-pause]').exists()).toBe(true)
    expect(strip.find('[data-run-cancel]').exists()).toBe(false)
    expect(strip.find('[data-run-more]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('⋯ 菜单 → 取消任务：Dialog 二次确认，未确认不调接口', async () => {
    const wrapper = await mountStrip(runDetail([
      chapter(1, 'RUNNING'),
      chapter(2, 'PENDING'),
    ], { actions: ['pause', 'cancel'] }))

    await wrapper.find('[data-run-more]').trigger('click')
    const cancelItem = wrapper.find('[data-run-cancel]')
    expect(cancelItem.exists()).toBe(true)
    expect(api.cancelBookRun).not.toHaveBeenCalled()

    await cancelItem.trigger('click')
    await flushPromises()
    expect(api.cancelBookRun).not.toHaveBeenCalled()
    const dialog = document.body.querySelector('[data-cancel-dialog]')
    expect(dialog).not.toBeNull()
    expect(document.body.textContent).toContain('确认取消整书任务？')

    api.cancelBookRun.mockResolvedValue({})
    api.getBookRun.mockResolvedValue(runDetail([chapter(1, 'CANCELLED')], { status: 'CANCELLED', actions: [] }))
    const confirm = document.body.querySelector('[data-cancel-confirm]') as HTMLButtonElement
    confirm.click()
    await flushPromises()
    expect(api.cancelBookRun).toHaveBeenCalledWith(8, 7, 1)
    wrapper.unmount()
  })

  it('⋯ 菜单 → 切换模式继续：Dialog 选择模式后创建后继任务（携带来源任务）', async () => {
    const wrapper = await mountStrip(runDetail([
      chapter(1, 'ADOPTED'),
      chapter(2, 'ADOPTED'),
      chapter(3, 'ADOPTED'),
    ], { status: 'READY', actions: ['cancel'] }))

    // READY 状态：暂停/继续不常驻，切换模式与取消在 ⋯ 菜单
    expect(wrapper.find('[data-run-pause]').exists()).toBe(false)
    await wrapper.find('[data-run-more]').trigger('click')
    const switchItem = wrapper.find('[data-switch-open]')
    expect(switchItem.exists()).toBe(true)
    await switchItem.trigger('click')
    await flushPromises()

    const dialog = document.body.querySelector('[data-switch-run]')
    expect(dialog).not.toBeNull()
    api.createBookRun.mockResolvedValue({ id: 9, status: 'QUEUED' })
    api.getBookRun.mockResolvedValue(runDetail([chapter(1, 'ADOPTED')], { id: 9, status: 'QUEUED' }))
    api.listBookRuns.mockResolvedValue([{ id: 9, status: 'QUEUED' }])
    const confirm = document.body.querySelector('[data-switch-confirm]') as HTMLButtonElement
    confirm.click()
    await flushPromises()

    expect(api.createBookRun).toHaveBeenCalledWith(8, expect.objectContaining({
      sourceRunId: 7,
      executionMode: 'AUTONOMOUS',
      trialEnabled: false,
    }))
    wrapper.unmount()
  })

  it('SSE 连接状态徽章：connected/idle 静默，reconnecting 显示实时重连中，fallback 显示轮询模式', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'RUNNING' }])
    api.getBookRun.mockResolvedValue(runDetail([chapter(1, 'RUNNING'), chapter(2, 'PENDING')]))
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
    api.getBookReview.mockResolvedValue(null)
    let storeRef!: ReturnType<typeof provideWholeBook>
    const Host = defineComponent({
      setup() {
        storeRef = provideWholeBook(8)
        void storeRef.init()
        return () => h(RunTaskStrip)
      },
    })
    const wrapper = mount(Host, { attachTo: document.body })
    await flushPromises()

    expect(wrapper.find('[data-stream-status]').exists()).toBe(false)

    storeRef.streamState.value = 'connected'
    await flushPromises()
    expect(wrapper.find('[data-stream-status]').exists()).toBe(false)

    storeRef.streamState.value = 'reconnecting'
    await flushPromises()
    expect(wrapper.find('[data-stream-status="reconnecting"]').text()).toContain('实时重连中')

    // 同时存在轮询重连与 SSE 重连时，折叠 data-run-reconnecting 避免双旋转胶囊
    storeRef.reconnecting.value = true
    await flushPromises()
    expect(wrapper.find('[data-stream-status="reconnecting"]').exists()).toBe(true)
    expect(wrapper.find('[data-run-reconnecting]').exists()).toBe(false)

    storeRef.streamState.value = 'fallback'
    await flushPromises()
    expect(wrapper.find('[data-stream-status="fallback"]').text()).toContain('轮询模式')
    expect(wrapper.find('[data-run-reconnecting]').exists()).toBe(true)

    wrapper.unmount()
  })

  it('前缀过期时展示「基于最新正文重建任务」并确认后调用重建接口切到新任务', async () => {
    const stale = runDetail([chapter(1, 'ADOPTED'), chapter(2, 'READY')], {
      status: 'NEEDS_ATTENTION', detail: '已绑定的前文正文版本冲突，第 1 章', actions: ['pause', 'cancel'],
    })
    api.getBookRun.mockResolvedValueOnce(stale).mockResolvedValueOnce(runDetail(
      [chapter(1, 'ADOPTED'), chapter(2, 'PENDING')], { id: 9, status: 'QUEUED', actions: ['pause', 'cancel'] },
    ))
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'NEEDS_ATTENTION' }])
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
    api.getBookReview.mockResolvedValue(null)
    api.rebuildBookRun.mockResolvedValue({ id: 9 })
    let storeRef!: ReturnType<typeof provideWholeBook>
    const Host = defineComponent({
      setup() {
        storeRef = provideWholeBook(8)
        void storeRef.init()
        return () => h(RunTaskStrip)
      },
    })
    const wrapper = mount(Host, { attachTo: document.body })
    await flushPromises()

    const rebuildBtn = wrapper.find('[data-run-rebuild]')
    expect(rebuildBtn.exists()).toBe(true)
    expect(wrapper.text()).toContain('已绑定的前文正文版本冲突，第 1 章')
    await rebuildBtn.trigger('click')
    await flushPromises()

    const confirm = document.body.querySelector('[data-rebuild-confirm]') as HTMLButtonElement | null
    expect(confirm).not.toBeNull()
    expect(api.rebuildBookRun).not.toHaveBeenCalled()
    confirm!.click()
    await flushPromises()

    expect(api.rebuildBookRun).toHaveBeenCalledWith(8, 7, 1)
    expect(storeRef.run.value?.run.id).toBe(9)
    wrapper.unmount()
  })
})