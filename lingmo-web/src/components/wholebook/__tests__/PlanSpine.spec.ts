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
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import PlanSpine from '../PlanSpine.vue'
import { provideWholeBook } from '@/composables/useWholeBookStore'
import type { BookPlanVo, BookRunDetail } from '@/api/wholeBook'

function plan(overrides: Partial<BookPlanVo> = {}): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 2,
    version: 3,
    status: 'CONFIRMED',
    intent: { synopsis: '雨夜小城的旧邮差', targetTotalWords: 30000, chapterCount: 4, targetChapterWords: 2500 },
    content: {
      mainPlot: '一封迟到二十年的信',
      volumes: [
        { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2, goal: '雾港初冬。' },
        { volumeKey: 'v2', volumeNo: 2, startOrdinal: 3, endOrdinal: 4, goal: '渡口风雪。' },
      ],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
        { chapterKey: 'k3', title: '灯下故人', objective: '认出故人', plotTurn: '问起铜铃', targetWords: 2500 },
        { chapterKey: 'k4', title: '渡船', objective: '遇见乘客', plotTurn: '不肯报名', targetWords: 2500 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
    ...overrides,
  } as BookPlanVo
}

function chapter(ordinal: number, status: string, extra: Record<string, unknown> = {}) {
  return {
    chapterKey: `k${ordinal}`,
    ordinal,
    status,
    attempt: 1,
    continuityReady: status === 'READY',
    targetWords: 2500,
    actualWords: status === 'ADOPTED' ? 2480 : 0,
    ...(status === 'READY' ? { candidateId: 10 + ordinal } : {}),
    ...extra,
  }
}

function runDetail(
  chapters: ReturnType<typeof chapter>[],
  extra: Record<string, unknown> = {},
): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 3, version: 1,
      startOrdinal: 1, endOrdinal: 4, status: 'PAUSED', trialEnabled: false, trialConfirmed: false,
      actions: ['pause', 'resume', 'cancel'], policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...extra,
    },
    chapters,
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

async function mountSpine(options: { bookName?: string } = {}) {
  const Host = defineComponent({
    setup() {
      const store = provideWholeBook(8)
      void store.init()
      return () => h(PlanSpine, { bookName: options.bookName })
    },
  })
  const wrapper = mount(Host, { attachTo: document.body })
  await flushPromises()
  return wrapper
}

describe('PlanSpine · 左栏卷章导航', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    api.listBookPlans.mockResolvedValue([])
    api.listBookRuns.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
  })

  it('规划头展示版本/统计/进度，卷组按章渲染符号与文字双通道状态', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'ADOPTED'),
      chapter(2, 'READY'),
      chapter(3, 'NEEDS_ATTENTION'),
      chapter(4, 'RUNNING'),
    ]))
    const wrapper = await mountSpine({ bookName: '长夜更夫' })
    const spine = wrapper.find('[data-plan-spine]')
    expect(spine.exists()).toBe(true)

    const head = spine.find('[data-spine-head]')
    expect(head.text()).toContain('整书规划')
    expect(head.text()).toContain('长夜更夫')
    expect(head.text()).toContain('✓ 第 2 版 · 已确认')
    expect(head.find('[data-spine-stat="adopted"]').text()).toContain('1')
    expect(head.find('[data-spine-stat="ready"]').text()).toContain('1')
    expect(head.find('[data-spine-stat="blocked"]').text()).toContain('1')
    // 规划管理菜单：4 个低频操作收进菜单，点击触发器后可见
    await head.find('[data-plan-menu-trigger]').trigger('click')
    expect(head.find('[data-plan-history]').text()).toContain('版本历史')
    expect(head.find('[data-extend-plan]').text()).toContain('扩展规划')
    expect(head.find('[data-refine-volume]').text()).toContain('细化当前卷')
    expect(head.find('[data-derive-plan]').text()).toContain('派生新版')
    await head.find('[data-plan-menu-trigger]').trigger('click')

    const groups = spine.findAll('[data-spine-group]')
    expect(groups).toHaveLength(2)
    expect(groups[0].text()).toContain('卷一 · 雾港初冬')
    expect(groups[0].text()).toContain('第 1–2 章')
    expect(groups[1].text()).toContain('卷二 · 渡口风雪')

    const rows = {
      1: spine.find('[data-spine-chapter="1"]'),
      2: spine.find('[data-spine-chapter="2"]'),
      3: spine.find('[data-spine-chapter="3"]'),
      4: spine.find('[data-spine-chapter="4"]'),
    }
    expect(rows[1].text()).toContain('01')
    expect(rows[1].text()).toContain('铜铃')
    expect(rows[1].text()).toContain('✓ 已采用')
    expect(rows[2].text()).toContain('● 待采用')
    expect(rows[3].text()).toContain('! 卡点')
    expect(rows[4].text()).toContain('◐ 进行中')
    expect(rows[3].attributes('aria-current')).toBe('true')
    expect(rows[3].attributes('aria-label')).toBe('第 3 章 灯下故人，卡点')
    expect(rows[1].attributes('aria-current')).toBeUndefined()

    const foot = spine.find('[data-spine-foot]')
    expect(foot.text()).toContain('2 卷 · 4 章')
    expect(foot.find('[data-next-pending]').text()).toContain('下一待处理章')
    wrapper.unmount()
  })

  it('筛选 chips / 下一待处理章 / 卷组折叠与规划管理菜单', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'ADOPTED'),
      chapter(2, 'READY'),
      chapter(3, 'NEEDS_ATTENTION'),
      chapter(4, 'READY'),
    ]))
    const wrapper = await mountSpine({ bookName: '长夜更夫' })
    const spine = wrapper.findComponent(PlanSpine)

    // 筛选 chips：待采用只剩 ready 章；卡点只剩 blocked 章
    await spine.find('[data-spine-filter="ready"]').trigger('click')
    expect(spine.findAll('[data-spine-chapter]').map((node) => node.attributes('data-spine-chapter'))).toEqual(['2', '4'])
    await spine.find('[data-spine-filter="blocked"]').trigger('click')
    expect(spine.findAll('[data-spine-chapter]').map((node) => node.attributes('data-spine-chapter'))).toEqual(['3'])
    await spine.find('[data-spine-filter="all"]').trigger('click')

    // 卷组折叠
    await spine.find('[data-vol-toggle="vol-v1"]').trigger('click')
    expect(spine.find('[data-vol-toggle="vol-v1"]').attributes('aria-expanded')).toBe('false')
    await spine.find('[data-vol-toggle="vol-v1"]').trigger('click')
    expect(spine.find('[data-vol-toggle="vol-v1"]').attributes('aria-expanded')).toBe('true')

    // 下一待处理章：优先首个卡点章（第 3 章）
    await spine.find('[data-next-pending]').trigger('click')
    expect(spine.emitted('select')?.at(-1)?.[0]).toMatchObject({ ordinal: 3 })
    wrapper.unmount()
  })

  it('点击可选章更新选中并派发 select，范围外章灰显不可选', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    api.getBookPlan.mockResolvedValue(plan())
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'ADOPTED'),
      chapter(2, 'READY'),
      chapter(3, 'RUNNING'),
    ], { startOrdinal: 1, endOrdinal: 3 }))
    const wrapper = await mountSpine()
    const spine = wrapper.findComponent(PlanSpine)

    const out = spine.find('[data-spine-chapter="4"]')
    expect(out.attributes('disabled')).toBeDefined()
    expect(out.text()).toContain('— 不在本次范围')

    await spine.find('[data-spine-chapter="2"]').trigger('click')
    expect(spine.emitted('select')?.[0]?.[0]).toMatchObject({ ordinal: 2 })
    expect(spine.find('[data-spine-chapter="2"]').attributes('aria-current')).toBe('true')
    expect(spine.find('[data-spine-chapter="1"]').attributes('aria-current')).toBeUndefined()
    wrapper.unmount()
  })

  it('旧版任务使用 runPlan 的章节与任务版徽标，不混入当前查看的新版', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '32')
    const current = plan({ id: 32, revision: 5, version: 6 })
    current.content!.chapters![0].title = '新版铜铃'
    const old = plan({ id: 31, revision: 2, version: 3 })
    old.content!.chapters![0].title = '旧版铜铃'
    api.getBookPlan.mockImplementation(async (_bookId: number, planId: number) => (planId === 32 ? current : old))
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'ADOPTED'),
      chapter(2, 'READY'),
    ], { planId: 31, planVersion: 3, startOrdinal: 1, endOrdinal: 2 }))
    const wrapper = await mountSpine({ bookName: '长夜更夫' })

    const head = wrapper.find('[data-spine-head]')
    expect(head.text()).toContain('任务基于 · 第 2 版')
    expect(wrapper.find('[data-spine-chapter="1"]').text()).toContain('旧版铜铃')
    expect(wrapper.text()).not.toContain('新版铜铃')
    wrapper.unmount()
  })

  it('无卷规划按任务范围合成「未分卷」平铺组，计划外章单列末尾', async () => {
    localStorage.setItem('guest:lingmo:book-plan:8', '31')
    const noVolumes = plan()
    noVolumes.content = { ...noVolumes.content, volumes: [] }
    api.getBookPlan.mockResolvedValue(noVolumes)
    api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'ADOPTED'),
      chapter(2, 'READY'),
      chapter(3, 'RUNNING'),
      chapter(5, 'READY', { chapterKey: 'k5' }),
    ], { startOrdinal: 1, endOrdinal: 4 }))
    const wrapper = await mountSpine()
    const groups = wrapper.findAll('[data-spine-group]')
    expect(groups[0].text()).toContain('未分卷')
    expect(groups[0].text()).toContain('第 1–4 章')
    expect(wrapper.find('[data-spine-chapter="4"]').text()).toContain('○ 待写')
    const last = groups[groups.length - 1]
    expect(last.attributes('data-spine-group')).toBe('out-of-plan')
    expect(last.text()).toContain('计划外章')
    expect(last.find('[data-spine-chapter="5"]').text()).toContain('◇ 计划外章')
    wrapper.unmount()
  })
})
