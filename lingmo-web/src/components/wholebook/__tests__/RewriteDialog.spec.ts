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
  getRewriteImpact: vi.fn(),
  retryRunChapter: vi.fn(),
  listRunIssues: vi.fn(),
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import RewriteDialog from '../RewriteDialog.vue'
import { provideWholeBook, type WholeBookStore } from '@/composables/useWholeBookStore'
import type { BookPlanVo, BookRunDetail } from '@/api/wholeBook'

function planVo(): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 2,
    version: 3,
    status: 'CONFIRMED',
    intent: { synopsis: '雾港旧事', targetTotalWords: 30000, chapterCount: 2, targetChapterWords: 2500 },
    content: {
      mainPlot: '追查旧铃',
      volumes: [{ volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2, goal: '雾港初冬。' }],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
  } as BookPlanVo
}

function runDetail(): BookRunDetail {
  return {
    run: {
      id: 7,
      bookId: 8,
      planId: 31,
      planVersion: 3,
      version: 3,
      startOrdinal: 1,
      endOrdinal: 2,
      status: 'PAUSED',
      trialEnabled: false,
      trialConfirmed: false,
      actions: ['resume', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
    },
    chapters: [
      { chapterKey: 'k1', ordinal: 1, status: 'READY', attempt: 1, candidateId: 11, continuityReady: true, targetWords: 2500, actualWords: 2400 },
      { chapterKey: 'k2', ordinal: 2, status: 'READY', attempt: 1, candidateId: 21, continuityReady: true, targetWords: 2500, actualWords: 2300 },
    ],
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

async function mountDialog() {
  localStorage.setItem('guest:lingmo:book-plan:8', '31')
  api.getBookPlan.mockResolvedValue(planVo())
  api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
  api.getBookRun.mockResolvedValue(runDetail())
  api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
  api.getRewriteImpact.mockResolvedValue({
    expectedVersion: 3,
    candidateId: 11,
    fromOrdinal: 1,
    endOrdinal: 2,
    laterCandidates: [21],
    evidence: [{ ordinal: 2, reason: '延续第 1 章旧铃线索' }],
    conservative: false,
  })
  api.retryRunChapter.mockResolvedValue(runDetail().run)

  let store!: WholeBookStore
  const Host = defineComponent({
    setup() {
      store = provideWholeBook(8)
      return () => h(RewriteDialog)
    },
  })

  const wrapper = mount(Host, { attachTo: document.body })
  await store.init()
  await flushPromises()
  return { wrapper, store }
}

describe('RewriteDialog · 换版重写原位弹窗', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    api.listBookPlans.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getBookReview.mockResolvedValue(null)
  })

  it('rewrite.chapterKey 为空时不打开弹窗，打开后渲染在 Dialog Portal 内并支持快捷理由芯片追加', async () => {
    const { wrapper, store } = await mountDialog()

    expect(document.body.querySelector('[data-rewrite-dialog]')).toBeNull()

    await store.openRewrite(store.run.value!.chapters[0])
    await flushPromises()

    const dialog = document.body.querySelector('[data-rewrite-dialog]') as HTMLElement | null
    expect(dialog).not.toBeNull()
    const modal = dialog?.closest('[role="dialog"]') as HTMLElement | null
    expect(modal).not.toBeNull()
    expect(modal?.textContent).toContain('换版重写第 1 章')
    expect(dialog?.textContent).toContain('重写将作废之后的 1 个候选章节卡')
    expect(document.body.querySelector('[data-rewrite-evidence]')?.textContent).toContain('延续第 1 章旧铃线索')

    const confirmBtn = document.body.querySelector('[data-rewrite-confirm]') as HTMLButtonElement
    expect(confirmBtn.disabled).toBe(true)

    const chip1 = document.body.querySelector('[data-rewrite-chip="修复连续性冲突"]') as HTMLButtonElement
    const chip2 = document.body.querySelector('[data-rewrite-chip="修正时间线"]') as HTMLButtonElement
    expect(chip1).not.toBeNull()
    expect(chip2).not.toBeNull()
    chip1.click()
    await flushPromises()
    expect(store.rewrite.reason).toBe('修复连续性冲突')
    expect(confirmBtn.disabled).toBe(false)

    chip2.click()
    await flushPromises()
    expect(store.rewrite.reason).toBe('修复连续性冲突；修正时间线')

    confirmBtn.click()
    await flushPromises()
    expect(api.retryRunChapter).toHaveBeenCalledWith(8, 7, 'k1', expect.objectContaining({
      mode: 'REWRITE',
      reason: '修复连续性冲突；修正时间线',
      confirmImpact: true,
      candidateId: 11,
      expectedVersion: 3,
    }))
    expect(store.rewrite.chapterKey).toBe('')
    expect(document.body.querySelector('[data-rewrite-dialog]')).toBeNull()
    wrapper.unmount()
  })

  it('支持 initialReason 预填，点击取消干净关闭弹窗', async () => {
    const { wrapper, store } = await mountDialog()

    await store.openRewrite(store.run.value!.chapters[0], '时间线冲突：铃声早于子时')
    await flushPromises()

    expect(store.rewrite.reason).toBe('时间线冲突：铃声早于子时')
    const cancelBtn = document.body.querySelector('[data-rewrite-cancel]') as HTMLButtonElement
    expect(cancelBtn).not.toBeNull()
    cancelBtn.click()
    await flushPromises()
    expect(store.rewrite.chapterKey).toBe('')
    expect(document.body.querySelector('[data-rewrite-dialog]')).toBeNull()
    wrapper.unmount()
  })

  it('预填 reason 但影响范围尚未加载完成（rewrite.loaded === false）时禁用确认按钮', async () => {
    const { wrapper, store } = await mountDialog()

    let resolveImpact!: (val: unknown) => void
    api.getRewriteImpact.mockImplementationOnce(() => new Promise((resolve) => { resolveImpact = resolve }))

    const opening = store.openRewrite(store.run.value!.chapters[0], '时间线冲突：铃声早于子时')
    await flushPromises()

    const confirmBtn = document.body.querySelector('[data-rewrite-confirm]') as HTMLButtonElement
    expect(store.rewrite.reason).toBe('时间线冲突：铃声早于子时')
    expect(store.rewrite.loaded).toBe(false)
    expect(confirmBtn.disabled).toBe(true)

    resolveImpact({
      expectedVersion: 3,
      candidateId: 11,
      fromOrdinal: 1,
      endOrdinal: 2,
      laterCandidates: [21],
      evidence: [],
      conservative: true,
    })
    await opening
    await flushPromises()

    expect(store.rewrite.loaded).toBe(true)
    expect(confirmBtn.disabled).toBe(false)
    wrapper.unmount()
  })
})
