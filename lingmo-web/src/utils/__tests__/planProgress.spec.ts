import { describe, expect, it } from 'vitest'
import type { BookPlanVo, BookRunChapter, BookRunDetail } from '@/api/wholeBook'
import {
  buildPlanSpine,
  chapterStateFromStatus,
  chapterStateVisual,
  defaultSelectedOrdinal,
  PLAN_CHAPTER_STATES,
} from '../planProgress'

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
      chapters: [
        { chapterKey: 'k1', title: '铜铃', objective: '接手第一夜巡', plotTurn: '铜铃少一枚', targetWords: 2500 },
        { chapterKey: 'k2', title: '薄冰', objective: '冰下寻铃', plotTurn: '缠着红线', targetWords: 2500 },
        { chapterKey: 'k3', title: '灯下故人', objective: '认出故人', plotTurn: '问起铜铃', targetWords: 2500 },
        { chapterKey: 'k4', title: '渡船', objective: '遇见乘客', plotTurn: '不肯报名', targetWords: 2500 },
      ],
      volumes: [
        { volumeKey: 'v1', volumeNo: 1, startOrdinal: 1, endOrdinal: 2, goal: '雾港初冬。沈砚接手更房。' },
        { volumeKey: 'v2', volumeNo: 2, startOrdinal: 3, endOrdinal: 4, goal: '渡口风雪。名册风波。' },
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
    continuityReady: true,
    targetWords: 2500,
    actualWords: 0,
    ...extra,
  }
}

function run(chapters: BookRunChapter[], extra: Record<string, unknown> = {}): BookRunDetail {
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
      trialConfirmed: false,
      actions: [],
      policy: { executionMode: 'WORKFLOW', mode: 'STANDARD' },
      ...extra,
    },
    chapters,
    totalTokens: 0,
    usage: { usedTokens: 0, reservedTokens: 0, uncertainTokens: 0 },
  } as BookRunDetail
}

describe('planProgress · 计划进度映射与分组', () => {
  it('状态映射覆盖 8 种可见状态，符号 + 文字双通道且朱砂只用于已采用', () => {
    expect(PLAN_CHAPTER_STATES).toEqual([
      'adopted', 'ready', 'running', 'pending', 'blocked', 'cancelled', 'outOfPlan', 'outOfRange',
    ])
    const expected: Record<string, [string, string]> = {
      adopted: ['✓', '已采用'],
      ready: ['●', '待采用'],
      running: ['◐', '进行中'],
      pending: ['○', '待写'],
      blocked: ['!', '卡点'],
      cancelled: ['×', '已取消'],
      outOfPlan: ['◇', '计划外章'],
      outOfRange: ['—', '不在本次范围'],
    }
    for (const [state, [symbol, text]] of Object.entries(expected)) {
      const visual = chapterStateVisual(state as (typeof PLAN_CHAPTER_STATES)[number])
      expect(visual.symbol).toBe(symbol)
      expect(visual.text).toBe(text)
    }
    expect(chapterStateVisual('adopted').tone).toBe('cinnabar')
    expect(chapterStateVisual('blocked').tone).toBe('warning')
    expect(chapterStateFromStatus('NEEDS_ATTENTION')).toBe('blocked')
    expect(chapterStateFromStatus('ADOPTED')).toBe('adopted')
    expect(chapterStateFromStatus('READY')).toBe('ready')
    expect(chapterStateFromStatus('RUNNING')).toBe('running')
    expect(chapterStateFromStatus('PENDING')).toBe('pending')
    expect(chapterStateFromStatus('CANCELLED')).toBe('cancelled')
    expect(chapterStateFromStatus('UNKNOWN')).toBe('pending')
  })

  it('有卷规划：按卷分组，状态由任务章节驱动，缺任务行显示待写，任务计划外章单列末尾', () => {
    const groups = buildPlanSpine(plan(), run([
      chapter(1, 'ADOPTED'),
      chapter(2, 'READY', { candidateId: 22, continuityReady: true }),
      chapter(3, 'NEEDS_ATTENTION', { failureReason: '连续性检查未通过' }),
      chapter(4, 'RUNNING', { currentStage: 'WRITING' }),
      chapter(5, 'READY', { chapterKey: 'k5', candidateId: 55, continuityReady: true }),
    ]))

    expect(groups.map((g) => g.title)).toEqual([
      '雾港初冬',
      '渡口风雪',
      '计划外章',
    ])
    expect(groups[0]).toMatchObject({
      volumeNo: 1,
      rangeLabel: '第 1–2 章',
      chapters: [
        expect.objectContaining({ ordinal: 1, title: '铜铃', state: 'adopted', symbol: '✓', text: '已采用' }),
        expect.objectContaining({ ordinal: 2, title: '薄冰', state: 'ready', symbol: '●', text: '待采用' }),
      ],
    })
    expect(groups[1].chapters.map((c) => [c.ordinal, c.state])).toEqual([
      [3, 'blocked'],
      [4, 'running'],
    ])
    expect(groups[2].synthetic).toBe(true)
    expect(groups[2].chapters).toEqual([
      expect.objectContaining({
        ordinal: 5,
        state: 'outOfPlan',
        symbol: '◇',
        text: '计划外章',
        selectable: true,
        operationalState: 'ready',
      }),
    ])
  })

  it('计划有章但任务未建章显示待写；卷内落在任务范围外的章灰显不可选', () => {
    const groups = buildPlanSpine(plan(), run([
      chapter(1, 'ADOPTED'),
      chapter(2, 'RUNNING'),
    ], { startOrdinal: 1, endOrdinal: 2 }))

    const flat = groups.flatMap((g) => g.chapters)
    expect(flat.map((c) => [c.ordinal, c.state, c.selectable])).toEqual([
      [1, 'adopted', true],
      [2, 'running', true],
      [3, 'outOfRange', false],
      [4, 'outOfRange', false],
    ])
    expect(flat[2]).toMatchObject({ symbol: '—', text: '不在本次范围', inRunRange: false })
    expect(flat[2].ariaLabel).toBe('第 3 章 灯下故人，不在本次范围')
  })

  it('无卷数据：用任务范围合成平铺组，范围外计划章单列，计划外章在末尾', () => {
    const noVolumes = plan({
      intent: { synopsis: '雨夜小城的旧邮差', targetTotalWords: 30000, chapterCount: 4, targetChapterWords: 2500 },
      content: {
        mainPlot: '主线',
        volumes: [],
        chapters: [
          { chapterKey: 'a', title: '卷首', objective: '目标1', plotTurn: '转折1', targetWords: 2000 },
          { chapterKey: 'b', title: '', objective: '目标2', plotTurn: '转折2', targetWords: 2000 },
          { chapterKey: 'c', title: '卷中', objective: '目标3', plotTurn: '转折3', targetWords: 2000 },
          { chapterKey: 'd', title: '卷尾', objective: '目标4', plotTurn: '转折4', targetWords: 2000 },
        ],
      },
    })
    const groups = buildPlanSpine(noVolumes, run([
      chapter(1, 'PENDING'),
      chapter(2, 'READY', { candidateId: 22 }),
      chapter(5, 'RUNNING', { chapterKey: 'x5' }),
    ], { startOrdinal: 1, endOrdinal: 3 }))

    expect(groups.map((g) => g.key)).toEqual(['flat-1-3', 'out-of-range', 'out-of-plan'])
    expect(groups[0]).toMatchObject({
      synthetic: true,
      rangeLabel: '第 1–3 章',
      note: '未分卷 · 平铺',
    })
    expect(groups[0].chapters.map((c) => [c.ordinal, c.title, c.state])).toEqual([
      [1, '卷首', 'pending'],
      [2, '第 2 章', 'ready'], // 空章题回退
      [3, '卷中', 'pending'],
    ])
    expect(groups[1].chapters).toEqual([
      expect.objectContaining({ ordinal: 4, title: '卷尾', state: 'outOfRange', selectable: false }),
    ])
    expect(groups[2].chapters).toEqual([
      expect.objectContaining({ ordinal: 5, state: 'outOfPlan', operationalState: 'running' }),
    ])
  })

  it('无任务时计划章全部待写且可选；无规划时为空', () => {
    const groups = buildPlanSpine(plan(), null)
    expect(groups).toHaveLength(2)
    expect(groups.flatMap((g) => g.chapters).map((c) => [c.ordinal, c.state, c.selectable])).toEqual([
      [1, 'pending', true],
      [2, 'pending', true],
      [3, 'pending', true],
      [4, 'pending', true],
    ])
    expect(buildPlanSpine(null, null)).toEqual([])
  })

  it('默认选中优先级：卡点 → 待采用 → 进行中 → 第一个未完成 → 最后一章已采用', () => {
    const pick = (chapters: BookRunChapter[]) => defaultSelectedOrdinal(
      buildPlanSpine(plan(), run(chapters, { endOrdinal: 4 })),
      run(chapters, { endOrdinal: 4 }),
    )

    expect(pick([chapter(1, 'ADOPTED'), chapter(2, 'READY'), chapter(3, 'NEEDS_ATTENTION')])).toBe(3)
    expect(pick([chapter(1, 'ADOPTED'), chapter(2, 'READY'), chapter(3, 'RUNNING')])).toBe(2)
    expect(pick([chapter(1, 'ADOPTED'), chapter(2, 'RUNNING'), chapter(3, 'PENDING')])).toBe(2)
    expect(pick([chapter(1, 'ADOPTED'), chapter(2, 'PENDING')])).toBe(2)
    const adoptedChapters = [chapter(1, 'ADOPTED'), chapter(2, 'ADOPTED'), chapter(3, 'CANCELLED')]
    const adoptedRun = run(adoptedChapters, { endOrdinal: 3 })
    expect(defaultSelectedOrdinal(buildPlanSpine(plan(), adoptedRun), adoptedRun)).toBe(2)
    expect(defaultSelectedOrdinal([], null)).toBeNull()
  })

  it('深链选中的章在任务范围外时不可选；非法章序同样不可选（由调用方走默认）', () => {
    const groups = buildPlanSpine(plan(), run([chapter(1, 'RUNNING')], { startOrdinal: 1, endOrdinal: 1 }))
    const selectable = groups.flatMap((g) => g.chapters).filter((c) => c.selectable).map((c) => c.ordinal)
    expect(selectable).toEqual([1])
    expect(selectable).not.toContain(99)
  })

  it('续写规划（startOrdinal > 1）按规划起点与 chapterKey 对齐章序，不产生未归属卷或计划外章', () => {
    const continuationPlan = plan({
      continuation: {
        startOrdinal: 2,
        prefix: [{ draftId: 100, ordinal: 1, contentRevision: 1 }],
        placeholders: [],
      },
      content: {
        mainPlot: '续写主线',
        volumes: [
          { volumeKey: 'v1', volumeNo: 1, startOrdinal: 2, endOrdinal: 3, goal: '雾夜寻踪。' },
        ],
        chapters: [
          { chapterKey: 'ck-2', title: '第二章 更迭之页', objective: '进入书库', plotTurn: '自动翻页', targetWords: 800 },
          { chapterKey: 'ck-3', title: '第三章 批注归处', objective: '追查线索', plotTurn: '账册现世', targetWords: 800 },
        ],
      },
    })
    const continuationRun = run([
      chapter(2, 'ADOPTED', { chapterKey: 'ck-2', candidateId: 11 }),
      chapter(3, 'READY', { chapterKey: 'ck-3', candidateId: 12 }),
    ], { startOrdinal: 2, endOrdinal: 3 })

    const groups = buildPlanSpine(continuationPlan, continuationRun)
    expect(groups.map((g) => g.title)).toEqual(['雾夜寻踪'])
    expect(groups[0].chapters.map((c) => [c.ordinal, c.title, c.state])).toEqual([
      [2, '第二章 更迭之页', 'adopted'],
      [3, '第三章 批注归处', 'ready'],
    ])
  })

  it('CHECKING_CONTINUITY 与 RETRY_WAIT 映射为 running（进行中），不误显示为待写', () => {
    expect(chapterStateFromStatus('CHECKING_CONTINUITY')).toBe('running')
    expect(chapterStateFromStatus('RETRY_WAIT')).toBe('running')
  })
})
