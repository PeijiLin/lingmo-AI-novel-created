import { flushPromises, mount } from '@vue/test-utils'
import { defineComponent, h, nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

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

const toastMock = vi.hoisted(() => ({
  error: vi.fn(),
  success: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/api/wholeBookStream', () => ({
  streamBookRun: vi.fn(() => new Promise(() => {})),
}))
vi.mock('@/composables/useToast', () => ({
  toast: toastMock,
  useToast: () => toastMock,
}))

import ChapterWorkbench from '../ChapterWorkbench.vue'
import { provideWholeBook, type WholeBookStore } from '@/composables/useWholeBookStore'
import { resetMotionPreference } from '@/composables/useMotionPreference'
import type { BookPlanVo, BookRunChapter, BookRunDetail } from '@/api/wholeBook'

function plan(): BookPlanVo {
  return {
    id: 31,
    bookId: 8,
    revision: 2,
    version: 3,
    status: 'CONFIRMED',
    intent: { synopsis: '雾港旧信', targetTotalWords: 30000, chapterCount: 2, targetChapterWords: 2500 },
    content: {
      mainPlot: '雨夜密信线索',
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
      id: 7,
      bookId: 8,
      planId: 31,
      planVersion: 3,
      version: 1,
      startOrdinal: 1,
      endOrdinal: 2,
      status: 'PAUSED',
      trialEnabled: false,
      trialConfirmed: false,
      actions: ['pause', 'resume', 'cancel'],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...extra,
    },
    chapters,
    totalTokens: 100,
    usage: { usedTokens: 100, reservedTokens: 0, uncertainTokens: 0 },
    pending: null,
  } as BookRunDetail
}

function baseApi() {
  localStorage.setItem('guest:lingmo:book-plan:8', '31')
  api.getBookPlan.mockResolvedValue(plan())
  api.listBookRuns.mockResolvedValue([{ id: 7, status: 'PAUSED' }])
  api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12, maxPlanExtension: 30 })
  api.getBookReview.mockResolvedValue(null)
  api.getRunActivity.mockResolvedValue({ current: { runStatus: 'PAUSED' }, events: [] })
}

async function mountWorkbench(withProps = false) {
  let store!: WholeBookStore
  const highlightQuery = ref<string | null>(null)
  const highlightSeq = ref(0)
  const openTodoCount = ref(0)

  const Host = defineComponent({
    setup() {
      store = provideWholeBook(8)
      void store.init()
      return () => h(ChapterWorkbench, {
        ...(withProps ? { highlightQuery: highlightQuery.value, highlightSeq: highlightSeq.value } : {}),
        onOpenTodo: () => { openTodoCount.value += 1 },
      })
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
  return { wrapper, store, highlightQuery, highlightSeq, openTodoCount }
}

describe('ChapterWorkbench · 流式稿纸、证据定位与去冗余', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    document.body.innerHTML = ''
    resetMotionPreference()
    baseApi()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('流式草稿卡：运行中且 liveDrafts[chapterKey] 有正文时渲染 4 步阶段条、实时正文与回到底部恢复按钮', async () => {
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'RUNNING', { currentStage: 'WRITING', actualWords: 120, targetWords: 2000, continuityReady: false }),
      chapter(2, 'PENDING'),
    ], { status: 'RUNNING' }))

    const { wrapper, store } = await mountWorkbench()
    store.liveDrafts.value = {
      k1: {
        chapterKey: 'k1',
        ordinal: 1,
        stage: 'WRITING',
        status: 'RUNNING',
        round: 1,
        text: '雾港的灯火一盏接一盏熄灭。\n\n他在门槛上捡到一封沾着雨水的信。',
        words: 31,
      },
    }
    await nextTick()

    const liveCard = wrapper.find('[data-live-card]')
    expect(liveCard.exists()).toBe(true)

    const stepper = liveCard.find('[data-live-stage-steps]')
    expect(stepper.exists()).toBe(true)
    expect(stepper.text()).toContain('规划')
    expect(stepper.text()).toContain('执笔')
    expect(stepper.text()).toContain('审校')
    expect(stepper.text()).toContain('连续性')
    expect(stepper.find('[data-stage-step="writing"]').attributes('data-stage-state')).toBe('active')

    const meta = liveCard.find('[data-live-meta]')
    expect(meta.classes()).toContain('tabular-nums')
    expect(meta.text()).toContain('31')

    const streamBox = liveCard.find('[data-live-stream-text]')
    expect(streamBox.exists()).toBe(true)
    expect(streamBox.text()).toContain('雾港的灯火一盏接一盏熄灭。')
    expect(liveCard.find('[data-live-skeleton]').exists()).toBe(false)
    expect(wrapper.find('[data-stream-follow-resume]').exists()).toBe(false)

    // 模拟用户向上滚动离开底部 -> 暂停自动跟随并出现恢复按钮
    const el = streamBox.element as HTMLElement
    Object.defineProperty(el, 'scrollHeight', { configurable: true, value: 800 })
    Object.defineProperty(el, 'clientHeight', { configurable: true, value: 200 })
    el.scrollTop = 100
    await streamBox.trigger('scroll')
    await nextTick()

    const resumeBtn = wrapper.find('[data-stream-follow-resume]')
    expect(resumeBtn.exists()).toBe(true)
    expect(resumeBtn.text()).toContain('回到底部继续跟随 ↓')

    // 暂停跟随期间追加文本不会强拉回底部
    store.liveDrafts.value = {
      ...store.liveDrafts.value,
      k1: { ...store.liveDrafts.value.k1, text: `${store.liveDrafts.value.k1.text}\n\n新的一行。`, words: 35 },
    }
    await nextTick()
    expect(el.scrollTop).toBe(100)

    // 点击恢复按钮滚回底部并隐藏按钮
    await resumeBtn.trigger('click')
    await nextTick()
    expect(el.scrollTop).toBe(800)
    expect(wrapper.find('[data-stream-follow-resume]').exists()).toBe(false)

    wrapper.unmount()
  })

  it('移除底部 ReviewReasons 并展示章头冲突胶囊，点击胶囊 emit open-todo', async () => {
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, attempt: 1, actualWords: 1800, targetWords: 2500 }),
      chapter(2, 'PENDING'),
    ]))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11,
      revision: 1,
      draftId: 51,
      expectedContentRevision: 1,
      text: '第一段正文。\n\n第二段正文。',
      snapshotId: 1,
      fingerprint: 'f',
      review: {
        approved: true,
        overallScore: 7,
        issues: [
          { severity: 'HIGH', type: 'TIMELINE', evidence: '第 1 章', problem: '铃声时间早于子时', suggestion: '后移' },
        ],
      },
      continuity: {
        status: 'BLOCKED',
        report: {
          summary: '1 项阻断',
          checks: [
            { checkId: 'c1', kind: 'PROP', description: '信封破损', verdict: 'BLOCKED', reason: '前章完好' },
          ],
        },
      },
    })

    const { wrapper, openTodoCount } = await mountWorkbench()

    expect(wrapper.find('[data-review-card]').exists()).toBe(false)
    const pill = wrapper.find('[data-header-conflict-pill]')
    expect(pill.exists()).toBe(true)
    expect(pill.text()).toContain('1')

    await pill.trigger('click')
    expect(openTodoCount.value).toBe(1)
    wrapper.unmount()
  })

  it('locateEvidence：段落索引高亮、归一与首句匹配、以及空/未命中降级提示', async () => {
    vi.useFakeTimers()
    api.getBookRun.mockResolvedValue(runDetail([
      chapter(1, 'READY', { candidateId: 11, attempt: 1, actualWords: 1800, targetWords: 2500 }),
      chapter(2, 'PENDING'),
    ]))
    api.getRunChapterCandidate.mockResolvedValue({
      id: 11,
      revision: 1,
      draftId: 51,
      expectedContentRevision: 1,
      text: '雾港的初冬来得很早，石阶上结了薄霜。\n\n门缝里塞进一封雨夜密信，火漆已经开裂，背面画着一枚断铃。\n\n沈砚把信压在灯座下，转身熄了油灯。',
      snapshotId: 1,
      fingerprint: 'f',
    })

    const { wrapper, highlightQuery, highlightSeq } = await mountWorkbench(true)
    const scrollIntoView = vi.fn()
    const paragraphs = wrapper.findAll('[data-candidate-text] [data-paragraph-index]')
    expect(paragraphs).toHaveLength(3)
    for (const p of paragraphs) {
      (p.element as HTMLElement).scrollIntoView = scrollIntoView
    }

    const wb = wrapper.findComponent(ChapterWorkbench) as unknown as {
      vm: { locateEvidence: (query: string) => boolean }
    }

    // 1. 精确匹配高亮 2.5s
    expect(wb.vm.locateEvidence('雨夜密信')).toBe(true)
    await nextTick()
    expect(paragraphs[1].attributes('data-evidence-highlighted')).toBe('true')
    expect(scrollIntoView).toHaveBeenCalledWith(expect.objectContaining({ block: 'center' }))

    vi.advanceTimersByTime(2500)
    await nextTick()
    expect(paragraphs[1].attributes('data-evidence-highlighted')).toBeUndefined()

    // 2. 归一子串匹配（标点与空白差异）与前 16 字分句匹配
    expect(wb.vm.locateEvidence('门缝里塞进一封雨夜密信 火漆已经开裂，后来被人改写过结尾')).toBe(true)
    await nextTick()
    expect(paragraphs[1].attributes('data-evidence-highlighted')).toBe('true')

    // 3. prop 驱动定位（highlightSeq 递增）
    highlightQuery.value = '灯座下'
    highlightSeq.value = 1
    await nextTick()
    expect(paragraphs[2].attributes('data-evidence-highlighted')).toBe('true')

    // 4. 未命中与空字符串：不抛错、返回 false、提示不阻塞
    expect(wb.vm.locateEvidence('不存在的改写句')).toBe(false)
    await nextTick()
    expect(wrapper.find('[data-locate-hint]').exists()).toBe(true)
    expect(wrapper.find('[data-locate-hint]').text()).toContain('未在当前稿')
    expect(toastMock.info).toHaveBeenCalled()

    toastMock.info.mockClear()
    expect(wb.vm.locateEvidence('')).toBe(false)
    await nextTick()
    expect(wrapper.find('[data-locate-hint]').exists()).toBe(true)
    expect(toastMock.info).toHaveBeenCalled()

    wrapper.unmount()
  })
})
