import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'

/** useBookRun 由组件调用：以可控状态回放替换 */
const runState = vi.hoisted(() => ({
  run: null as Record<string, unknown> | null,
  restore: vi.fn(),
  create: vi.fn(),
  pause: vi.fn(),
  resume: vi.fn(),
  cancel: vi.fn(),
  adopt: vi.fn(),
  retry: vi.fn(),
}))

vi.mock('@/composables/useBookRun', () => ({
  useBookRun: () => ({
    run: ref(runState.run),
    loading: ref(false),
    creating: ref(false),
    busy: ref(false),
    adopting: ref(false),
    retrying: ref(false),
    restore: runState.restore,
    create: runState.create,
    pause: runState.pause,
    resume: runState.resume,
    cancel: runState.cancel,
    adopt: runState.adopt,
    retry: runState.retry,
  }),
}))

import WholeBookRunPanel from '../WholeBookRunPanel.vue'
import type { BookRunStatus } from '@/api/wholeBook'

function chapter(ordinal: number, status: string, overrides: Record<string, unknown> = {}) {
  return {
    chapterKey: `k${ordinal}`,
    ordinal,
    status,
    attempt: 1,
    candidateId: status === 'PENDING' ? null : 800 + ordinal,
    continuityReady: status === 'READY',
    targetWords: 2500,
    actualWords: status === 'READY' || status === 'ADOPTED' ? 2400 : 0,
    executionTaskId: ordinal + 100,
    failureCode: null,
    failureReason: null,
    retryAt: null,
    adoptedDraftId: null,
    adoptedContentRevision: null,
    ...overrides,
  }
}

function runDetail(status: BookRunStatus, actions: string[], chapters: unknown[], overrides: Record<string, unknown> = {}) {
  return {
    run: {
      id: 31,
      bookId: 8,
      planId: 21,
      planVersion: 2,
      version: 5,
      startOrdinal: 1,
      endOrdinal: 12,
      status,
      trialEnabled: true,
      trialConfirmed: false,
      waitingReason: status === 'WAITING_CONFIRMATION' ? 'TRIAL' : null,
      detail: null,
      actions,
      successorRunId: null,
    },
    chapters,
    totalTokens: 5000,
    usage: { usedTokens: 5000, reservedTokens: 0, uncertainTokens: 0 },
    ...overrides,
  }
}

async function mountPanel(planId = 21) {
  const wrapper = mount(WholeBookRunPanel, {
    props: { bookId: 8, confirmedPlanId: planId, confirmedPlanVersion: 2 },
  })
  await flushPromises()
  return wrapper
}

/** api/wholeBook 的按需 mock：getRunChapterCandidate / getRewriteImpact / 卷末审查与冲突解包 */
const wb = vi.hoisted(() => ({
  getRunChapterCandidate: vi.fn(),
  getRewriteImpact: vi.fn(),
  getBookReview: vi.fn(),
  createBookReview: vi.fn(),
  getBookPlan: vi.fn(),
  getRunActivity: vi.fn(),
  getCreationCapabilities: vi.fn(),
  resolveContinuityIssue: vi.fn(),
  resolveContinuityIssues: vi.fn(),
}))
vi.mock('@/api/wholeBook', async (importOriginal) => {
  const original = await importOriginal<typeof import('@/api/wholeBook')>()
  return {
    ...original,
    getRunChapterCandidate: wb.getRunChapterCandidate,
    getRewriteImpact: wb.getRewriteImpact,
    getBookReview: wb.getBookReview,
    createBookReview: wb.createBookReview,
    getBookPlan: wb.getBookPlan,
    getRunActivity: wb.getRunActivity,
    getCreationCapabilities: wb.getCreationCapabilities,
    resolveContinuityIssue: wb.resolveContinuityIssue,
    resolveContinuityIssues: wb.resolveContinuityIssues,
    // 面板接收 http 层抛出的 ApiClientError（code/data）；这里按同构契约 stub
    adoptionConflicts: (err: { code?: number; data?: { conflicts?: unknown[] } }) =>
      err?.code === 40900 ? ((err.data?.conflicts as never[]) ?? null) : null,
  }
})

describe('WholeBookRunPanel 整书任务面板 · M13', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    runState.run = null
    runState.restore.mockResolvedValue(false)
    runState.create.mockImplementation(async () => {})
    runState.pause.mockImplementation(async () => {})
    runState.resume.mockImplementation(async () => {})
    runState.cancel.mockImplementation(async () => {})
    runState.adopt.mockImplementation(async () => ({ runVersion: 6, chapters: [
      { chapterKey: 'k1', ordinal: 1, candidateId: 801, candidateRevision: 1, draftId: 51, contentRevision: 2 },
    ], conflicts: [] }))
    runState.retry.mockImplementation(async () => {})
    wb.getRunActivity.mockResolvedValue(null)
    wb.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
    wb.getBookReview.mockResolvedValue(null)
    wb.getBookPlan.mockResolvedValue({ content: { volumes: [] } })
    wb.createBookReview.mockResolvedValue({
      id: 55, bookId: 8, runId: 31, planId: 21, volumeKey: null, startOrdinal: 1, endOrdinal: 12,
      scopeComplete: false, initiator: 'AUTHOR', status: 'GENERATING', version: 1,
      failureCode: null, failureReason: null, report: null, createdAt: null, updatedAt: null,
    })
    wb.getRunChapterCandidate.mockResolvedValue(null)
    wb.getRewriteImpact.mockResolvedValue({ expectedVersion: 5, candidateId: 801, fromOrdinal: 1, endOrdinal: 12, laterCandidates: [2, 3] })
  })

  it('无任务且规划已确认时展示创建表单，试写开关透传创建请求', async () => {
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-create-run]').exists()).toBe(true)
    await wrapper.find('[data-trial-enabled]').setValue(false)
    await wrapper.find('[data-create-run]').trigger('click')
    await flushPromises()

    expect(runState.create).toHaveBeenCalledWith(21, {
      planVersion: 2,
      trialEnabled: false,
      executionMode: 'WORKFLOW',
      mode: 'STANDARD',
    })
    wrapper.unmount()
  })

  it('自主导演模式透传执行模式，质量档默认 STANDARD', async () => {
    const wrapper = await mountPanel()

    await wrapper.find('[data-execution-mode-autonomous]').setValue()
    await wrapper.find('[data-create-run]').trigger('click')
    await flushPromises()

    expect(runState.create).toHaveBeenCalledWith(21, expect.objectContaining({
      executionMode: 'AUTONOMOUS',
      mode: 'STANDARD',
    }))
    wrapper.unmount()
  })

  it('任务指向旧规划时展示派生提示', async () => {
    runState.run = runDetail('PAUSED', ['resume', 'cancel', 'rewrite'], [])
    const wrapper = await mountPanel(999)

    expect(wrapper.find('[data-run-header]').text()).toContain('规划已派生新版本')
    wrapper.unmount()
  })

  it('RUNNING 任务展示当前进度、章节阶段与活动时间线', async () => {
    runState.run = runDetail('RUNNING', ['pause'], [chapter(5, 'RUNNING', { currentStage: 'WRITING' })])
    wb.getRunActivity.mockResolvedValue({
      current: {
        runStatus: 'RUNNING', waitingReason: null, chapterOrdinal: 5, chapterKey: 'k5',
        stage: 'WRITING', round: 1, node: 'WRITER', startedAt: '2026-12-13T10:00:00Z',
        activeModelCall: { node: 'WRITER', reservedTokens: 3000, startedAt: '2026-12-13T10:00:00Z' },
      },
      progress: { adopted: 4, ready: 0, running: 1, pending: 7, total: 12 },
      events: [
        { id: 'stage:1', at: '2026-12-13T10:00:00Z', kind: 'STAGE', chapterOrdinal: 5, chapterKey: 'k5', label: '写作第 1 轮完成', detail: null, data: { stage: 'WRITING', round: 1 } },
        { id: 'tool:2', at: '2026-12-13T10:00:01Z', kind: 'TOOL', chapterOrdinal: 5, chapterKey: 'k5', label: '查询正典页', detail: 'DIRECTOR:71', data: { tool: 'wiki.get', ok: true } },
        { id: 'canon:3', at: '2026-12-13T10:00:02Z', kind: 'CANON', chapterOrdinal: 5, chapterKey: 'k5', label: '参考正典 1 页 / 证据 4 条', detail: null, data: { pages: [{ id: 12, title: '沈砚', version: 3 }], evidenceCount: 4 } },
      ],
    })

    const wrapper = await mountPanel()

    expect(wrapper.find('[data-run-progress]').text()).toContain('第 5 章 · 写作')
    expect(wrapper.find('[data-run-progress-count]').text()).toContain('已采用 4 / 规划 12 章')
    expect(wrapper.find('[data-chapter-stage]').text()).toContain('写作')
    expect(wrapper.find('[data-run-activity]').text()).toContain('写作第 1 轮完成')

    await wrapper.find('[data-activity-tab="tools"]').trigger('click')
    expect(wrapper.find('[data-run-activity]').text()).toContain('查询正典页')
    expect(wrapper.find('[data-run-activity]').text()).not.toContain('写作第 1 轮完成')

    await wrapper.find('[data-activity-tab="canon"]').trigger('click')
    expect(wrapper.find('[data-run-activity]').text()).toContain('沈砚')
    wrapper.unmount()
  })

  it('A6 章末切换：READY 任务选目标模式后携带来源版本创建后继', async () => {
    runState.run = runDetail('READY', ['cancel'], [chapter(1, 'ADOPTED')])
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-switch-open]').exists()).toBe(true)
    await wrapper.find('[data-switch-open]').trigger('click')
    await wrapper.find('[data-switch-mode-autonomous]').setValue()
    await wrapper.find('[data-switch-confirm]').trigger('click')
    await flushPromises()

    expect(runState.create).toHaveBeenCalledWith(21, expect.objectContaining({
      executionMode: 'AUTONOMOUS',
      mode: 'STANDARD',
      trialEnabled: false,
      sourceRunId: 31,
      expectedSourceVersion: 5,
    }))
    wrapper.unmount()
  })

  it('试写确认：续到指定末章/全范围/暂停均透传', async () => {
    runState.run = runDetail('WAITING_CONFIRMATION', ['pause', 'resume', 'cancel', 'rewrite'], [chapter(1, 'READY')])
    const wrapper = await mountPanel()

    const section = wrapper.find('[data-trial-confirm]')
    expect(section.exists()).toBe(true)

    await wrapper.find('[data-trial-end]').setValue('6')
    await wrapper.find('[data-trial-confirm-scope]').trigger('click')
    expect(runState.resume).toHaveBeenCalledWith(6)

    await wrapper.find('[data-trial-confirm-all]').trigger('click')
    expect(runState.resume).toHaveBeenCalledWith(undefined)

    await wrapper.find('[data-trial-pause]').trigger('click')
    expect(runState.pause).toHaveBeenCalled()
    wrapper.unmount()
  })

  it('章末可切换模式并从当前任务创建后继', async () => {
    runState.run = runDetail('READY', [], [])
    ;(runState.run as { run: Record<string, unknown> }).run.policy = { executionMode: 'AUTONOMOUS', mode: 'STANDARD' }
    const wrapper = await mountPanel()

    await wrapper.find('[data-switch-open]').trigger('click')
    expect(runState.create).not.toHaveBeenCalled()
    await wrapper.find('[data-switch-mode-workflow]').setValue()
    await wrapper.find('[data-switch-confirm]').trigger('click')
    await flushPromises()

    expect(runState.create).toHaveBeenCalledWith(21, expect.objectContaining({
      executionMode: 'WORKFLOW',
      sourceRunId: 31,
      expectedSourceVersion: 5,
      idempotencyKey: 'mode-switch-31-WORKFLOW',
    }))
    wrapper.unmount()
  })

  it('READY 章节仅允许从首个可采用章开始连续勾选', async () => {
    // 第 1 章 ADOPTED 前缀已有：采用须从第 2 章开始
    runState.run = runDetail('NEEDS_ATTENTION', ['pause', 'cancel', 'rewrite', 'retry-step'], [
      chapter(1, 'ADOPTED', { adoptedDraftId: 50, adoptedContentRevision: 2 }),
      chapter(2, 'READY'),
      chapter(3, 'READY'),
      chapter(4, 'PENDING'),
    ])
    const wrapper = await mountPanel()

    // 勾选第 3 章 → 自动带上第 2 章保持连续
    await wrapper.find('[data-adopt-check="3"]').setValue(true)
    expect((wrapper.find('[data-adopt-check="3"]').element as HTMLInputElement).checked).toBe(true)
    expect((wrapper.find('[data-adopt-check="2"]').element as HTMLInputElement).checked).toBe(true)

    // 采用按钮显示连续范围提示
    expect(wrapper.find('[data-selection-hint]').text()).toContain('已选 2 章')

    // 取消第 2 章 → 与其后连续选择一并清掉
    await wrapper.find('[data-adopt-check="2"]').setValue(false)
    expect((wrapper.find('[data-adopt-check="3"]').element as HTMLInputElement).checked).toBe(false)
    wrapper.unmount()
  })

  it('勾选连续范围后采用：逐章拉候选取占位章绑定并广播 adopted', async () => {
    runState.run = runDetail('NEEDS_ATTENTION', ['pause', 'cancel'], [chapter(1, 'READY'), chapter(2, 'READY')])
    wb.getRunChapterCandidate
      .mockResolvedValueOnce({ id: 801, revision: 1, text: ' 第一章正文 ', draftId: 51, expectedContentRevision: 1 })
      .mockResolvedValueOnce({ id: 802, revision: 1, text: ' 第二章正文 ', draftId: null, expectedContentRevision: null })
    const wrapper = await mountPanel()

    await wrapper.find('[data-adopt-check="2"]').setValue(true)
    await wrapper.find('[data-adopt-run]').trigger('click')
    await flushPromises()

    expect(runState.adopt).toHaveBeenCalledWith([
      expect.objectContaining({ chapterKey: 'k1', candidateId: 801, candidateRevision: 1, draftId: 51, expectedContentRevision: 1 }),
      expect.objectContaining({ chapterKey: 'k2', candidateId: 802, candidateRevision: 1, draftId: null, expectedContentRevision: null }),
    ])
    expect(wrapper.emitted('adopted')).toHaveLength(1)
    wrapper.unmount()
  })

  it('采用冲突（40900）渲染后端 conflicts 而非泛化报错', async () => {
    runState.run = runDetail('NEEDS_ATTENTION', ['pause', 'cancel'], [chapter(1, 'READY')])
    const conflictError = Object.assign(new Error('草稿版本已变化'), {
      code: 40900,
      data: { runVersion: 6, chapters: [], conflicts: [{ type: 'DRAFT_VERSION', ordinal: 1, message: '草稿版本已变化' }] },
    })
    runState.adopt.mockRejectedValue(conflictError)
    const wrapper = await mountPanel()

    await wrapper.find('[data-adopt-check="1"]').setValue(true)
    await wrapper.find('[data-adopt-run]').trigger('click')
    await flushPromises()

    const conflicts = wrapper.find('[data-adopt-conflicts]')
    expect(conflicts.exists()).toBe(true)
    expect(conflicts.text()).toContain('草稿版本已变化')
    expect(wrapper.emitted('error')).toBeUndefined()
    wrapper.unmount()
  })

  it('展开章节显示候选正文与连续性摘要', async () => {
    runState.run = runDetail('NEEDS_ATTENTION', ['pause', 'cancel'], [chapter(1, 'READY'), chapter(2, 'READY')])
    wb.getRunChapterCandidate.mockResolvedValue({
      id: 801,
      revision: 1,
      text: '雨夜，他推开了旧宅的门。',
      continuity: { report: { summary: '温言抵达雾港，得知封港隐情。', warnings: [] } },
    })
    const wrapper = await mountPanel()

    await wrapper.find('button[aria-label="查看第 1 章候选"]').trigger('click')
    await flushPromises()

    const view = wrapper.find('[data-candidate-view="1"]')
    expect(view.text()).toContain('雨夜，他推开了旧宅的门。')
    expect(view.find('[data-candidate-summary]').text()).toContain('温言抵达雾港')
    wrapper.unmount()
  })

  it('连续性未通过判定可裁定误报并绑定候选版本', async () => {
    runState.run = runDetail('NEEDS_ATTENTION', ['pause', 'cancel', 'rewrite'], [chapter(1, 'READY')])
    wb.getRunChapterCandidate.mockResolvedValue({
      id: 801,
      revision: 2,
      text: '雨夜，他推开了旧宅的门。',
      continuity: {
        report: {
          summary: '温言抵达雾港。',
          warnings: [],
          checks: [{ checkId: 'c1', kind: 'LOCKED', description: '第6章才揭晓身份', verdict: 'UNKNOWN', reason: '缺少可靠判定' }],
        },
      },
    })
    wb.resolveContinuityIssue.mockResolvedValue(undefined)
    const wrapper = await mountPanel()

    await wrapper.find('button[aria-label="查看第 1 章候选"]').trigger('click')
    await flushPromises()
    await wrapper.find('[data-adjudicate="c1"]').trigger('click')
    await flushPromises()

    expect(wb.resolveContinuityIssue).toHaveBeenCalledWith(
      8, 31, 'k1', 'c1',
      expect.objectContaining({ expectedVersion: 5, candidateId: 801, candidateRevision: 2 }),
    )
    wrapper.unmount()
  })

  it('待裁定汇总后一次批量放行', async () => {
    runState.run = runDetail('NEEDS_ATTENTION', ['pause', 'cancel', 'rewrite'], [
      chapter(1, 'READY'),
      chapter(2, 'READY'),
    ])
    wb.getRunChapterCandidate.mockImplementation(async (_bookId: number, _runId: number, chapterKey: string) => ({
      id: chapterKey === 'k1' ? 801 : 802,
      revision: 2,
      text: '正文',
      continuity: {
        report: {
          checks: [
            { checkId: 'c1', kind: 'LOCKED', description: '约束一', verdict: 'UNKNOWN' },
            { checkId: 'c2', kind: 'REQUIRED_EVENT', description: '事件二', verdict: 'PASS' },
          ],
        },
      },
    }))
    wb.resolveContinuityIssues.mockResolvedValue(2)
    const wrapper = await mountPanel()

    await wrapper.find('[data-scan-issues]').trigger('click')
    await flushPromises()
    expect(wrapper.findAll('[data-pending-check]')).toHaveLength(2)

    await wrapper.find('[data-batch-adjudicate]').trigger('click')
    expect(wb.resolveContinuityIssues).not.toHaveBeenCalled()
    await wrapper.find('[data-batch-adjudicate]').trigger('click')
    await flushPromises()

    expect(wb.resolveContinuityIssues).toHaveBeenCalledWith(8, 31, expect.objectContaining({
      expectedVersion: 5,
      items: [
        expect.objectContaining({ chapterKey: 'k1', issueId: 'c1', candidateId: 801, candidateRevision: 2 }),
        expect.objectContaining({ chapterKey: 'k2', issueId: 'c1', candidateId: 802, candidateRevision: 2 }),
      ],
    }))
    wrapper.unmount()
  })

  it('换版重写：先展示影响范围，反馈必填后确认调用 REWRITE', async () => {
    runState.run = runDetail('NEEDS_ATTENTION', ['pause', 'cancel', 'rewrite'], [chapter(1, 'READY')])
    const wrapper = await mountPanel()

    await wrapper.find('[data-rewrite-open]').trigger('click')
    await flushPromises()

    const dialog = wrapper.find('[data-rewrite-dialog]')
    expect(dialog.exists()).toBe(true)
    expect(dialog.text()).toContain('将作废之后的 2 个候选章节卡')

    const confirm = wrapper.find('[data-rewrite-confirm]')
    expect(confirm.attributes('disabled')).toBeDefined()

    await wrapper.find('[data-rewrite-reason]').setValue('节奏太拖，从冲突爆发写起')
    await confirm.trigger('click')
    await flushPromises()

    expect(runState.retry).toHaveBeenCalledWith('k1', { mode: 'REWRITE', reason: '节奏太拖，从冲突爆发写起', confirmImpact: true })
    wrapper.unmount()
  })

  it('失败章提供重跑与提取重试入口', async () => {
    runState.run = runDetail('NEEDS_ATTENTION', ['pause', 'cancel', 'retry-step'], [
      chapter(2, 'NEEDS_ATTENTION', { failureReason: '连续性提取失败', candidateId: 800, continuityReady: false }),
    ])
    const wrapper = await mountPanel()

    await wrapper.find('button[aria-label="重跑第 2 章"]').trigger('click')
    expect(runState.retry).toHaveBeenCalledWith('k2', { mode: 'STEP' })

    await wrapper.find('button[aria-label="重试提取第 2 章"]').trigger('click')
    expect(runState.retry).toHaveBeenCalledWith('k2', { mode: 'EXTRACTION', candidateId: 800 })
    wrapper.unmount()
  })

  it('已完成任务可发起卷末审查并渲染报告问题', async () => {
    runState.run = runDetail('READY', ['rewrite', 'switch', 'review'], [
      chapter(1, 'READY'), chapter(2, 'READY'),
    ])
    wb.getBookReview.mockResolvedValue({
      id: 54, bookId: 8, runId: 31, planId: 21, volumeKey: null, startOrdinal: 1, endOrdinal: 12,
      scopeComplete: false, initiator: 'DIRECTOR', status: 'DONE', version: 1,
      failureCode: null, failureReason: null,
      report: {
        summary: '整体连贯，伏笔待回收。',
        deterministicIssues: [],
        modelIssues: [{
          source: 'MODEL', kind: 'FORESHADOW', severity: 'WARNING', chapterOrdinal: 2,
          relatedOrdinals: [1], candidateId: 802, candidateRevision: 1,
          quote: '关键引文', quoteVerified: true, description: '来信伏笔未回收',
        }],
        blockingCount: 0, warningCount: 1, infoCount: 0,
      },
      createdAt: null, updatedAt: null,
    })
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-volume-review]').exists()).toBe(true)
    expect(wrapper.find('[data-review-issues]').text()).toContain('来信伏笔未回收')
    expect(wrapper.find('[data-review-jump="2"]').exists()).toBe(true)

    await wrapper.find('[data-review-create]').trigger('click')
    await flushPromises()
    expect(wb.createBookReview).toHaveBeenCalledWith(8, 31)
    expect(wrapper.find('[data-review-status]').text()).toContain('审查中')
    wrapper.unmount()
  })

  it('提档章节展示质量档与本章费用', async () => {
    runState.run = runDetail('READY', ['review'], [
      chapter(1, 'READY', { qualityMode: 'PRECISE', tokensUsed: 12345 }),
      chapter(2, 'READY', { qualityMode: 'REFINED', tokensUsed: 678 }),
    ])
    const wrapper = await mountPanel()

    const text = wrapper.text()
    expect(text).toContain('精确提档')
    expect(text).toContain('精修提档')
    expect(text).toContain('12345 tokens')
    expect(text).toContain('678 tokens')
    wrapper.unmount()
  })

  it('全卷采用完成后可启动下一卷任务', async () => {
    runState.run = runDetail('READY', [], [chapter(1, 'ADOPTED'), chapter(2, 'ADOPTED')])
    wb.getBookPlan.mockResolvedValue({
      content: {
        volumes: [
          { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 12, status: 'REFINED' },
          { volumeKey: 'v2', volumeNo: 2, startOrdinal: 13, endOrdinal: 24, status: 'SUMMARY' },
        ],
      },
    })
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-volume-nav]').exists()).toBe(true)
    expect(wrapper.find('[data-volume-jump="2"]').exists()).toBe(true)
    await wrapper.find('[data-next-volume]').trigger('click')
    await flushPromises()
    expect(runState.create).toHaveBeenCalledWith(
      21,
      expect.objectContaining({ endOrdinal: 24, trialEnabled: true, executionMode: 'WORKFLOW' }),
    )
    wrapper.unmount()
  })

  it('已取消任务重启默认走工作流，质量档沿用原任务', async () => {
    runState.run = runDetail('CANCELLED', [], [chapter(1, 'CANCELLED')])
    ;(runState.run as { run: Record<string, unknown> }).run.policy = { executionMode: 'AUTONOMOUS', mode: 'REFINED' }
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-run-cancelled]').exists()).toBe(true)
    expect(wrapper.find('[data-restart-plan-hint]').exists()).toBe(false)
    expect((wrapper.find('[data-restart-mode-workflow]').element as HTMLInputElement).checked).toBe(true)

    await wrapper.find('[data-restart-run]').trigger('click')
    await flushPromises()

    expect(runState.create).toHaveBeenCalledWith(21, {
      planVersion: 2,
      trialEnabled: true,
      executionMode: 'WORKFLOW',
      mode: 'REFINED',
    })
    wrapper.unmount()
  })

  it('已取消任务可切换为自主导演重启', async () => {
    runState.run = runDetail('CANCELLED', [], [chapter(1, 'CANCELLED')])
    const wrapper = await mountPanel()

    await wrapper.find('[data-restart-mode-autonomous]').setValue()
    await wrapper.find('[data-restart-run]').trigger('click')
    await flushPromises()

    expect(runState.create).toHaveBeenCalledWith(21, expect.objectContaining({
      executionMode: 'AUTONOMOUS',
      mode: 'STANDARD',
    }))
    wrapper.unmount()
  })

  it('已取消任务基于旧规划时提示按当前新版规划重启', async () => {
    runState.run = runDetail('CANCELLED', [], [])
    const wrapper = await mountPanel(999)

    const hint = wrapper.find('[data-restart-plan-hint]')
    expect(hint.exists()).toBe(true)
    expect(hint.text()).toContain('第 2 版')

    await wrapper.find('[data-restart-run]').trigger('click')
    await flushPromises()
    expect(runState.create).toHaveBeenCalledWith(999, expect.objectContaining({ planVersion: 2 }))
    wrapper.unmount()
  })

  it('取消任务先弹二次确认，确认后才调用取消接口', async () => {
    runState.run = runDetail('RUNNING', ['pause', 'cancel'], [chapter(1, 'RUNNING')])
    const wrapper = await mountPanel()

    await wrapper.find('[data-run-cancel]').trigger('click')
    expect(runState.cancel).not.toHaveBeenCalled()
    expect(wrapper.find('[data-cancel-dialog]').exists()).toBe(true)

    await wrapper.find('[data-cancel-dismiss]').trigger('click')
    expect(wrapper.find('[data-cancel-dialog]').exists()).toBe(false)
    expect(runState.cancel).not.toHaveBeenCalled()

    await wrapper.find('[data-run-cancel]').trigger('click')
    await wrapper.find('[data-cancel-confirm]').trigger('click')
    await flushPromises()
    expect(runState.cancel).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('未全部采用时不展示下一卷入口', async () => {
    runState.run = runDetail('READY', [], [chapter(1, 'ADOPTED'), chapter(2, 'READY')])
    wb.getBookPlan.mockResolvedValue({
      content: {
        volumes: [
          { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 12, status: 'REFINED' },
          { volumeKey: 'v2', volumeNo: 2, startOrdinal: 13, endOrdinal: 24, status: 'SUMMARY' },
        ],
      },
    })
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-next-volume]').exists()).toBe(false)
    wrapper.unmount()
  })
})
