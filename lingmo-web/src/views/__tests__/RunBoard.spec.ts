import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'

/** RunBoard 依赖页面级 store：Host provide 后挂载，api mock 走真实数据流 */
const api = vi.hoisted(() => ({
  listBookPlans: vi.fn(),
  listBookRuns: vi.fn(),
  getBookPlan: vi.fn(),
  createBookPlan: vi.fn(),
  editBookPlan: vi.fn(),
  confirmBookPlan: vi.fn(),
  extendBookPlan: vi.fn(),
  refineBookVolume: vi.fn(),
  createBookRun: vi.fn(),
  getBookRun: vi.fn(),
  getRunActivity: vi.fn(),
  pauseBookRun: vi.fn(),
  resumeBookRun: vi.fn(),
  cancelBookRun: vi.fn(),
  adoptBookRun: vi.fn(),
  getRunChapterCandidate: vi.fn(),
  retryRunChapter: vi.fn(),
  getRewriteImpact: vi.fn(),
  respondAuthorRequest: vi.fn(),
  resolvePlanProposal: vi.fn(),
  resolveContinuityIssue: vi.fn(),
  resolveContinuityIssues: vi.fn(),
  getBookReview: vi.fn(),
  getCreationCapabilities: vi.fn(),
  listDirectorDecisions: vi.fn(),
  listExecutionCards: vi.fn(),
  // 与真实实现对齐：信封 code 40400 = 整书功能未启用
  isWholeBookUnavailable: (err: unknown) => (err as { code?: number } | null)?.code === 40400,
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import RunBoard from '../../components/wholebook/RunBoard.vue'
import { provideWholeBook } from '../../composables/useWholeBookStore'
import type { BookPlanVo, BookRunCandidate, BookRunDetail } from '@/api/wholeBook'

function planVo(): BookPlanVo {
  return {
    id: 31, bookId: 8, revision: 2, version: 3, status: 'CONFIRMED',
    intent: { synopsis: '雨夜小城', targetTotalWords: 30000, chapterCount: 2, targetChapterWords: 2500 },
    content: {
      mainPlot: '一封迟到二十年的信',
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

function candidateVo(overrides: Partial<BookRunCandidate> = {}): BookRunCandidate {
  return {
    id: 11, revision: 1, text: '雾港的夜从铜铃声里醒来。', snapshotId: 1, fingerprint: 'fp-1',
    draftId: 51, expectedContentRevision: 1,
    ...overrides,
  } as BookRunCandidate
}

function runDetail(status: string, extra: Record<string, unknown> = {}): BookRunDetail {
  return {
    run: {
      id: 7, bookId: 8, planId: 31, planVersion: 3, version: 1,
      startOrdinal: 1, endOrdinal: 2, status, trialEnabled: true, trialConfirmed: false,
      actions: status === 'WAITING_CONFIRMATION' ? ['pause', 'cancel'] : ['pause', 'resume', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...extra,
    },
    chapters: [
      { chapterKey: 'k1', ordinal: 1, status: 'READY', attempt: 1, candidateId: 11, continuityReady: true, targetWords: 2500, actualWords: 2400 },
      { chapterKey: 'k2', ordinal: 2, status: 'RUNNING', attempt: 1, continuityReady: false, targetWords: 2500, actualWords: 0, currentStage: 'WRITING' },
    ],
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

function primePlan() {
  localStorage.setItem('guest:lingmo:book-plan:8', '31')
  api.getBookPlan.mockResolvedValue(planVo())
}

async function mountBoard(initialRun: BookRunDetail | null) {
  const Host = defineComponent({
    setup() {
      const store = provideWholeBook(8)
      if (initialRun) {
        // 预置任务状态，跳过 restore（模拟已有任务的工作台）
        api.listBookRuns.mockResolvedValue([{ id: initialRun.run.id, status: initialRun.run.status }])
        api.getBookRun.mockResolvedValue(initialRun)
        api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
        api.getRunChapterCandidate.mockResolvedValue(candidateVo())
      }
      void store.init()
      return () => h(RunBoard)
    },
  })
  const wrapper = mount(Host, {
    attachTo: document.body,
    global: {
      stubs: {
        RouterLink: { template: '<a><slot /></a>' },
        Teleport: true,
      },
    },
  })
  await flushPromises()
  return wrapper
}

describe('RunBoard · 右栏任务看板', () => {
  beforeEach(() => {
    vi.resetAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    api.listBookPlans.mockResolvedValue([])
    api.listBookRuns.mockResolvedValue([])
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
    api.getBookReview.mockResolvedValue(null)
    api.getRunChapterCandidate.mockResolvedValue(candidateVo())
  })

  it('无任务时渲染启动表单；提交时携带执行模式与试写开关', async () => {
    primePlan()
    api.listBookRuns.mockResolvedValue([])
    const wrapper = await mountBoard(null)

    expect(wrapper.find('[data-run-start]').exists()).toBe(true)
    expect(wrapper.find('[data-create-run]').exists()).toBe(true)
    expect(wrapper.find('[data-run-header]').exists()).toBe(false)
    expect(wrapper.find('[data-chapter-workbench]').exists()).toBe(false)

    api.createBookRun.mockResolvedValue({ id: 9, status: 'QUEUED' })
    api.getBookRun.mockResolvedValue(runDetail('QUEUED'))
    await wrapper.find('[data-create-run]').trigger('click')
    await flushPromises()

    expect(api.createBookRun).toHaveBeenCalledWith(8, expect.objectContaining({
      planId: 31,
      trialEnabled: true,
      executionMode: 'WORKFLOW',
      mode: 'STANDARD',
    }))
    wrapper.unmount()
  })

  it('阅读流水线：稿纸独立滚动 + 生成动态细条 + 当前章工作台，默认落在待采用章', async () => {
    primePlan()
    const wrapper = await mountBoard(runDetail('RUNNING'))

    // 任务胶囊条在 StudioWorkspace 顶部；RunBoard 只负责注意力条 + 稿纸 + 生成动态细条
    expect(wrapper.find('[data-run-header]').exists()).toBe(false)
    expect(wrapper.find('[data-run-pane]').exists()).toBe(false)
    expect(wrapper.find('[data-spine-chapter="1"]').exists()).toBe(false)
    expect(wrapper.find('[data-run-view-switch]').exists()).toBe(false)
    expect(wrapper.find('[data-run-matrix-pane]').exists()).toBe(false)
    const scroll = wrapper.find('[data-run-scroll]')
    expect(scroll.exists()).toBe(true)
    expect(scroll.classes()).toContain('overflow-y-auto')
    // 生成动态细条：播报后台生成中的第 2 章进度，不占用正文流
    const live = wrapper.find('[data-run-live]')
    expect(live.exists()).toBe(true)
    expect(live.text()).toContain('第 2 章')
    expect(live.text()).toContain('薄冰')
    expect(live.text()).toContain('写作中')
    expect(live.find('[data-run-live-link]').exists()).toBe(true)
    expect(wrapper.find('[data-chapter-title]').text()).toBe('铜铃')
    expect(wrapper.find('[data-action-adopt]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('试写确认（WAITING_CONFIRMATION+TRIAL）：确认继续/缩减末章', async () => {
    primePlan()
    const wrapper = await mountBoard(runDetail('WAITING_CONFIRMATION', { waitingReason: 'TRIAL' }))

    expect(wrapper.find('[data-trial-confirm]').exists()).toBe(true)
    api.resumeBookRun.mockResolvedValue({ id: 7, status: 'RUNNING' })

    await wrapper.find('[data-trial-end]').setValue('4')
    await wrapper.find('[data-trial-confirm-scope]').trigger('click')
    await flushPromises()
    expect(api.resumeBookRun).toHaveBeenCalledWith(8, 7, 1, 4)

    await wrapper.find('[data-trial-confirm-all]').trigger('click')
    await flushPromises()
    expect(api.resumeBookRun).toHaveBeenCalledWith(8, 7, 1, undefined)
    wrapper.unmount()
  })

  it('待处理作者问询：主栏只展示提示条，点击发出打开对话事件（决策卡在右栏对话承接）', async () => {
    primePlan()
    const detail = runDetail('WAITING_CONFIRMATION', { waitingReason: 'AUTHOR_QUESTION' })
    detail.pending = {
      authorRequest: {
        id: 1, requestId: 'req-1', runId: 7, originRole: 'DIRECTOR', requestType: 'QUESTION', question: '主角的名字用哪个？',
        status: 'PENDING', version: 2, createdAt: '2026-12-17T00:00:00',
      },
      planProposal: null,
    } as never
    const wrapper = await mountBoard(detail)

    expect(wrapper.find('[data-run-pending]').text()).toContain('主角的名字用哪个？')
    expect(wrapper.find('[data-author-answer]').exists()).toBe(false)
    expect(api.respondAuthorRequest).not.toHaveBeenCalled()

    await wrapper.find('[data-open-dialogue]').trigger('click')
    expect(wrapper.findComponent(RunBoard).emitted('open-dialogue')).toBeTruthy()
    wrapper.unmount()
  })

  it('待处理问询带选项：提示条展示问题与开场白，完整决策在对话中完成', async () => {
    primePlan()
    const detail = runDetail('WAITING_CONFIRMATION', { waitingReason: 'AUTHOR_QUESTION' })
    detail.pending = {
      authorRequest: {
        id: 1, requestId: 'req-opt', runId: 7, originRole: 'DIRECTOR', requestType: 'QUESTION',
        question: '主角进门的方式用哪个？', intro: '这一句影响后续两章。',
        options: [
          { id: 'window', label: '改细节：从窗翻入', description: '保留悬念，只调整这句动作。', recommended: true },
          { id: 'unlock', label: '改前章设定：门未上锁', description: '第 2 章改为虚掩。' },
        ],
        allowOther: true,
        status: 'PENDING', version: 2, createdAt: '2026-12-17T00:00:00',
      },
      planProposal: null,
    } as never
    const wrapper = await mountBoard(detail)

    expect(wrapper.find('[data-run-pending]').text()).toContain('主角进门的方式用哪个？')
    expect(wrapper.find('[data-run-pending]').text()).toContain('这一句影响后续两章。')
    expect(wrapper.find('[data-option-id="window"]').exists()).toBe(false)
    expect(wrapper.find('[data-open-dialogue]').exists()).toBe(true)

    await wrapper.find('[data-open-dialogue]').trigger('click')
    const board = wrapper.findComponent(RunBoard)
    expect(board.emitted('open-dialogue')).toBeTruthy()
    wrapper.unmount()
  })

  it('待处理重写授权：提示条展示授权问题并可去对话处理', async () => {
    primePlan()
    const detail = runDetail('WAITING_CONFIRMATION', { waitingReason: 'REWRITE_AUTHORIZATION' })
    detail.pending = {
      authorRequest: {
        id: 1, requestId: 'req-rewrite', runId: 7, originRole: 'DIRECTOR', requestType: 'REWRITE_AUTHORIZATION',
        question: '是否授权重写第 1 章（候选 11）？反馈：结尾拖沓',
        candidateId: 11,
        status: 'PENDING', version: 2, createdAt: '2026-12-17T00:00:00',
      },
      planProposal: null,
    } as never
    const wrapper = await mountBoard(detail)

    expect(wrapper.find('[data-run-pending]').text()).toContain('是否授权重写第 1 章')
    expect(wrapper.find('[data-author-approve]').exists()).toBe(false)
    await wrapper.find('[data-open-dialogue]').trigger('click')
    expect(wrapper.findComponent(RunBoard).emitted('open-dialogue')).toBeTruthy()
    wrapper.unmount()
  })

  it('待处理规划提案：提示条展示理由，点击去对话裁定（备注在对话中填写）', async () => {
    primePlan()
    const detail = runDetail('WAITING_CONFIRMATION', { waitingReason: 'PLAN_CHANGE' })
    detail.pending = {
      authorRequest: null,
      planProposal: {
        id: 5, proposalId: 'prop-1', runId: 7, decisionId: null,
        basePlanId: 31, basePlanVersion: 3, diff: '{}', reason: '调整第三章走向',
        status: 'PENDING', version: 2, createdAt: '2026-12-17T00:00:00',
      },
    } as never
    const wrapper = await mountBoard(detail)

    expect(wrapper.find('[data-run-pending]').text()).toContain('调整第三章走向')
    expect(wrapper.find('[data-proposal-note]').exists()).toBe(false)
    expect(api.resolvePlanProposal).not.toHaveBeenCalled()
    await wrapper.find('[data-open-dialogue]').trigger('click')
    expect(wrapper.findComponent(RunBoard).emitted('open-dialogue')).toBeTruthy()
    wrapper.unmount()
  })

  it('当前章采用 AI 稿：拉取候选绑定信息后提交单章采用', async () => {
    primePlan()
    const wrapper = await mountBoard(runDetail('WAITING_CONFIRMATION', { waitingReason: 'TRIAL' }))

    expect(wrapper.find('[data-action-adopt]').exists()).toBe(true)
    api.getRunChapterCandidate.mockResolvedValue(candidateVo())
    api.adoptBookRun.mockResolvedValue({ chapters: [{ ordinal: 1 }], conflicts: [] })
    api.getBookRun.mockResolvedValue(runDetail('RUNNING'))
    await wrapper.find('[data-action-adopt]').trigger('click')
    await flushPromises()

    expect(api.getRunChapterCandidate).toHaveBeenCalledWith(8, 7, 'k1')
    expect(api.adoptBookRun).toHaveBeenCalledWith(8, 7, 1, [
      expect.objectContaining({
        chapterKey: 'k1',
        candidateId: 11,
        candidateRevision: 1,
        draftId: 51,
        expectedContentRevision: 1,
      }),
    ])
    wrapper.unmount()
  })

  it('采用阻断：注意力条展示阻断原因并提供「去处理」定位事件', async () => {
    primePlan()
    const detail = runDetail('RUNNING', { actions: ['pause', 'cancel'] })
    detail.chapters = [
      { chapterKey: 'k1', ordinal: 1, status: 'RUNNING', attempt: 1, continuityReady: false, targetWords: 2500, actualWords: 0 },
    ]
    const wrapper = await mountBoard(detail)

    const bar = wrapper.find('[data-attention-bar]')
    expect(bar.attributes('data-attention-kind')).toBe('blocked')
    const blocked = bar.find('[data-adoption-blocked]')
    expect(blocked.text()).toContain('第 1 章尚未就绪')
    await blocked.find('[data-attention-locate]').trigger('click')
    expect(wrapper.findComponent(RunBoard).emitted('select-chapter')?.[0]).toEqual([1])
    wrapper.unmount()
  })

  it('注意力条：多个待办只展示最高优先级 1 项，其余折叠为「还有 N 项」展开后逐项办理', async () => {
    primePlan()
    const detail = runDetail('WAITING_CONFIRMATION', { waitingReason: 'TRIAL' })
    detail.pending = {
      authorRequest: {
        id: 1, requestId: 'req-top', runId: 7, originRole: 'DIRECTOR', requestType: 'QUESTION',
        question: '主角的名字用哪个？', intro: '这一句影响后续两章。',
        status: 'PENDING', version: 2, createdAt: '2026-12-17T00:00:00',
      },
      planProposal: null,
    } as never
    const wrapper = await mountBoard(detail)

    const bar = wrapper.find('[data-attention-bar]')
    // 试写确认优先级高于作者问询
    expect(bar.attributes('data-attention-kind')).toBe('trial')
    expect(bar.find('[data-trial-confirm]').exists()).toBe(true)
    // 次优先级的作者问询折叠进「还有 1 项」，展开后可单独去答复
    expect(bar.find('[data-attention-rest]').exists()).toBe(false)
    const more = bar.find('[data-attention-more]')
    expect(more.text()).toContain('还有 1 项')
    await more.trigger('click')
    const rest = bar.find('[data-attention-rest]')
    expect(rest.exists()).toBe(true)
    expect(rest.text()).toContain('主角的名字用哪个？')
    expect(rest.find('[data-open-dialogue]').exists()).toBe(true)
    wrapper.unmount()
  })
})
