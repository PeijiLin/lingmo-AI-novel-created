import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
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
  retryRunChapter: vi.fn(),
  adoptBookRun: vi.fn(),
  adoptionConflicts: vi.fn(() => null as unknown),
  resolveContinuityIssue: vi.fn(),
  resolveContinuityIssues: vi.fn(),
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() }),
}))

import ChapterWorkbench from '../ChapterWorkbench.vue'
import { provideWholeBook } from '@/composables/useWholeBookStore'
import type { BookPlanVo, BookRunChapter, BookRunDetail } from '@/api/wholeBook'

function plan(overrides: Partial<BookPlanVo> = {}): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 2,
    version: 3,
    status: 'CONFIRMED',
    intent: { synopsis: '雨夜小城的旧邮差', targetTotalWords: 30000, chapterCount: 2, targetChapterWords: 2500 },
    content: {
      mainPlot: '一封迟到二十年的信',
      volumes: [
        { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2, goal: '雾港初冬。' },
      ],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
    ...overrides,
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
    actualWords: 0,
    ...extra,
  } as BookRunChapter
}

function runDetail(chapters: BookRunChapter[], extra: Record<string, unknown> = {}): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 3, version: 1,
      startOrdinal: 1, endOrdinal: 2, status: 'PAUSED', trialEnabled: false, trialConfirmed: false,
      actions: ['pause', 'resume', 'cancel'], policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...extra,
    },
    chapters,
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

function activity(events: unknown[] = [], current: Record<string, unknown> = {}) {
  return {
    current: { runStatus: 'PAUSED', ...current },
    progress: { adopted: 0, ready: 1, running: 0, pending: 1, total: 2 },
    events,
  }
}

async function mountWorkbench() {
  let store!: ReturnType<typeof provideWholeBook>
  const Host = defineComponent({
    setup() {
      store = provideWholeBook(8)
      void store.init()
      return () => h(ChapterWorkbench)
    },
  })
  const wrapper = mount(Host, {
    attachTo: document.body,
    global: {
      stubs: {
        RouterLink: {
          props: ['to'],
          template: '<a :href="typeof to === \'string\' ? to : to?.path"><slot /></a>',
        },
      },
    },
  })
  await flushPromises()
  await nextTick()
  await flushPromises()
  return { wrapper, store }
}

function baseApi() {
  localStorage.setItem('guest:lingmo:book-plan:8', '31')
  api.getBookPlan.mockResolvedValue(plan())
  api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
  api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
  api.getBookReview.mockResolvedValue(null)
  api.getRunActivity.mockResolvedValue(activity())
}

describe('ChapterWorkbench · 右栏单章工作台', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    for (const value of Object.values(api)) {
      if (typeof value === 'function' && 'mockReset' in value) {
        (value as ReturnType<typeof vi.fn>).mockReset()
      }
    }
    localStorage.clear()
  })

  it('READY：候选稿/审校理由/LOW 折叠/连续性裁定/过程折叠展开与章头主操作', async () => {
    baseApi()
    const events = Array.from({ length: 6 }, (_, i) => ({
      id: `e${i + 1}`,
      at: '2026-12-18T10:00:00',
      kind: i % 2 === 0 ? 'STAGE' : 'TOOL',
      chapterOrdinal: 1,
      label: `步骤 ${i + 1}`,
      detail: `详情 ${i + 1}`,
    }))
    api.getRunActivity.mockResolvedValue(activity(events, { chapterOrdinal: 1, stage: 'WRITING' }))
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, attempt: 2, actualWords: 1846, targetWords: 2500 }),
      chapter(2, 'PENDING'),
    ]))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11,
      revision: 2,
      draftId: 51,
      expectedContentRevision: 1,
      text: '第一段候选正文。\n\n第二段候选正文。',
      snapshotId: 1,
      fingerprint: 'f',
      review: {
        approved: true,
        overallScore: 8,
        issues: [
          { severity: 'HIGH', type: 'TIMELINE', evidence: '第 1 章定稿', problem: '时间线冲突：铃声早于子时', suggestion: '改为子时初刻' },
          { severity: 'MEDIUM', type: 'PACING', evidence: '对白缺少动作', problem: '对白节奏略拖', suggestion: '合并第二段' },
          { severity: 'LOW', type: 'STYLE_DRIFT', evidence: '用语偏现代', problem: '个别用词偏现代', suggestion: '调整用词' },
        ],
      },
      continuity: {
        status: 'PASSED',
        report: {
          summary: '连续性检查通过 2 项',
          warnings: ['第 7 章引用需复核'],
          checks: [
            { checkId: 'c1', kind: 'TIMELINE', description: '时间线核对', verdict: 'PASS' },
            { checkId: 'c2', kind: 'POV', description: '视角一致性', verdict: 'WARN', reason: '视角短暂漂移' },
          ],
        },
      },
    })

    const { wrapper, store } = await mountWorkbench()
    const root = wrapper.find('[data-chapter-workbench]')
    expect(root.exists()).toBe(true)
    expect(root.find('[data-chapter-kicker]').text()).toContain('当前章 · 第 1 章')
    expect(root.find('[data-chapter-kicker]').text()).toContain('卷一')
    const title = root.find('[data-chapter-title]')
    expect(title.text()).toBe('铜铃')
    expect(title.attributes('tabindex')).toBe('-1')
    expect(root.find('[data-chapter-state-pill]').text()).toContain('● 待采用')
    expect(root.find('[data-chapter-goal]').text()).toContain('发现旧信')

    expect(root.find('[data-action-rewrite]').text()).toContain('换版重写')
    expect(root.find('[data-action-adopt]').text()).toContain('采用 AI 稿')

    const draft = root.find('[data-draft-card]')
    expect(draft.text()).toContain('候选稿 v2')
    expect(draft.find('[data-draft-meta]').text()).toContain('1,846')
    expect(draft.find('[data-draft-badge]').text()).toContain('1 条 HIGH')
    expect(draft.find('[data-candidate-text]').text()).toContain('第一段候选正文。')
    expect(draft.find('[data-candidate-text]').text()).toContain('第二段候选正文。')

    const review = root.find('[data-review-card]')
    expect(review.text()).toContain('审校理由')
    expect(review.text()).toContain('HIGH')
    expect(review.text()).toContain('时间线冲突：铃声早于子时')
    expect(review.text()).toContain('对白节奏略拖')
    expect(review.text()).toContain('结论')
    expect(review.text()).toContain('依据')
    expect(review.text()).toContain('建议')
    expect(review.text()).toContain('连续性检查通过 2 项')
    expect(review.find('[data-continuity-warning]').text()).toContain('第 7 章引用需复核')
    const continuityCheck = review.find('[data-continuity-check="c2"]')
    expect(continuityCheck.text()).toContain('视角一致性')
    expect(continuityCheck.find('[data-adjudicate="c2"]').text()).toContain('裁定误报')

    const low = review.find('[data-review-low]')
    expect(low.exists()).toBe(true)
    expect((low.element as HTMLDetailsElement).open).toBe(false)
    expect(low.text()).toContain('另有 1 条低优先建议，默认折叠')
    expect(low.text()).toContain('个别用词偏现代')

    const process = root.find('[data-process-card]')
    expect(process.text()).toContain('本章过程')
    expect(process.find('[data-ink-trace]').exists()).toBe(true)
    expect(process.findAll('[data-trace-entry]')).toHaveLength(4)
    expect(process.text()).toContain('来源：实时步骤与持久化活动归约后的同一份轨迹')
    await process.find('[data-process-expand]').trigger('click')
    expect(process.findAll('[data-trace-entry]')).toHaveLength(6)
    expect(process.find('[data-process-expand]').text()).toContain('收起完整步骤')

    api.resolveContinuityIssue.mockResolvedValue({})
    await continuityCheck.find('[data-adjudicate="c2"]').trigger('click')
    await flushPromises()
    expect(api.resolveContinuityIssue).toHaveBeenCalledWith(8, 7, 'k1', 'c2', expect.objectContaining({
      expectedVersion: 1, candidateId: 11, candidateRevision: 2,
    }))
    expect(store.selectedOrdinal.value).toBe(1)
    wrapper.unmount()
  })

  it('单章采用：点击采用 AI 稿提交当前章候选绑定，失败保留当前章并给内联错误', async () => {
    baseApi()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, attempt: 2, actualWords: 1846 }),
      chapter(2, 'PENDING'),
    ]))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11, revision: 2, draftId: 51, expectedContentRevision: 1,
      text: '候选正文', snapshotId: 1, fingerprint: 'f',
    })
    const { wrapper, store } = await mountWorkbench()
    api.adoptBookRun.mockResolvedValueOnce({ chapters: [{ ordinal: 1 }], conflicts: [] })
    await wrapper.find('[data-action-adopt]').trigger('click')
    await flushPromises()

    expect(api.adoptBookRun).toHaveBeenCalledWith(8, 7, 1, [
      expect.objectContaining({ chapterKey: 'k1', candidateId: 11, draftId: 51, expectedContentRevision: 1 }),
    ])
    expect(store.selectedOrdinal.value).toBe(1)

    api.adoptBookRun.mockRejectedValueOnce(new Error('阅读进度已变化'))
    api.getBookRun.mockResolvedValueOnce(runDetail([
      chapter(1, 'READY', { candidateId: 11, attempt: 2, actualWords: 1846 }),
      chapter(2, 'PENDING'),
    ]))
    // 采用失败（非冲突）留在当前章并显示内联错误
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11, revision: 2, draftId: 51, expectedContentRevision: 1,
      text: '候选正文', snapshotId: 1, fingerprint: 'f',
    })
    await wrapper.find('[data-action-adopt]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-chapter-error]').text()).toContain('阅读进度已变化')
    expect(wrapper.find('[data-chapter-title]').text()).toBe('铜铃')
    wrapper.unmount()
  })

  it('采用时候选拉取失败（过期页签）：刷新运行详情使界面自愈到已采用状态', async () => {
    baseApi()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, attempt: 2, actualWords: 1846 }),
      chapter(2, 'PENDING'),
    ]))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11, revision: 2, draftId: 51, expectedContentRevision: 1,
      text: '候选正文', snapshotId: 1, fingerprint: 'f',
    })
    const { wrapper } = await mountWorkbench()
    // 另一页签已采用成功：本页签快照过期，候选接口对已采用章抛「尚未就绪」
    api.getRunChapterCandidate.mockRejectedValueOnce(new Error('章节候选稿尚未就绪'))
    api.getBookRun.mockResolvedValueOnce(runDetail([
      chapter(1, 'ADOPTED', { candidateId: 11, attempt: 2, actualWords: 1846, adoptedContentRevision: 2, continuityReady: true }),
      chapter(2, 'PENDING'),
    ]))
    await wrapper.find('[data-action-adopt]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-action-adopt]').exists()).toBe(false)
    expect(wrapper.find('[data-chapter-error]').exists()).toBe(false)
    expect(wrapper.find('[data-chapter-workbench]').text()).toContain('定稿')
    wrapper.unmount()
  })

  it('采用 40900 冲突：冲突消息在工作台内联可见，不静默失败', async () => {
    baseApi()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, attempt: 2, actualWords: 1846 }),
      chapter(2, 'PENDING'),
    ]))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11, revision: 2, draftId: 51, expectedContentRevision: 1,
      text: '候选正文', snapshotId: 1, fingerprint: 'f',
    })
    api.adoptionConflicts.mockReturnValue([{
      type: 'RUN_VERSION', ordinal: 1, message: '整书任务版本已变化，请刷新后重试',
    }])
    api.adoptBookRun.mockRejectedValueOnce(new Error('整书任务版本已变化，请刷新后重试'))
    const { wrapper } = await mountWorkbench()
    await wrapper.find('[data-action-adopt]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-adopt-conflicts]').exists()).toBe(true)
    expect(wrapper.find('[data-adopt-conflicts]').text()).toContain('整书任务版本已变化，请刷新后重试')
    wrapper.unmount()
  })

  it('RUNNING：实时进度卡 + 本章过程，不出现空稿纸与采用/重写入口', async () => {
    baseApi()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(2, 'RUNNING', { currentStage: 'WRITING', actualWords: 620, targetWords: 2000, continuityReady: false }),
    ], { startOrdinal: 2, endOrdinal: 2 }))
    api.getRunActivity.mockResolvedValue(activity([
      { id: 'r1', kind: 'STAGE', chapterOrdinal: 2, label: '写作 · Writer 第 1 步' },
    ], { runStatus: 'RUNNING', chapterOrdinal: 2, stage: 'WRITING' }))
    const { wrapper } = await mountWorkbench()

    const root = wrapper.find('[data-chapter-workbench]')
    expect(root.find('[data-chapter-state-pill]').text()).toContain('◐ 进行中')
    expect(root.find('[data-draft-card]').exists()).toBe(false)
    const live = root.find('[data-live-card]')
    expect(live.exists()).toBe(true)
    expect(live.text()).toContain('写作中 · 候选稿尚未生成')
    expect(live.find('[data-live-stage]').text()).toContain('写作')
    const bar = live.find('[role="progressbar"]')
    expect(bar.attributes('aria-valuenow')).toBe('31')
    expect(bar.attributes('aria-valuemin')).toBe('0')
    expect(bar.attributes('aria-valuemax')).toBe('100')
    expect(live.text()).toContain('620')
    expect(live.text()).toContain('2,000')
    expect(live.find('[data-live-skeleton]').exists()).toBe(true)
    expect(root.find('[data-action-adopt]').exists()).toBe(false)
    expect(root.find('[data-action-rewrite]').exists()).toBe(false)
    expect(root.find('[data-process-card]').exists()).toBe(true)
    expect(api.getRunChapterCandidate).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('PENDING / 计划有章但任务无行：只显示排队说明与章节目标，不加载候选稿', async () => {
    baseApi()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'ADOPTED', { candidateId: 10, adoptedContentRevision: 2, actualWords: 2400, continuityReady: true }),
    ], { startOrdinal: 1, endOrdinal: 2 }))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 10, revision: 2, text: '已采用正文', snapshotId: 1, fingerprint: 'f',
    })
    const { wrapper, store } = await mountWorkbench()

    expect(store.selectedOrdinal.value).toBe(2)
    const root = wrapper.find('[data-chapter-workbench]')
    expect(root.find('[data-chapter-kicker]').text()).toContain('第 2 章')
    expect(root.find('[data-chapter-goal]').text()).toContain('冰下寻铃')
    expect(root.find('[data-chapter-state-pill]').text()).toContain('○ 待写')
    expect(root.find('[data-pending-card]').text()).toContain('第 2 章尚未开始')
    expect(root.find('[data-pending-card]').text()).toContain('排队中')
    expect(root.find('[data-draft-card]').exists()).toBe(false)
    expect(root.find('[data-live-card]').exists()).toBe(false)
    expect(root.find('[data-process-card]').exists()).toBe(false)
    expect(root.find('[data-action-adopt]').exists()).toBe(false)
    expect(root.find('[data-action-rewrite]').exists()).toBe(false)
    expect(api.getRunChapterCandidate).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('NEEDS_ATTENTION：role=alert 卡点条 + 去处理事件/重试本章，仍展示候选稿，失败内联报错', async () => {
    baseApi()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'NEEDS_ATTENTION', {
        candidateId: 11, attempt: 1, continuityReady: false, failureReason: '连续性检查未通过：旧名册已焚',
      }),
      chapter(2, 'PENDING'),
    ]))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11, revision: 1, draftId: 51, expectedContentRevision: 1,
      text: '阻断候选第一段\n阻断候选第二段', snapshotId: 1, fingerprint: 'f',
      continuity: {
        status: 'BLOCKED',
        report: {
          summary: '旧名册冲突，连续性检查未通过',
          checks: [
            { checkId: 'c1', kind: 'CONTINUITY', description: '旧名册下落冲突', verdict: 'BLOCKED', reason: '第 2 章已焚毁名册' },
          ],
        },
      },
    })
    const { wrapper } = await mountWorkbench()
    const root = wrapper.find('[data-chapter-workbench]')

    const alert = root.find('[data-blocked-alert]')
    expect(alert.exists()).toBe(true)
    expect(alert.attributes('role')).toBe('alert')
    expect(alert.text()).toContain('第 1 章「铜铃」卡点待处理')
    expect(alert.text()).toContain('连续性检查未通过：旧名册已焚')
    expect(alert.find('[data-blocked-handle]').text()).toContain('去处理')
    expect(alert.find('[data-blocked-retry]').text()).toContain('重试本章')

    expect(root.find('[data-chapter-state-pill]').text()).toContain('! 卡点')
    expect(root.find('[data-action-rewrite]').exists()).toBe(true)
    expect(root.find('[data-action-adopt]').exists()).toBe(false)
    expect(root.find('[data-draft-card]').text()).toContain('阻断候选第一段')

    await alert.find('[data-blocked-handle]').trigger('click')
    expect(wrapper.findComponent(ChapterWorkbench).emitted('handle')).toHaveLength(1)

    api.retryRunChapter.mockRejectedValueOnce(new Error('任务版本过期'))
    await alert.find('[data-blocked-retry]').trigger('click')
    await flushPromises()
    expect(api.retryRunChapter).toHaveBeenCalledWith(8, 7, 'k1', expect.objectContaining({
      mode: 'EXTRACTION', expectedVersion: 1, candidateId: 11,
    }))
    expect(root.find('[data-chapter-error]').text()).toContain('任务版本过期')
    expect(root.find('[data-chapter-title]').text()).toBe('铜铃')
    wrapper.unmount()
  })

  it('ADOPTED：展示定稿卡、正典写入说明与「在创作台打开」/换版重写', async () => {
    baseApi()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'ADOPTED', {
        candidateId: 11, attempt: 3, adoptedContentRevision: 3, actualWords: 2418, continuityReady: true,
      }),
    ], { startOrdinal: 1, endOrdinal: 1 }))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11, revision: 3, text: '定稿第一段\n\n定稿第二段', snapshotId: 1, fingerprint: 'f', review: { issues: [] },
    })
    const { wrapper } = await mountWorkbench()
    const root = wrapper.find('[data-chapter-workbench]')

    expect(root.find('[data-chapter-state-pill]').text()).toContain('✓ 已采用')
    const draft = root.find('[data-draft-card]')
    expect(draft.text()).toContain('定稿 · 铜铃')
    expect(draft.text()).toContain('定稿 v3')
    expect(draft.text()).toContain('2,418')
    expect(draft.find('[data-draft-badge]').text()).toContain('已写入正典')
    expect(draft.find('[data-adopted-note]').text()).toContain('已采用并写入正典')
    expect(draft.find('[data-candidate-text]').text()).toContain('定稿第一段')
    const link = root.find('[data-action-open-creator]')
    expect(link.text()).toContain('在创作台打开')
    expect(link.attributes('href')).toBe('/creator/8')
    expect(root.find('[data-action-rewrite]').exists()).toBe(true)
    expect(root.find('[data-action-adopt]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('CANCELLED：标题划线、作废说明，不提供采用/重写/重试', async () => {
    baseApi()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'CANCELLED', { failureReason: '任务取消后未交付' }),
    ], { startOrdinal: 1, endOrdinal: 1 }))
    const { wrapper } = await mountWorkbench()
    const root = wrapper.find('[data-chapter-workbench]')

    expect(root.find('[data-chapter-state-pill]').text()).toContain('× 已取消')
    expect(root.find('[data-chapter-title]').classes()).toContain('line-through')
    expect(root.find('[data-cancelled-card]').text()).toContain('作废')
    expect(root.find('[data-cancelled-card]').text()).toContain('任务取消后未交付')
    expect(root.find('[data-action-adopt]').exists()).toBe(false)
    expect(root.find('[data-action-rewrite]').exists()).toBe(false)
    expect(root.find('[data-blocked-retry]').exists()).toBe(false)
    expect(root.find('[data-draft-card]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('切换选中章按新章幂等加载候选并清除旧章内联错误', async () => {
    baseApi()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, attempt: 1, actualWords: 1800 }),
      chapter(2, 'READY', { candidateId: 12, attempt: 1, actualWords: 1900 }),
    ]))
    api.getRunChapterCandidate.mockImplementation(async (_bookId: number, _runId: number, key: string) => {
      if (key === 'k1') throw new Error('候选稿读取失败')
      return { id: 12, revision: 1, text: '第二章候选正文', snapshotId: 1, fingerprint: 'f' }
    })
    const { wrapper, store } = await mountWorkbench()

    expect(wrapper.find('[data-chapter-title]').text()).toBe('铜铃')
    expect(wrapper.find('[data-chapter-error]').text()).toContain('候选稿读取失败')
    store.selectOrdinal(2)
    await flushPromises()
    await nextTick()
    await flushPromises()
    expect(wrapper.find('[data-chapter-title]').text()).toBe('薄冰')
    expect(wrapper.find('[data-chapter-error]').exists()).toBe(false)
    expect(wrapper.find('[data-candidate-text]').text()).toContain('第二章候选正文')
    expect(api.getRunChapterCandidate).toHaveBeenLastCalledWith(8, 7, 'k2')
    wrapper.unmount()
  })
})
