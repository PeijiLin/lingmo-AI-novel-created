import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h, ref } from 'vue'
import type { BookPlanVo, BookRunChapter, BookRunDetail, BookVolumeReview } from '@/api/wholeBook'

const api = vi.hoisted(() => ({
  listBookPlans: vi.fn(),
  listBookRuns: vi.fn(),
  getBookPlan: vi.fn(),
  getBookRun: vi.fn(),
  getRunActivity: vi.fn(),
  getCreationCapabilities: vi.fn(),
  getBookReview: vi.fn(),
  adoptBookRun: vi.fn(),
  getRunChapterCandidate: vi.fn(),
  createBookRun: vi.fn(),
  refineBookVolume: vi.fn(),
  createBookReview: vi.fn(),
  isWholeBookUnavailable: () => false,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/api/wholeBookStream', () => ({
  streamBookRun: vi.fn(() => new Promise(() => {})),
}))
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import WholeBookCockpit from '../WholeBookCockpit.vue'
import { provideStudioShell, type StudioWorkspaceMode } from '../studioShell'
import { provideWholeBook, type WholeBookStore } from '@/composables/useWholeBookStore'

/** DropdownMenu/Item 桩：reka-ui Portal 在 jsdom 中不可达，按仓库规范验证交互契约 */
const DropdownMenuStub = defineComponent({
  name: 'DropdownMenu',
  setup(_, { slots }) {
    return () => h('div', { 'data-stub-dropdown': '' }, [slots.trigger?.(), slots.default?.()])
  },
})

const DropdownItemStub = defineComponent({
  name: 'DropdownItem',
  props: { disabled: Boolean },
  emits: ['select'],
  setup(props, { slots, emit }) {
    return () => h(
      'button',
      { type: 'button', disabled: props.disabled, onClick: (e: Event) => emit('select', e) },
      slots.default?.(),
    )
  },
})

function makePlan(overrides: Partial<BookPlanVo> = {}): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 2,
    version: 3,
    status: 'CONFIRMED',
    intent: { synopsis: '雾港长夜', targetTotalWords: 12000, chapterCount: 4, targetChapterWords: 3000 },
    content: {
      mainPlot: '追查铜铃旧案',
      volumes: [
        { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2, goal: '雾港初冬。' },
        { volumeKey: 'v2', volumeNo: 2, startOrdinal: 3, endOrdinal: 4, goal: '寒江来信。' },
      ],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 3000 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 3000 },
        { chapterKey: 'k3', title: '灯下故人', objective: '认出故人', plotTurn: '故人问铃', targetWords: 3000 },
        { chapterKey: 'k4', title: '雪夜来客', objective: '夜访渡口', plotTurn: '身份反转', targetWords: 3000 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
    ...overrides,
  } as BookPlanVo
}

function makeContinuationPlan(): BookPlanVo {
  return {
    id: 32,
    bookId: 8,
    revision: 3,
    version: 1,
    status: 'CONFIRMED',
    intent: { synopsis: '续写篇', targetTotalWords: 6000, chapterCount: 2, targetChapterWords: 3000 },
    content: {
      mainPlot: '承接前文',
      volumes: [
        { volumeKey: 'v2', volumeNo: 2, startOrdinal: 2, endOrdinal: 3, goal: '寒江续章。' },
      ],
      chapters: [
        { chapterKey: 'c2', title: '江风起', objective: '起风', plotTurn: '折信', targetWords: 3000 },
        { chapterKey: 'c3', title: '旧渡口', objective: '赴约', plotTurn: '旧友', targetWords: 3000 },
      ],
    },
    validationIssues: [],
    continuation: {
      startOrdinal: 2,
      prefix: [{ draftId: 101, ordinal: 1, contentRevision: 1 }],
      placeholders: [{ draftId: 102, ordinal: 2, contentRevision: 1 }],
    },
  } as BookPlanVo
}

function makeChapter(ordinal: number, status: BookRunChapter['status'], extra: Partial<BookRunChapter> = {}): BookRunChapter {
  return {
    chapterKey: `k${ordinal}`,
    ordinal,
    status,
    attempt: 1,
    candidateId: status === 'READY' || status === 'ADOPTED' || status === 'NEEDS_ATTENTION' ? ordinal * 10 + 1 : null,
    continuityReady: status === 'READY' || status === 'ADOPTED',
    targetWords: 3000,
    actualWords: status === 'ADOPTED' ? 2800 : status === 'READY' ? 2900 : 0,
    ...extra,
  }
}

function makeRun(chapters: BookRunChapter[], overrides: Partial<BookRunDetail['run']> = {}, usageTokens = 4500): BookRunDetail {
  return {
    run: {
      id: 7,
      bookId: 8,
      planId: 31,
      planVersion: 3,
      version: 1,
      startOrdinal: 1,
      endOrdinal: 4,
      status: 'RUNNING',
      trialEnabled: false,
      trialConfirmed: true,
      actions: ['pause', 'cancel', 'review'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...overrides,
    },
    chapters,
    totalTokens: usageTokens,
    usage: { usedTokens: usageTokens, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  }
}

async function mountCockpit(
  setupStore: (store: WholeBookStore) => void,
  props: { railCollapsed?: boolean; showExpandTable?: boolean } = {},
) {
  let store!: WholeBookStore
  const Host = defineComponent({
    setup() {
      store = provideWholeBook(8)
      store.plan.value = makePlan()
      setupStore(store)
      return () => h(WholeBookCockpit, props)
    },
  })
  const wrapper = mount(Host, {
    attachTo: document.body,
    global: {
      stubs: {
        DropdownMenu: DropdownMenuStub,
        DropdownItem: DropdownItemStub,
      },
    },
  })
  await flushPromises()
  return { wrapper, cockpit: wrapper.findComponent(WholeBookCockpit), store }
}

describe('WholeBookCockpit · 整书创作驾驶舱总览', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    api.listBookPlans.mockResolvedValue([])
    api.listBookRuns.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.refineBookVolume.mockResolvedValue(makePlan({ status: 'GENERATING' }))
    api.getBookRun.mockResolvedValue(makeRun([]))
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
    api.getBookReview.mockResolvedValue(null)
    api.createBookRun.mockResolvedValue({ id: 9, status: 'QUEUED' })
    api.getRunChapterCandidate.mockResolvedValue({
      id: 21,
      revision: 1,
      text: '候选正文',
      snapshotId: 1,
      fingerprint: 'fp',
      draftId: 51,
      expectedContentRevision: 1,
    })
    api.adoptBookRun.mockResolvedValue({ chapters: [], conflicts: [] })
  })

  it('渲染 4 张语义 KPI 卡（去重卡点计数、实时流式字数、tokens）并支持续写规划连续序号 01/02', async () => {
    const { wrapper } = await mountCockpit((store) => {
      store.run.value = makeRun([
        makeChapter(1, 'ADOPTED', { actualWords: 2800 }),
        makeChapter(2, 'READY', { actualWords: 2900, pendingContinuityCount: 2 }),
        makeChapter(3, 'NEEDS_ATTENTION', { actualWords: 1500, continuityReady: false, pendingContinuityCount: 1 }),
        makeChapter(4, 'RUNNING', { actualWords: 100, continuityReady: false, currentStage: 'WRITING' }),
      ], {}, 6420)
      store.liveDrafts.value = {
        k4: { chapterKey: 'k4', ordinal: 4, stage: 'WRITING', status: 'STREAMING', text: '雪落渡口，孤灯摇曳。', words: 1200 },
      }
    })

    expect(wrapper.find('[data-kpi-adopted]').text()).toContain('1 / 4')
    expect(wrapper.find('[data-kpi-ready]').text()).toContain('1')
    // 第 2 章 READY 但有 pendingContinuityCount=2；第 3 章 NEEDS_ATTENTION 且有 pendingContinuityCount=1 -> 去重共 2 章
    expect(wrapper.find('[data-kpi-attention]').text()).toContain('2')
    expect(wrapper.find('[data-kpi-attention]').classes().join(' ')).toContain('cinnabar')
    // 2800 + 2900 + 1500 + 1200 (liveDraft) = 8,400 / 12,000
    const wordsCard = wrapper.find('[data-kpi-words]').text()
    expect(wordsCard).toContain('8,400')
    expect(wordsCard).toContain('12,000')
    expect(wordsCard).toContain('6,420')
    wrapper.unmount()

    // 续写规划（startOrdinal = 2）：第 2、3 章渲染连续卡片序号 01、02，无阻断时显示静音提示
    const cont = await mountCockpit((store) => {
      store.plan.value = makeContinuationPlan()
      store.run.value = makeRun([
        makeChapter(2, 'ADOPTED', { chapterKey: 'c2', actualWords: 2600 }),
        makeChapter(3, 'RUNNING', { chapterKey: 'c3', actualWords: 0, continuityReady: false, currentStage: 'WRITING' }),
      ], { planId: 32, startOrdinal: 2, endOrdinal: 3 }, 1200)
      store.liveDrafts.value = {
        c3: { chapterKey: 'c3', ordinal: 3, stage: 'WRITING', status: 'STREAMING', text: '江上起雾。', words: 850 },
      }
    })
    const cards = cont.wrapper.findAll('[data-cockpit-card]')
    expect(cards.map((c) => c.attributes('data-cockpit-card'))).toEqual(['2', '3'])
    expect(cards[0].text()).toContain('01')
    expect(cards[1].text()).toContain('02')
    expect(cont.wrapper.find('[data-kpi-attention]').text()).toContain('无阻断')
    expect(cont.wrapper.find('[data-kpi-words]').text()).toContain('3,450')
    expect(cont.wrapper.find('[data-kpi-words]').text()).toContain('6,000')
    cont.wrapper.unmount()
  })

  it('点击 KPI 卡与筛选胶囊双向同步并过滤可见章节卡片', async () => {
    const { wrapper } = await mountCockpit((store) => {
      store.run.value = makeRun([
        makeChapter(1, 'ADOPTED'),
        makeChapter(2, 'READY', { pendingContinuityCount: 1 }),
        makeChapter(3, 'NEEDS_ATTENTION', { continuityReady: false, pendingContinuityCount: 0 }),
        makeChapter(4, 'RUNNING', { continuityReady: false }),
      ])
    })

    expect(wrapper.findAll('[data-cockpit-card]')).toHaveLength(4)

    await wrapper.find('[data-kpi-ready]').trigger('click')
    expect(wrapper.find('[data-cockpit-filter="ready"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.findAll('[data-cockpit-card]').map((c) => c.attributes('data-cockpit-card'))).toEqual(['2'])

    await wrapper.find('[data-kpi-attention]').trigger('click')
    expect(wrapper.find('[data-cockpit-filter="blocked"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.findAll('[data-cockpit-card]').map((c) => c.attributes('data-cockpit-card'))).toEqual(['2', '3'])

    await wrapper.find('[data-kpi-adopted]').trigger('click')
    expect(wrapper.find('[data-cockpit-filter="all"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.findAll('[data-cockpit-card]')).toHaveLength(4)

    await wrapper.find('[data-cockpit-filter="running"]').trigger('click')
    expect(wrapper.findAll('[data-cockpit-card]').map((c) => c.attributes('data-cockpit-card'))).toEqual(['4'])

    wrapper.unmount()
  })

  it('默认卡片视图；切换 SegmentedControl 到进度表挂载 RunMatrixView 并在允许时显示展开全宽表格按钮', async () => {
    const { wrapper, cockpit } = await mountCockpit(
      (store) => {
        store.run.value = makeRun([
          makeChapter(1, 'ADOPTED'),
          makeChapter(2, 'READY'),
        ], { endOrdinal: 2 })
      },
      { showExpandTable: true, railCollapsed: false },
    )

    expect(wrapper.find('[data-cockpit-cards]').exists()).toBe(true)
    expect(wrapper.find('[data-run-matrix]').exists()).toBe(false)
    expect(wrapper.find('[data-expand-full-table]').exists()).toBe(false)
    expect(wrapper.find('[data-cockpit-body]').classes()).toContain('overflow-y-auto')
    expect(wrapper.find('[data-cockpit-body]').classes()).not.toContain('overflow-hidden')

    await wrapper.find('[data-cockpit-view-table]').trigger('click')
    expect(wrapper.find('[data-cockpit-cards]').exists()).toBe(false)
    expect(wrapper.find('[data-run-matrix]').exists()).toBe(true)

    const body = wrapper.find('[data-cockpit-body]')
    expect(body.classes()).toEqual(expect.arrayContaining([
      'min-h-0', 'flex-1', 'overflow-y-auto', 'lg:flex', 'lg:flex-col', 'lg:overflow-hidden',
    ]))
    expect(wrapper.find('[data-cockpit-toolbar]').classes()).toContain('shrink-0')
    expect(wrapper.find('[data-kpi-adopted]').element.parentElement?.classList.contains('shrink-0')).toBe(true)

    const matrixPane = wrapper.find('[data-cockpit-matrix-pane]')
    expect(matrixPane.exists()).toBe(true)
    expect(matrixPane.classes()).toEqual(expect.arrayContaining([
      'min-h-[320px]', 'lg:min-h-0', 'lg:flex-1', 'lg:overflow-hidden',
    ]))
    expect(matrixPane.find('[data-run-matrix]').exists()).toBe(true)

    await wrapper.find('[data-cockpit-review-toggle]').trigger('click')
    const reviewPane = wrapper.find('[data-cockpit-review-pane]')
    expect(reviewPane.exists()).toBe(true)
    expect(reviewPane.classes()).toEqual(expect.arrayContaining(['shrink-0', 'max-h-56', 'overflow-y-auto']))

    const expandBtn = wrapper.find('[data-expand-full-table]')
    expect(expandBtn.exists()).toBe(true)
    await expandBtn.trigger('click')
    expect(cockpit.emitted('toggle-rail')).toHaveLength(1)

    // railCollapsed=true 时隐藏展开全宽表格按钮
    const collapsed = await mountCockpit(
      (store) => {
        store.run.value = makeRun([makeChapter(1, 'ADOPTED')], { endOrdinal: 1 })
      },
      { showExpandTable: true, railCollapsed: true },
    )
    await collapsed.wrapper.find('[data-cockpit-view-table]').trigger('click')
    expect(collapsed.wrapper.find('[data-run-matrix]').exists()).toBe(true)
    expect(collapsed.wrapper.find('[data-expand-full-table]').exists()).toBe(false)
    collapsed.wrapper.unmount()

    wrapper.unmount()
  })

  it('规划管理菜单触发 history / extend / derive / refineVolume 并展示续写基线提示', async () => {
    const { wrapper, cockpit, store } = await mountCockpit((s) => {
      s.plan.value = makeContinuationPlan()
      s.run.value = makeRun([
        makeChapter(2, 'READY', { chapterKey: 'c2' }),
        makeChapter(3, 'PENDING', { chapterKey: 'c3' }),
      ], { planId: 32, startOrdinal: 2, endOrdinal: 3 })
    })

    const refineSpy = vi.spyOn(store, 'refineVolume').mockResolvedValue()
    expect(wrapper.find('[data-cockpit-plan-menu]').exists()).toBe(true)
    expect(wrapper.find('[data-cockpit-continuation-hint]').text()).toContain('将从第 2 章开始续写')
    expect(wrapper.find('[data-cockpit-continuation-hint]').text()).toContain('已采用正文前缀 1 章')
    expect(wrapper.find('[data-cockpit-continuation-hint]').text()).toContain('绑定空占位章 1 个')

    await wrapper.find('[data-cockpit-plan-history]').trigger('click')
    await wrapper.find('[data-cockpit-plan-extend]').trigger('click')
    await wrapper.find('[data-cockpit-plan-derive]').trigger('click')
    await wrapper.find('[data-cockpit-plan-refine]').trigger('click')

    expect(cockpit.emitted('history')).toHaveLength(1)
    expect(cockpit.emitted('extend')).toHaveLength(1)
    expect(cockpit.emitted('derive')).toHaveLength(1)
    expect(refineSpy).toHaveBeenCalledWith('v2')

    wrapper.unmount()
  })

  it('展示继续生成下一段横幅与规划写完横幅并分别调用 startNextSegment / emit extend', async () => {
    async function mountInitialized(runDetail: BookRunDetail) {
      localStorage.setItem('guest:lingmo:book-plan:8', '31')
      api.getBookPlan.mockResolvedValue(makePlan())
      api.listBookRuns.mockResolvedValue([{ id: runDetail.run.id, status: runDetail.run.status }])
      api.getBookRun.mockResolvedValue(runDetail)
      let store!: WholeBookStore
      const Host = defineComponent({
        setup() {
          store = provideWholeBook(8)
          void store.init()
          return () => h(WholeBookCockpit)
        },
      })
      const wrapper = mount(Host, {
        attachTo: document.body,
        global: {
          stubs: {
            DropdownMenu: DropdownMenuStub,
            DropdownItem: DropdownItemStub,
          },
        },
      })
      await flushPromises()
      return { wrapper, cockpit: wrapper.findComponent(WholeBookCockpit), store }
    }

    const nextRun = await mountInitialized(makeRun([
      makeChapter(1, 'ADOPTED'),
      makeChapter(2, 'ADOPTED'),
    ], { status: 'READY', endOrdinal: 2 }))
    const startSpy = vi.spyOn(nextRun.store, 'startNextSegment').mockResolvedValue()
    const nextBtn = nextRun.wrapper.find('[data-cockpit-next-segment]')
    expect(nextBtn.exists()).toBe(true)
    expect(nextBtn.text()).toContain('继续生成第 3–4 章')
    await nextBtn.trigger('click')
    expect(startSpy).toHaveBeenCalledTimes(1)
    nextRun.wrapper.unmount()

    const exhausted = await mountInitialized(makeRun([
      makeChapter(1, 'ADOPTED'),
      makeChapter(2, 'ADOPTED'),
      makeChapter(3, 'ADOPTED'),
      makeChapter(4, 'ADOPTED'),
    ], { status: 'READY', endOrdinal: 4 }))
    const exhaustBtn = exhausted.wrapper.find('[data-cockpit-plan-exhausted]')
    expect(exhaustBtn.exists()).toBe(true)
    await exhaustBtn.trigger('click')
    expect(exhausted.cockpit.emitted('extend')).toHaveLength(1)
    exhausted.wrapper.unmount()
  })

  it('批量采用内联确认条复用 selectAllAdoptable / adoptSelected 且无朱砂按钮；卷末审查失败时自动展开', async () => {
    const failedReview: BookVolumeReview = {
      id: 5,
      bookId: 8,
      runId: 7,
      version: 1,
      status: 'FAILED',
      failureReason: '模型超时',
      createdAt: '2026-12-30T00:00:00Z',
    } as BookVolumeReview

    const { wrapper, store } = await mountCockpit((s) => {
      s.run.value = makeRun([
        makeChapter(1, 'READY'),
        makeChapter(2, 'READY'),
        makeChapter(3, 'PENDING'),
        makeChapter(4, 'PENDING'),
      ])
      s.review.value = failedReview
    })

    // 失败审查自动展开
    expect(wrapper.find('[data-cockpit-review-toggle]').text()).toContain('失败')
    expect(wrapper.find('[data-volume-review]').exists()).toBe(true)
    await wrapper.find('[data-cockpit-review-toggle]').trigger('click')
    expect(wrapper.find('[data-volume-review]').exists()).toBe(false)

    // 展开批量采用面板并全选 + 确认
    const selectSpy = vi.spyOn(store, 'selectAllAdoptable')
    const adoptSpy = vi.spyOn(store, 'adoptSelected').mockResolvedValue()
    await wrapper.find('[data-cockpit-batch-adopt]').trigger('click')
    await wrapper.find('[data-cockpit-batch-select-all]').trigger('click')
    expect(selectSpy).toHaveBeenCalledTimes(1)

    const confirmBtn = wrapper.find('[data-cockpit-batch-confirm]')
    expect(confirmBtn.exists()).toBe(true)
    expect(confirmBtn.text()).toContain('确认采用 2 章')
    expect(confirmBtn.classes()).not.toContain('bg-cinnabar')
    expect(confirmBtn.classes()).toContain('bg-ink-indigo')

    await confirmBtn.trigger('click')
    expect(adoptSpy).toHaveBeenCalledTimes(1)

    // 全组件严禁出现任何朱砂实心按钮
    for (const btn of wrapper.findAll('button')) {
      expect(btn.classes()).not.toContain('bg-cinnabar')
    }

    wrapper.unmount()
  })

  it('进度表模式下点击 KPI 与筛选胶囊过滤 RunMatrixView 行并支持空态重置筛选', async () => {
    const { wrapper } = await mountCockpit((store) => {
      store.run.value = makeRun([
        makeChapter(1, 'ADOPTED'),
        makeChapter(2, 'READY', { pendingContinuityCount: 1 }),
        makeChapter(3, 'NEEDS_ATTENTION', { continuityReady: false, pendingContinuityCount: 0 }),
        makeChapter(4, 'READY'),
      ])
    })

    await wrapper.find('[data-cockpit-view-table]').trigger('click')
    expect(wrapper.findAll('[data-matrix-row]')).toHaveLength(4)

    // 待采用 KPI：第 2、4 章，序号重排为 1、2
    await wrapper.find('[data-kpi-ready]').trigger('click')
    let rows = wrapper.findAll('[data-matrix-row]')
    expect(rows.map((r) => r.attributes('data-matrix-row'))).toEqual(['2', '4'])
    expect(rows.map((r) => r.find('td').text().trim())).toEqual(['1', '2'])

    // 卡点 KPI：第 2、3 章，序号重排为 1、2
    await wrapper.find('[data-kpi-attention]').trigger('click')
    rows = wrapper.findAll('[data-matrix-row]')
    expect(rows.map((r) => r.attributes('data-matrix-row'))).toEqual(['2', '3'])
    expect(rows.map((r) => r.find('td').text().trim())).toEqual(['1', '2'])

    // 进行中胶囊无匹配：显示空筛选状态，点击重置恢复全部
    await wrapper.find('[data-cockpit-filter="running"]').trigger('click')
    expect(wrapper.find('[data-matrix-empty-filter]').exists()).toBe(true)
    await wrapper.find('[data-matrix-filter-reset]').trigger('click')
    expect(wrapper.findAll('[data-matrix-row]')).toHaveLength(4)

    wrapper.unmount()
  })

  it('默认已采用 KPI 无朱砂底框、筛选自动展开折叠卷、无审查显示卷末审查且无可采用章收起批量面板', async () => {
    const { wrapper, store } = await mountCockpit((s) => {
      s.run.value = makeRun([
        makeChapter(1, 'READY'),
        makeChapter(2, 'ADOPTED'),
        makeChapter(3, 'NEEDS_ATTENTION', { continuityReady: false, pendingContinuityCount: 1 }),
        makeChapter(4, 'PENDING'),
      ])
    })

    // 1. 默认 filter='all' 时已采用卡不使用朱砂底框
    expect(wrapper.find('[data-kpi-adopted]').classes().join(' ')).not.toContain('cinnabar')
    // 2. 无审查报告时按钮文案为「卷末审查」而非「发起卷末审查」
    expect(wrapper.find('[data-cockpit-review-toggle]').text().trim()).toBe('卷末审查')

    // 3. 折叠卷二后点击「卡点」筛选自动展开卷二显示第 3 章
    await wrapper.find('[data-cockpit-vol-toggle="vol-v2"]').trigger('click')
    expect(wrapper.find('[data-cockpit-vol-toggle="vol-v2"]').attributes('aria-expanded')).toBe('false')
    await wrapper.find('[data-kpi-attention]').trigger('click')
    expect(wrapper.find('[data-cockpit-vol-toggle="vol-v2"]').attributes('aria-expanded')).toBe('true')
    expect(wrapper.find('[data-cockpit-card="3"]').isVisible()).toBe(true)

    // 4. 打开批量采用面板后若无可采用章则自动重置收起
    await wrapper.find('[data-cockpit-batch-adopt]').trigger('click')
    expect(wrapper.find('[data-cockpit-batch-panel]').exists()).toBe(true)
    store.run.value = makeRun([
      makeChapter(1, 'ADOPTED'),
      makeChapter(2, 'ADOPTED'),
      makeChapter(3, 'NEEDS_ATTENTION', { continuityReady: false, pendingContinuityCount: 1 }),
      makeChapter(4, 'PENDING'),
    ])
    await flushPromises()
    expect(wrapper.find('[data-cockpit-batch-panel]').exists()).toBe(false)
    // 后续重新出现可采用章时面板仍保持收起，避免意外弹出
    store.run.value = makeRun([
      makeChapter(1, 'READY'),
      makeChapter(2, 'ADOPTED'),
      makeChapter(3, 'NEEDS_ATTENTION', { continuityReady: false, pendingContinuityCount: 1 }),
      makeChapter(4, 'PENDING'),
    ])
    await flushPromises()
    expect(wrapper.find('[data-cockpit-batch-panel]').exists()).toBe(false)

    wrapper.unmount()
  })

  it('卷末审查问题章号可点击，联动 selectOrdinal 并切至阅读审阅模式', async () => {
    const openReader = vi.fn()
    let store!: WholeBookStore
    const Host = defineComponent({
      setup() {
        store = provideWholeBook(8)
        provideStudioShell({
          workspaceMode: ref<StudioWorkspaceMode>('cockpit'),
          openCockpit: vi.fn(),
          openReader,
          openBible: vi.fn(),
          openDirector: vi.fn(),
          todoOpenTick: ref(0),
          requestTodoOpen: vi.fn(),
        })
        store.plan.value = makePlan()
        store.run.value = makeRun([
          makeChapter(1, 'READY'),
          makeChapter(2, 'READY'),
        ], { endOrdinal: 2 })
        store.review.value = {
          id: 9,
          bookId: 8,
          runId: 7,
          planId: 31,
          startOrdinal: 1,
          endOrdinal: 2,
          scopeComplete: true,
          initiator: 'AUTHOR',
          version: 1,
          status: 'DONE',
          report: {
            summary: '发现 1 项问题',
            blockingCount: 1,
            warningCount: 0,
            infoCount: 0,
            deterministicIssues: [
              {
                severity: 'BLOCKING',
                chapterOrdinal: 2,
                kind: 'TIMELINE',
                description: '时间线矛盾',
                source: 'DETERMINISTIC',
                quoteVerified: true,
              },
            ],
            modelIssues: [],
          },
        }
        return () => h(WholeBookCockpit)
      },
    })
    const wrapper = mount(Host, {
      attachTo: document.body,
      global: { stubs: { DropdownMenu: DropdownMenuStub, DropdownItem: DropdownItemStub } },
    })
    await flushPromises()
    await wrapper.find('[data-cockpit-review-toggle]').trigger('click')
    await wrapper.find('[data-review-jump="2"]').trigger('click')
    expect(store.selectedOrdinal.value).toBe(2)
    expect(openReader).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })
})
