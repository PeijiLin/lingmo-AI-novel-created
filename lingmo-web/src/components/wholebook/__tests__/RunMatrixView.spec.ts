import { flushPromises, mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'
import type { BookPlanVo, BookRunChapter, BookRunDetail } from '@/api/wholeBook'

vi.mock('@/api/wholeBook', () => ({
  listBookPlans: vi.fn(),
  listBookRuns: vi.fn(),
  getBookPlan: vi.fn(),
  getBookRun: vi.fn(),
  getRunActivity: vi.fn(),
  getCreationCapabilities: vi.fn(),
  getBookReview: vi.fn(),
  isWholeBookUnavailable: () => false,
}))
vi.mock('@/api/wholeBookStream', () => ({
  streamBookRun: vi.fn(() => new Promise(() => {})),
}))
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
}))

import RunMatrixView from '../RunMatrixView.vue'
import { provideWholeBook, type WholeBookStore } from '@/composables/useWholeBookStore'

function makePlan(): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 2,
    version: 3,
    status: 'CONFIRMED',
    intent: { synopsis: '雾港长夜', targetTotalWords: 12500, chapterCount: 5, targetChapterWords: 2500 },
    content: {
      mainPlot: '追查铜铃旧案',
      volumes: [
        { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 3, goal: '雾港初冬。' },
        { volumeKey: 'v2', volumeNo: 2, startOrdinal: 4, endOrdinal: 5, goal: '寒江来信。' },
      ],
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '发现旧信', plotTurn: '少一枚铃', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500, qualityMode: 'REFINED' },
        { chapterKey: 'k3', title: '灯下故人', objective: '认出故人', plotTurn: '故人问铃', targetWords: 2500, qualityMode: 'REFINED' },
        { chapterKey: 'k4', title: '雪夜来客', objective: '夜访渡口', plotTurn: '身份反转', targetWords: 2500, qualityMode: 'PRECISE' },
        { chapterKey: 'k5', title: '渡口回声', objective: '收束卷末', plotTurn: '铃声再起', targetWords: 2500 },
      ],
    },
    validationIssues: [],
    continuation: { startOrdinal: 1, prefix: [], placeholders: [] },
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
    targetWords: 2500,
    actualWords: status === 'READY' || status === 'ADOPTED' ? 2400 : 0,
    ...extra,
  }
}

function makeRun(chapters: BookRunChapter[]): BookRunDetail {
  return {
    run: {
      id: 7,
      bookId: 8,
      planId: 31,
      planVersion: 3,
      version: 1,
      startOrdinal: 1,
      endOrdinal: 5,
      status: 'RUNNING',
      trialEnabled: false,
      trialConfirmed: true,
      actions: ['pause', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
    },
    chapters,
    totalTokens: 1000,
    usage: { usedTokens: 1000, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  }
}

async function mountMatrix(
  setupStore: (store: WholeBookStore) => void,
  props: { filter?: 'all' | 'running' | 'ready' | 'blocked' } = {},
) {
  let store!: WholeBookStore
  const Host = defineComponent({
    setup() {
      store = provideWholeBook(8)
      store.plan.value = makePlan()
      setupStore(store)
      return () => h(RunMatrixView, props)
    },
  })
  const wrapper = mount(Host, { attachTo: document.body })
  await flushPromises()
  return { wrapper, matrix: wrapper.findComponent(RunMatrixView), store }
}

describe('RunMatrixView · 全景进度表', () => {
  it('渲染吸顶表头 9 列、连续 1 起始序号、标准与 L6 精修规划状态', async () => {
    const { wrapper } = await mountMatrix((store) => {
      store.run.value = makeRun([
        makeChapter(1, 'READY', { highReviewIssueCount: 0, continuityReady: true }),
        makeChapter(2, 'RUNNING', { qualityMode: 'REFINED', currentStage: 'PLANNING', continuityReady: false }),
        makeChapter(3, 'RUNNING', { qualityMode: 'REFINED', currentStage: 'WRITING', continuityReady: false, highReviewIssueCount: 1 }),
        makeChapter(4, 'PENDING', { qualityMode: 'PRECISE', continuityReady: false }),
        makeChapter(5, 'ADOPTED', { highReviewIssueCount: 0, continuityReady: true }),
      ])
      store.liveDrafts.value = {
        k3: { chapterKey: 'k3', ordinal: 3, stage: 'WRITING', status: 'STREAMING', text: '雨夜灯火通明', words: 1280 },
      }
    })

    const thead = wrapper.find('thead')
    expect(thead.classes()).toContain('sticky')
    const headers = thead.findAll('th').map((th) => th.text().trim())
    expect(headers).toEqual(['序号', '章节', '规划', '执笔', '审校', '连续性', '字数', '状态', '快捷操作'])

    const rows = wrapper.findAll('tbody tr')
    expect(rows).toHaveLength(5)
    expect(rows.map((row) => row.find('td').text().trim())).toEqual(['1', '2', '3', '4', '5'])
    expect(rows[0].find('td').classes()).toContain('tabular-nums')

    // 规划列：标准章卡 vs L6 精修规划三态
    expect(rows[0].find('[data-cell="plan"]').text()).toContain('✓ 章卡已定')
    expect(rows[1].find('[data-cell="plan"]').text()).toContain('● 精修规划中')
    expect(rows[2].find('[data-cell="plan"]').text()).toContain('✓ 精修规划')
    expect(rows[3].find('[data-cell="plan"]').text()).toContain('○ 待规划')

    // 执笔列：实时流式字数 + 完成 + 待写
    expect(rows[0].find('[data-cell="writing"]').text()).toContain('✓ 完成')
    expect(rows[2].find('[data-cell="writing"]').text()).toContain('执笔中')
    expect(rows[2].find('[data-cell="writing"]').text()).toContain('1,280')
    expect(rows[3].find('[data-cell="writing"]').text()).toContain('○ 待写')

    // 审校列：0 -> ✓ 通过，>0 -> ! N 条高优
    expect(rows[0].find('[data-cell="review"]').text()).toContain('✓ 通过')
    expect(rows[2].find('[data-cell="review"]').text()).toContain('! 1 条高优')
    expect(rows[3].find('[data-cell="review"]').text()).toContain('○ 待检')

    wrapper.unmount()
  })

  it('连续性阻断行展示暖色底高亮、! 2 项阻断，并触发 handle-conflict 与 rewrite-chapter', async () => {
    const blockedChapter = makeChapter(2, 'NEEDS_ATTENTION', {
      continuityReady: false,
      pendingContinuityCount: 2,
      actualWords: 2300,
    })
    const { wrapper, matrix } = await mountMatrix((store) => {
      store.run.value = makeRun([
        makeChapter(1, 'ADOPTED', { highReviewIssueCount: 0, continuityReady: true }),
        blockedChapter,
        makeChapter(3, 'PENDING'),
      ])
    })

    const conflictRow = wrapper.find('[data-matrix-row="2"]')
    expect(conflictRow.classes()).toContain('bg-cinnabar-wash/40')
    expect(conflictRow.find('[data-cell="continuity"]').text()).toContain('! 2 项阻断')
    expect(conflictRow.find('[data-cell="writing"]').text()).toContain('! 异常')

    await conflictRow.find('[data-matrix-conflict="2"]').trigger('click')
    expect(matrix.emitted('handle-conflict')).toEqual([[2]])
    expect(matrix.emitted('inspect-chapter')).toBeUndefined()

    await conflictRow.find('[data-matrix-rewrite="2"]').trigger('click')
    expect(matrix.emitted('rewrite-chapter')?.[0]?.[0]).toMatchObject({ chapterKey: 'k2', ordinal: 2 })
    expect(matrix.emitted('inspect-chapter')).toBeUndefined()

    wrapper.unmount()
  })

  it('READY 且 continuityReady 行渲染采用按钮并触发 adopt-chapter，点击行触发 inspect-chapter', async () => {
    const readyChapter = makeChapter(1, 'READY', { continuityReady: true, highReviewIssueCount: 0, actualWords: 2450 })
    const { wrapper, matrix } = await mountMatrix((store) => {
      store.run.value = makeRun([
        readyChapter,
        makeChapter(2, 'RUNNING', { currentStage: 'CRITIC', continuityReady: false }),
        makeChapter(3, 'RUNNING', { currentStage: 'CONTINUITY', continuityReady: false }),
      ])
    })

    const row1 = wrapper.find('[data-matrix-row="1"]')
    const adoptBtn = row1.find('[data-matrix-adopt="1"]')
    expect(adoptBtn.exists()).toBe(true)
    expect(adoptBtn.attributes('class')).not.toContain('bg-cinnabar')
    expect(row1.find('[data-cell="words"]').text()).toContain('2,450 / 2,500')

    await adoptBtn.trigger('click')
    expect(matrix.emitted('adopt-chapter')?.[0]?.[0]).toMatchObject({ chapterKey: 'k1', ordinal: 1 })
    expect(matrix.emitted('inspect-chapter')).toBeUndefined()

    // 活跃审校与连续性检查中状态
    expect(wrapper.find('[data-matrix-row="2"] [data-cell="review"]').text()).toContain('● 审校中')
    expect(wrapper.find('[data-matrix-row="3"] [data-cell="continuity"]').text()).toContain('● 检查中')

    await row1.trigger('click')
    expect(matrix.emitted('inspect-chapter')).toEqual([[1]])

    wrapper.unmount()
  })

  it('回归：非运行态精修章不显示精修规划中，已取消章无重写，范围外不可选行不渲染按钮也不触发 inspect-chapter', async () => {
    const { wrapper, matrix } = await mountMatrix((store) => {
      const detail = makeRun([
        makeChapter(1, 'READY', { continuityReady: true, highReviewIssueCount: 0 }),
        makeChapter(2, 'NEEDS_ATTENTION', { qualityMode: 'REFINED', currentStage: 'PLANNING', continuityReady: false }),
        makeChapter(3, 'CANCELLED', { qualityMode: 'REFINED', currentStage: 'PLANNING', continuityReady: false }),
        makeChapter(4, 'READY', { qualityMode: 'PRECISE', currentStage: 'PLANNING', continuityReady: true }),
        makeChapter(5, 'READY', { continuityReady: true }),
      ])
      detail.run.endOrdinal = 4
      store.run.value = detail
    })

    // 1. NEEDS_ATTENTION / CANCELLED / READY 且 currentStage='PLANNING' 均不得显示「精修规划中」
    const row2Plan = wrapper.find('[data-matrix-row="2"] [data-cell="plan"]').text()
    expect(row2Plan).not.toContain('精修规划中')
    expect(row2Plan).toContain('! 规划中断')
    const row3Plan = wrapper.find('[data-matrix-row="3"] [data-cell="plan"]').text()
    expect(row3Plan).not.toContain('精修规划中')
    expect(row3Plan).toContain('× 已取消')
    const row4Plan = wrapper.find('[data-matrix-row="4"] [data-cell="plan"]').text()
    expect(row4Plan).not.toContain('精修规划中')
    expect(row4Plan).toContain('✓ 精修规划')

    // 2. CANCELLED 行不渲染重写按钮
    expect(wrapper.find('[data-matrix-rewrite="3"]').exists()).toBe(false)

    // 3. outOfRange（selectable: false，保留 runChapter）不渲染任何行内按钮且点击不触发 inspect-chapter
    const outOfRangeRow = wrapper.find('[data-matrix-row="5"]')
    expect(outOfRangeRow.findAll('[data-cell="actions"] button')).toHaveLength(0)
    await outOfRangeRow.trigger('click')
    expect(matrix.emitted('inspect-chapter')).toBeUndefined()

    wrapper.unmount()
  })

  it('回归：REFINED/PRECISE 且无 currentStage 时，CANCELLED 显示已取消、NEEDS_ATTENTION 显示待处理', async () => {
    const { wrapper } = await mountMatrix((store) => {
      store.run.value = makeRun([
        makeChapter(2, 'CANCELLED', { qualityMode: 'REFINED', currentStage: null, continuityReady: false }),
        makeChapter(3, 'NEEDS_ATTENTION', { qualityMode: 'PRECISE', currentStage: null, continuityReady: false }),
      ])
    })

    const row2Plan = wrapper.find('[data-matrix-row="2"] [data-cell="plan"]').text()
    expect(row2Plan).toContain('× 已取消')
    expect(row2Plan).not.toContain('精修规划')

    const row3Plan = wrapper.find('[data-matrix-row="3"] [data-cell="plan"]').text()
    expect(row3Plan).toContain('! 待处理')
    expect(row3Plan).not.toContain('精修规划')

    wrapper.unmount()
  })

  it('支持 filter prop 过滤行、保持 1 起始连续序号，空结果渲染重置按钮并发出 reset-filter', async () => {
    const setup = (store: WholeBookStore) => {
      const detail = makeRun([
        makeChapter(1, 'ADOPTED'),
        makeChapter(2, 'READY', { pendingContinuityCount: 1 }),
        makeChapter(3, 'NEEDS_ATTENTION', { continuityReady: false, pendingContinuityCount: 0 }),
        makeChapter(4, 'READY'),
        makeChapter(5, 'NEEDS_ATTENTION', { continuityReady: false, pendingContinuityCount: 2 }),
      ])
      detail.run.endOrdinal = 4
      store.run.value = detail
    }

    const blocked = await mountMatrix(setup, { filter: 'blocked' })
    const blockedRows = blocked.wrapper.findAll('[data-matrix-row]')
    // 范围外第 5 章被排除；第 2 章 READY+pendingContinuityCount 与第 3 章 NEEDS_ATTENTION 入选并从 1 连续编号
    expect(blockedRows.map((r) => r.attributes('data-matrix-row'))).toEqual(['2', '3'])
    expect(blockedRows.map((r) => r.find('td').text().trim())).toEqual(['1', '2'])
    blocked.wrapper.unmount()

    const running = await mountMatrix(setup, { filter: 'running' })
    expect(running.wrapper.find('[data-matrix-empty-filter]').exists()).toBe(true)
    await running.wrapper.find('[data-matrix-filter-reset]').trigger('click')
    expect(running.matrix.emitted('reset-filter')).toHaveLength(1)
    running.wrapper.unmount()
  })
})
