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
  getRewriteImpact: vi.fn(),
  retryRunChapter: vi.fn(),
  resolveContinuityIssue: vi.fn(),
  resolveContinuityIssues: vi.fn(),
  listRunIssues: vi.fn(),
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import ConflictActionPanel from '../ConflictActionPanel.vue'
import { provideWholeBook, type WholeBookStore } from '@/composables/useWholeBookStore'
import type { BookPlanVo, BookRunCandidate, BookRunChapter, BookRunDetail } from '@/api/wholeBook'

function planVo(): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 2,
    version: 3,
    status: 'CONFIRMED',
    intent: { synopsis: '雾港旧事', targetTotalWords: 40000, chapterCount: 4, targetChapterWords: 2500 },
    content: {
      mainPlot: '追查旧铃',
      volumes: [{ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 4, goal: '雾港初冬。' }],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
        { chapterKey: 'k3', title: '旧岸', objective: '查明旧船', plotTurn: '船名已毁', targetWords: 2500 },
        { chapterKey: 'k4', title: '灯塔', objective: '守夜人现身', plotTurn: '火光断续', targetWords: 2500 },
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
    candidateId: ordinal * 10 + 1,
    continuityReady: status === 'READY' || status === 'ADOPTED',
    targetWords: 2500,
    actualWords: 2200,
    ...extra,
  } as BookRunChapter
}

function runDetail(chapters: BookRunChapter[]): BookRunDetail {
  return {
    run: {
      id: 7,
      bookId: 8,
      planId: 31,
      planVersion: 3,
      version: 5,
      startOrdinal: 1,
      endOrdinal: 4,
      status: 'NEEDS_ATTENTION',
      trialEnabled: false,
      trialConfirmed: false,
      actions: ['pause', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
    },
    chapters,
    totalTokens: 120,
    usage: { usedTokens: 120, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

function candidateWithIssues(overrides: Partial<BookRunCandidate> = {}): BookRunCandidate {
  return {
    id: 21,
    revision: 2,
    text: '薄冰在脚下裂开一道白线。',
    snapshotId: 1,
    fingerprint: 'fp-21',
    continuity: {
      status: 'BLOCKED',
      report: {
        summary: '发现 1 项连续性阻断',
        checks: [
          { checkId: 'chk-pass', kind: 'LOCATION', description: '地点一致', verdict: 'PASS' },
          { checkId: 'chk-adj', kind: 'PROP', description: '红线已裁定', verdict: 'WARN', adjudicated: true },
          {
            checkId: 'chk-block',
            kind: 'TIMELINE',
            description: '铃声早于子时',
            verdict: 'BLOCKED',
            reason: '第 1 章已写明子时敲钟',
            adjudicated: false,
          },
        ],
      },
    },
    review: {
      approved: false,
      overallScore: 6,
      issues: [
        {
          severity: 'HIGH',
          type: 'CHARACTER_OOC',
          problem: '沈砚突然主动求助',
          evidence: '他转身抓住陌生人的衣袖',
          suggestion: '改为独自试探并保留防备',
        },
        {
          severity: 'MEDIUM',
          type: 'PACING',
          problem: '过场略慢',
          evidence: '第 2 段写景过长',
          suggestion: '删减一半景物',
        },
      ],
    },
    ...overrides,
  } as BookRunCandidate
}

async function mountPanel(options: {
  chapters?: BookRunChapter[]
  selected?: number
  candidate?: BookRunCandidate | null
  pendingChecks?: WholeBookStore['pendingChecks']['value']
} = {}) {
  const chapters = options.chapters ?? [
    chapter(1, 'ADOPTED'),
    chapter(2, 'NEEDS_ATTENTION', { candidateId: 21, continuityReady: false, pendingContinuityCount: 1 }),
    chapter(3, 'READY'),
    chapter(4, 'NEEDS_ATTENTION', { candidateId: 41, continuityReady: false, pendingContinuityCount: 1 }),
  ]
  const selected = options.selected ?? 2
  const candidate = options.candidate === undefined ? candidateWithIssues() : options.candidate

  localStorage.setItem('guest:lingmo:book-plan:8', '31')
  api.getBookPlan.mockResolvedValue(planVo())
  api.listBookRuns.mockResolvedValue([{ id: 7, status: 'NEEDS_ATTENTION' }])
  api.getBookRun.mockResolvedValue(runDetail(chapters))
  api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
  api.getRunChapterCandidate.mockResolvedValue(candidate)
  api.getRewriteImpact.mockResolvedValue({
    expectedVersion: 5,
    candidateId: 21,
    fromOrdinal: 2,
    endOrdinal: 4,
    laterCandidates: [31, 41],
    evidence: [{ ordinal: 3, reason: '引用了薄冰细节' }],
    conservative: false,
  })
  api.resolveContinuityIssue.mockResolvedValue({})
  api.resolveContinuityIssues.mockResolvedValue(2)
  api.listRunIssues.mockResolvedValue([])

  let store!: WholeBookStore
  const emittedLocate: string[] = []
  const emittedJump: number[] = []

  const Host = defineComponent({
    setup() {
      store = provideWholeBook(8)
      return () => h(ConflictActionPanel, {
        onLocateEvidence: (query: string) => { emittedLocate.push(query) },
        onJumpChapter: (ordinal: number) => { emittedJump.push(ordinal) },
      })
    },
  })

  const wrapper = mount(Host, { attachTo: document.body })
  await store.init()
  store.selectOrdinal(selected)
  const current = store.run.value?.chapters.find((c) => c.ordinal === selected)
  if (current && candidate) await store.openChapter(current)
  if (options.pendingChecks) store.pendingChecks.value = options.pendingChecks
  await flushPromises()

  return { wrapper, store, emittedLocate, emittedJump }
}

describe('ConflictActionPanel · 零滚动冲突与重写行动区', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    api.listBookPlans.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getBookReview.mockResolvedValue(null)
  })

  it('Block B1：仅渲染未通过且未裁定的连续性阻断，支持定位正文、裁定误报、预填理由换版重写', async () => {
    const { wrapper, store, emittedLocate } = await mountPanel()

    const b1 = wrapper.find('[data-conflict-b1]')
    expect(b1.exists()).toBe(true)
    expect(b1.find('[data-b1-check="chk-pass"]').exists()).toBe(false)
    expect(b1.find('[data-b1-check="chk-adj"]').exists()).toBe(false)

    const card = b1.find('[data-b1-check="chk-block"]')
    expect(card.exists()).toBe(true)
    expect(card.text()).toContain('铃声早于子时')
    expect(card.text()).toContain('第 1 章已写明子时敲钟')
    expect(card.find('[data-b1-locate]').text()).toContain('定位正文')
    expect(card.find('[data-b1-adjudicate]').text()).toContain('裁定误报')
    expect(card.find('[data-b1-rewrite]').text()).toContain('换版重写')

    await card.find('[data-b1-locate]').trigger('click')
    expect(emittedLocate).toEqual(['第 1 章已写明子时敲钟'])

    await card.find('[data-b1-rewrite]').trigger('click')
    await flushPromises()
    expect(store.rewrite.chapterKey).toBe('k2')
    expect(store.rewrite.ordinal).toBe(2)
    expect(store.rewrite.reason).toContain('铃声早于子时')
    expect(store.rewrite.reason).toContain('第 1 章已写明子时敲钟')

    await card.find('[data-b1-adjudicate]').trigger('click')
    await flushPromises()
    expect(api.resolveContinuityIssue).toHaveBeenCalledWith(8, 7, 'k2', 'chk-block', expect.objectContaining({
      expectedVersion: 5,
      candidateId: 21,
      candidateRevision: 2,
    }))
    wrapper.unmount()
  })

  it('Block B2：仅渲染 Critic HIGH 问题，不渲染裁定误报；已采用章完全隐藏 B2', async () => {
    const { wrapper, store, emittedLocate } = await mountPanel()

    const b2 = wrapper.find('[data-conflict-b2]')
    expect(b2.exists()).toBe(true)
    const cards = b2.findAll('[data-b2-issue]')
    expect(cards).toHaveLength(1)
    expect(cards[0].text()).toContain('沈砚突然主动求助')
    expect(cards[0].text()).not.toContain('过场略慢')
    expect(cards[0].text()).not.toContain('裁定误报')
    expect(cards[0].find('[data-b2-locate]').text()).toContain('定位正文')
    expect(cards[0].find('[data-b2-rewrite]').text()).toContain('换版重写')

    await cards[0].find('[data-b2-locate]').trigger('click')
    expect(emittedLocate).toEqual(['他转身抓住陌生人的衣袖'])

    await cards[0].find('[data-b2-rewrite]').trigger('click')
    await flushPromises()
    expect(store.rewrite.chapterKey).toBe('k2')
    expect(store.rewrite.reason).toContain('沈砚突然主动求助')
    wrapper.unmount()

    const adopted = await mountPanel({
      chapters: [chapter(1, 'ADOPTED'), chapter(2, 'ADOPTED', { candidateId: 21 })],
      selected: 2,
      candidate: candidateWithIssues(),
    })
    expect(adopted.wrapper.find('[data-conflict-b2]').exists()).toBe(false)
    adopted.wrapper.unmount()
  })

  it('Block C：过滤当前章已在 B1 展示的项，跳转只 emit jump-chapter 不改当前章，两步批量放行调用 adjudicateAll，支持刷新', async () => {
    const pendingChecks = [
      {
        chapterOrdinal: 2,
        chapterKey: 'k2',
        candidateId: 21,
        candidateRevision: 2,
        checkId: 'chk-block',
        kind: 'TIMELINE',
        description: '铃声早于子时',
        verdict: 'BLOCKED',
        reason: '第 1 章已写明子时敲钟',
      },
      {
        chapterOrdinal: 4,
        chapterKey: 'k4',
        candidateId: 41,
        candidateRevision: 1,
        checkId: 'chk-4',
        kind: 'PROP',
        description: '灯油数量不一致',
        verdict: 'BLOCKED',
        reason: '前章只剩半盏',
      },
    ]
    const { wrapper, store, emittedJump } = await mountPanel({ pendingChecks })

    const blockC = wrapper.find('[data-conflict-c]')
    expect(blockC.exists()).toBe(true)
    expect(blockC.find('[data-c-check="chk-block"]').exists()).toBe(false)
    const ch4Item = blockC.find('[data-c-check="chk-4"]')
    expect(ch4Item.exists()).toBe(true)
    expect(ch4Item.text()).toContain('第 4 章')
    expect(ch4Item.text()).toContain('灯油数量不一致')
    expect(ch4Item.text()).toContain('阻断 · BLOCKED')

    const jumpBtn = ch4Item.find('[data-jump-chapter="4"]')
    expect(jumpBtn.text()).toContain('跳转第 4 章')
    await jumpBtn.trigger('click')
    expect(emittedJump).toEqual([4])
    expect(store.selectedOrdinal.value).toBe(2)

    // 刷新按钮调用 scanIssues
    api.listRunIssues.mockResolvedValueOnce(pendingChecks)
    await blockC.find('[data-scan-issues]').trigger('click')
    await flushPromises()
    expect(api.listRunIssues).toHaveBeenCalledWith(8, 7)

    // 两步批量放行（存在 B1 检查时明确提示含当前章）
    const batchBtn = blockC.find('[data-batch-adjudicate]')
    expect(batchBtn.text()).toContain('全部按误报放行（含当前章）')
    await batchBtn.trigger('click')
    expect(api.resolveContinuityIssues).not.toHaveBeenCalled()
    expect(batchBtn.text()).toContain('确认全部放行')

    await batchBtn.trigger('click')
    await flushPromises()
    expect(api.resolveContinuityIssues).toHaveBeenCalledWith(8, 7, expect.objectContaining({
      expectedVersion: 5,
      items: expect.arrayContaining([
        expect.objectContaining({ chapterKey: 'k2', issueId: 'chk-block' }),
        expect.objectContaining({ chapterKey: 'k4', issueId: 'chk-4' }),
      ]),
    }))
    wrapper.unmount()
  })

  it('在 B1 裁定误报后，同一检查同时从 B1、Block C 与 pendingChecks 移除且不复活；若仅剩已裁定项则重置 confirmBatch', async () => {
    const chk2 = {
      chapterOrdinal: 2,
      chapterKey: 'k2',
      candidateId: 21,
      candidateRevision: 2,
      checkId: 'chk-block',
      kind: 'TIMELINE',
      description: '铃声早于子时',
      verdict: 'BLOCKED',
      reason: '第 1 章已写明子时敲钟',
    }
    const { wrapper, store } = await mountPanel({ pendingChecks: [chk2] })
    store.confirmBatch.value = true

    // 裁定后服务端返回的候选已将 chk-block 标记 adjudicated: true
    api.getRunChapterCandidate.mockResolvedValueOnce(candidateWithIssues({
      continuity: {
        status: 'PASSED',
        report: {
          summary: '已裁定',
          checks: [
            { checkId: 'chk-block', kind: 'TIMELINE', description: '铃声早于子时', verdict: 'BLOCKED', adjudicated: true },
          ],
        },
      },
    }))

    await wrapper.find('[data-b1-adjudicate]').trigger('click')
    await flushPromises()

    expect(store.pendingChecks.value).toEqual([])
    expect(store.confirmBatch.value).toBe(false)
    expect(wrapper.find('[data-conflict-b1]').exists()).toBe(false)
    expect(wrapper.find('[data-conflict-c]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('纵深防御：若 pendingChecks 残留当前章已 adjudicated 的检查，Block C 也不将其复活展示', async () => {
    const { wrapper } = await mountPanel({
      pendingChecks: [
        {
          chapterOrdinal: 2,
          chapterKey: 'k2',
          candidateId: 21,
          candidateRevision: 2,
          checkId: 'chk-adj',
          kind: 'PROP',
          description: '红线已裁定',
          verdict: 'WARN',
        },
      ],
    })

    expect(wrapper.find('[data-c-check="chk-adj"]').exists()).toBe(false)
    expect(wrapper.find('[data-conflict-c]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('B1 WARN 徽章使用 warning 语义令牌而非朱砂色', async () => {
    const { wrapper } = await mountPanel({
      candidate: candidateWithIssues({
        continuity: {
          status: 'BLOCKED',
          report: {
            summary: '1 项警告',
            checks: [
              { checkId: 'chk-warn', kind: 'PROP', description: '线索略早', verdict: 'WARN', adjudicated: false },
            ],
          },
        },
      }),
    })
    const badge = wrapper.get('[data-b1-check="chk-warn"] span')
    expect(badge.text()).toBe('警告 · WARN')
    expect(badge.classes()).toContain('border-warning/30')
    expect(badge.classes()).toContain('bg-warning-wash')
    expect(badge.classes()).toContain('text-warning')
    expect(badge.classes()).not.toContain('text-cinnabar')
    wrapper.unmount()
  })
})
