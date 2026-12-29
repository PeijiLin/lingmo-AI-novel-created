/**
 * 整书左右工作台 · 计划卷章状态纯映射（无 Vue / 无接口依赖）。
 *
 * 左栏卷章导航的唯一数据入口：
 * - 状态映射（符号 + 文字双通道，分别对应 6 种任务状态 + 计划外 + 范围外）；
 * - 有卷按卷分组，无卷按任务范围合成平铺组；
 * - 默认选中优先级：卡点 → 待采用 → 进行中 → 第一个未完成 → 最后一章已采用。
 */
import type { BookChapterCard, BookPlanVo, BookRunChapter, BookRunDetail } from '@/api/wholeBook'

export const PLAN_CHAPTER_STATES = [
  'adopted',
  'ready',
  'running',
  'pending',
  'blocked',
  'cancelled',
  'outOfPlan',
  'outOfRange',
] as const

export type PlanChapterState = (typeof PLAN_CHAPTER_STATES)[number]

export type PlanChapterTone = 'cinnabar' | 'success' | 'indigo' | 'warning' | 'muted'

export interface ChapterStateVisual {
  symbol: string
  text: string
  tone: PlanChapterTone
}

export const CHAPTER_STATE_VISUAL: Record<PlanChapterState, ChapterStateVisual> = {
  adopted: { symbol: '✓', text: '已采用', tone: 'cinnabar' },
  ready: { symbol: '●', text: '待采用', tone: 'success' },
  running: { symbol: '◐', text: '进行中', tone: 'indigo' },
  pending: { symbol: '○', text: '待写', tone: 'muted' },
  blocked: { symbol: '!', text: '卡点', tone: 'warning' },
  cancelled: { symbol: '×', text: '已取消', tone: 'muted' },
  outOfPlan: { symbol: '◇', text: '计划外章', tone: 'muted' },
  outOfRange: { symbol: '—', text: '不在本次范围', tone: 'muted' },
}

export function chapterStateVisual(state: PlanChapterState): ChapterStateVisual {
  return CHAPTER_STATE_VISUAL[state]
}

/** 任务章节执行状态 → 左栏状态（未知值按待写处理，不丢章） */
export function chapterStateFromStatus(status: string | null | undefined): PlanChapterState {
  switch (status) {
    case 'ADOPTED':
      return 'adopted'
    case 'READY':
      return 'ready'
    case 'RUNNING':
    case 'CHECKING_CONTINUITY':
    case 'RETRY_WAIT':
      return 'running'
    case 'NEEDS_ATTENTION':
      return 'blocked'
    case 'CANCELLED':
      return 'cancelled'
    case 'PENDING':
    default:
      return 'pending'
  }
}

export interface PlanSpineChapter {
  ordinal: number
  title: string
  state: PlanChapterState
  /** 任务内真实状态；范围外为 null，计划外章取任务行状态 */
  operationalState: PlanChapterState | null
  symbol: string
  text: string
  tone: PlanChapterTone
  selectable: boolean
  inRunRange: boolean
  ariaLabel: string
  planCard: BookChapterCard | null
  runChapter: BookRunChapter | null
}

export interface PlanSpineGroup {
  key: string
  title: string
  volumeNo: number | null
  rangeLabel: string
  note?: string
  /** 合成组：无卷平铺 / 范围外 / 计划外 / 未归属卷 */
  synthetic: boolean
  chapters: PlanSpineChapter[]
}

function rangeLabel(start: number, end: number): string {
  return start === end ? `第 ${start} 章` : `第 ${start}–${end} 章`
}

function planCardsOf(plan: BookPlanVo | null): BookChapterCard[] {
  return plan?.content?.chapters ?? []
}

function planTitle(card: BookChapterCard | null | undefined, ordinal: number): string {
  const title = card?.title?.trim()
  return title || `第 ${ordinal} 章`
}

function makeChapter(input: {
  ordinal: number
  title: string
  state: PlanChapterState
  operationalState: PlanChapterState | null
  selectable: boolean
  inRunRange: boolean
  planCard: BookChapterCard | null
  runChapter: BookRunChapter | null
}): PlanSpineChapter {
  const visual = chapterStateVisual(input.state)
  const fallback = `第 ${input.ordinal} 章`
  const titlePart = input.title && input.title !== fallback ? ` ${input.title}` : ''
  return {
    ...input,
    symbol: visual.symbol,
    text: visual.text,
    tone: visual.tone,
    ariaLabel: `第 ${input.ordinal} 章${titlePart}，${visual.text}`,
  }
}

function volumeTitle(goal: string | null | undefined, volumeNo: number): string {
  const first = goal?.split(/[。\n\r]/).map((part) => part.trim()).find(Boolean)
  return first || `第 ${volumeNo} 卷`
}

function planChapterFor(input: {
  ordinal: number
  planCard: BookChapterCard | null
  runChapter: BookRunChapter | null
  run: BookRunDetail | null
  range: { start: number; end: number } | null
}): PlanSpineChapter {
  const { ordinal, planCard, runChapter, run, range } = input
  const title = planTitle(planCard, ordinal)
  if (!run || !range) {
    return makeChapter({
      ordinal,
      title,
      state: 'pending',
      operationalState: 'pending',
      selectable: true,
      inRunRange: true,
      planCard,
      runChapter: null,
    })
  }
  const inRunRange = ordinal >= range.start && ordinal <= range.end
  if (!inRunRange) {
    return makeChapter({
      ordinal,
      title,
      state: 'outOfRange',
      operationalState: null,
      selectable: false,
      inRunRange: false,
      planCard,
      runChapter,
    })
  }
  if (!runChapter) {
    return makeChapter({
      ordinal,
      title,
      state: 'pending',
      operationalState: 'pending',
      selectable: true,
      inRunRange: true,
      planCard,
      runChapter: null,
    })
  }
  const state = chapterStateFromStatus(runChapter.status)
  return makeChapter({
    ordinal,
    title,
    state,
    operationalState: state,
    selectable: true,
    inRunRange: true,
    planCard,
    runChapter,
  })
}

function outOfPlanChapter(ordinal: number, runChapter: BookRunChapter, range: { start: number; end: number } | null): PlanSpineChapter {
  const state = chapterStateFromStatus(runChapter.status)
  return makeChapter({
    ordinal,
    title: `第 ${ordinal} 章`,
    state: 'outOfPlan',
    operationalState: state,
    selectable: true,
    inRunRange: !!range && ordinal >= range.start && ordinal <= range.end,
    planCard: null,
    runChapter,
  })
}

/**
 * 构造左栏卷章分组。
 * - 有卷概要：按卷分组，卷内覆盖计划章（含范围外章，灰显不可选）；
 * - 无卷概要：以任务范围合成一个平铺组；无任务时平铺全部计划章；
 * - 范围外计划章（无卷时）与计划外任务章单列末尾，绝不静默丢弃。
 */
export function buildPlanSpine(plan: BookPlanVo | null, run: BookRunDetail | null): PlanSpineGroup[] {
  const cards = planCardsOf(plan)
  const runChapters = run?.chapters ?? []
  const runMap = new Map<number, BookRunChapter>()
  for (const chapter of runChapters) {
    if (!runMap.has(chapter.ordinal)) runMap.set(chapter.ordinal, chapter)
  }
  const range = run ? { start: run.run.startOrdinal, end: run.run.endOrdinal } : null
  const planCount = cards.length
  const volumes = plan?.content?.volumes ?? []

  // 续写规划的章节卡列表长度可能小于全书章号，必须以规划起点映射到真实章序，并优先按 chapterKey 对齐。
  const contStart = plan?.continuation?.startOrdinal
  const volumeStarts = volumes
    .map((volume) => volume.startOrdinal)
    .filter((n): n is number => typeof n === 'number' && Number.isFinite(n) && n >= 1)
  const planStart = (typeof contStart === 'number' && Number.isFinite(contStart) && contStart >= 1)
    ? contStart
    : (volumeStarts.length ? Math.min(...volumeStarts) : 1)
  const planEnd = planCount > 0 ? planStart + planCount - 1 : 0

  const cardByOrdinal = new Map<number, BookChapterCard>()
  const cardByKey = new Map<string, BookChapterCard>()
  for (let i = 0; i < cards.length; i += 1) {
    const card = cards[i]
    cardByOrdinal.set(planStart + i, card)
    if (card.chapterKey) cardByKey.set(card.chapterKey, card)
  }

  const cardFor = (ordinal: number, runChapter: BookRunChapter | null): BookChapterCard | null =>
    (runChapter?.chapterKey ? cardByKey.get(runChapter.chapterKey) : undefined)
    ?? cardByOrdinal.get(ordinal)
    ?? null

  const covered = new Set<number>()

  const makePlanGroupChapter = (ordinal: number): PlanSpineChapter => {
    covered.add(ordinal)
    const runChapter = runMap.get(ordinal) ?? null
    return planChapterFor({
      ordinal,
      planCard: cardFor(ordinal, runChapter),
      runChapter,
      run,
      range,
    })
  }

  const groups: PlanSpineGroup[] = []

  if (volumes.length > 0) {
    for (let index = 0; index < volumes.length; index += 1) {
      const volume = volumes[index]
      const volumeNo = volume.volumeNo ?? index + 1
      const start = volume.startOrdinal ?? planStart
      const end = volume.endOrdinal ?? start
      const ordinals: number[] = []
      const lower = Math.max(planStart, start)
      const upper = planCount > 0 ? Math.min(end, planEnd) : end
      for (let ordinal = lower; ordinal <= upper; ordinal += 1) {
        if (!covered.has(ordinal)) ordinals.push(ordinal)
      }
      if (!ordinals.length) continue
      groups.push({
        key: `vol-${volume.volumeKey ?? volumeNo}`,
        title: volumeTitle(volume.goal, volumeNo),
        volumeNo,
        rangeLabel: rangeLabel(start, end),
        synthetic: false,
        chapters: ordinals.map(makePlanGroupChapter),
      })
    }
  }

  if (volumes.length === 0) {
    if (!run) {
      const ordinals = Array.from({ length: planCount }, (_, i) => planStart + i).filter((o) => !covered.has(o))
      if (ordinals.length) {
        groups.push({
          key: 'flat-plan',
          title: '未分卷',
          volumeNo: null,
          rangeLabel: rangeLabel(planStart, planEnd),
          note: '未分卷 · 平铺',
          synthetic: true,
          chapters: ordinals.map(makePlanGroupChapter),
        })
      }
    } else if (range) {
      const inRange: number[] = []
      const outOfRange: number[] = []
      for (let ordinal = planStart; ordinal <= planEnd; ordinal += 1) {
        if (ordinal >= range.start && ordinal <= range.end) inRange.push(ordinal)
        else outOfRange.push(ordinal)
      }
      if (inRange.length || outOfRange.length === 0) {
        groups.push({
          key: `flat-${range.start}-${range.end}`,
          title: '未分卷',
          volumeNo: null,
          rangeLabel: rangeLabel(range.start, range.end),
          note: '未分卷 · 平铺',
          synthetic: true,
          chapters: inRange.map(makePlanGroupChapter),
        })
      }
      if (outOfRange.length) {
        const offsets = outOfRange.map((ordinal) => {
          const runChapter = runMap.get(ordinal) ?? null
          return planChapterFor({
            ordinal,
            planCard: cardFor(ordinal, runChapter),
            runChapter,
            run,
            range,
          })
        })
        for (const ordinal of outOfRange) covered.add(ordinal)
        groups.push({
          key: 'out-of-range',
          title: '不在本次范围',
          volumeNo: null,
          rangeLabel: rangeLabel(outOfRange[0], outOfRange[outOfRange.length - 1]),
          note: '计划内 · 本次任务不覆盖',
          synthetic: true,
          chapters: offsets,
        })
      }
    }
  }

  // 有卷数据但卷区间未覆盖到的计划章：单列，不丢弃
  const uncovered: number[] = []
  for (let ordinal = planStart; ordinal <= planEnd; ordinal += 1) {
    if (!covered.has(ordinal)) uncovered.push(ordinal)
  }
  if (uncovered.length) {
    groups.push({
      key: 'uncovered',
      title: '未归属卷',
      volumeNo: null,
      rangeLabel: rangeLabel(uncovered[0], uncovered[uncovered.length - 1]),
      synthetic: true,
      chapters: uncovered.map(makePlanGroupChapter),
    })
  }

  // 任务有章、计划未覆盖：末尾单列「计划外章」
  const outOfPlan = runChapters
    .filter((chapter) => !covered.has(chapter.ordinal))
    .sort((a, b) => a.ordinal - b.ordinal)
  if (outOfPlan.length) {
    groups.push({
      key: 'out-of-plan',
      title: '计划外章',
      volumeNo: null,
      rangeLabel: rangeLabel(outOfPlan[0].ordinal, outOfPlan[outOfPlan.length - 1].ordinal),
      synthetic: true,
      chapters: outOfPlan.map((chapter) => outOfPlanChapter(chapter.ordinal, chapter, range)),
    })
  }

  return groups
}

function effectiveState(chapter: PlanSpineChapter): PlanChapterState {
  return chapter.operationalState ?? chapter.state
}

/**
 * 默认选中章优先级：
 * 卡点 → 待采用 → 进行中 → 第一个未完成（待写）→ 最后一章已采用。
 */
export function defaultSelectedOrdinal(groups: PlanSpineGroup[], run: BookRunDetail | null): number | null {
  const chapters = groups.flatMap((group) => group.chapters).filter((chapter) => chapter.selectable)
  if (!chapters.length) return null
  if (!run) return chapters[0].ordinal

  const ascending = [...chapters].sort((a, b) => a.ordinal - b.ordinal)
  for (const wanted of ['blocked', 'ready', 'running', 'pending'] as const) {
    const hit = ascending.find((chapter) => effectiveState(chapter) === wanted)
    if (hit) return hit.ordinal
  }
  const adopted = ascending.filter((chapter) => effectiveState(chapter) === 'adopted')
  if (adopted.length) return adopted[adopted.length - 1].ordinal
  return ascending[0]?.ordinal ?? null
}
