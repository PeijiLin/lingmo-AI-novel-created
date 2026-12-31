/**
 * 整书创作统一状态机（重构版）：
 * 合并 useBookPlan / useBookRun / useRunActivity / useRunChapters / useRunLifecycle
 * / useRunReviewVolumes / useBookDirector 七个 composable 为一个页面级 store，
 * 由 BookCreationView 创建并 provide，各面板 inject 共享，消除三份独立轮询与重复请求。
 *
 * 可靠性设计（修复「超时/卡住」缺陷）：
 * - 轮询：单一 setTimeout 链（setInterval 会在慢请求下堆叠并发）；单 tick 内
 *   任务详情 + 活动流并行拉取；失败指数退避（3s→30s 封顶），成功复位；
 *   标签页隐藏暂停轮询，恢复可见立即补拉一次。
 * - 全部请求走 http 层 15s 超时（utils/http.ts），幂等 GET 自动重试一次。
 * - 批量采用 / 待裁定扫描：候选详情并行拉取（原来逐章串行，12 章要 12 次往返）。
 */
import { computed, inject, onBeforeUnmount, provide, reactive, ref, watch, type InjectionKey } from 'vue'
import {
  adoptBookRun,
  adoptionConflicts,
  cancelBookRun,
  confirmBookPlan,
  createBookPlan,
  createBookReview,
  createBookRun,
  editBookPlan,
  extendBookPlan,
  getBookPlan,
  getBookReview,
  getBookRun,
  getCreationCapabilities,
  getRewriteImpact,
  getRunActivity,
  getRunChapterCandidate,
  isWholeBookUnavailable,
  listBookPlans,
  listBookRuns,
  listRunIssues,
  pauseBookRun,
  resumeBookRun,
  rebuildBookRun,
  listDirectorDecisions,
  listExecutionCards,
  refineBookVolume,
  resolveContinuityIssue,
  resolveContinuityIssues,
  respondAuthorRequest,
  resolvePlanProposal,
  retryRunChapter,
  type AdoptionSelection,
  type BookExecutionMode,
  type BookPlanContent,
  type BookPlanIntent,
  type BookPlanSummary,
  type BookPlanVo,
  type BookReviewIssue,
  type BookRunCandidate,
  type BookRunChapter,
  type BookRunDetail,
  type BookRunSummary,
  type BookVolumeReview,
  type CreationMode,
  type DirectorDecision,
  type ExecutionCard,
  type RunActivity,
  type RunActivityEvent,
} from '@/api/wholeBook'
import { scopedGetItem, scopedRemoveItem, scopedSetItem } from '@/utils/localScope'
import { buildPlanSpine, defaultSelectedOrdinal } from '@/utils/planProgress'
import { toast } from './useToast'
import { useWholeBookStream } from './useWholeBookStream'

/* ---------------- 展示常量与纯函数（原 runShared.ts，组件模板直接引用） ---------------- */

export const RUN_STATUS_LABEL: Record<string, string> = {
  QUEUED: '排队中', RUNNING: '生成中', WAITING_CONFIRMATION: '待确认', PAUSING: '暂停中',
  PAUSED: '已暂停', NEEDS_ATTENTION: '需处理', READY: '已完成', CANCELLED: '已取消',
}

export const RUN_WAITING_LABEL: Record<string, string> = {
  DECIDING: '导演决策中', WAITING_CHILD: '等待子任务', TRIAL: '待确认试写',
  AUTHOR_QUESTION: '等待作者答复', REWRITE_AUTHORIZATION: '等待重写授权',
  PLAN_CHANGE: '等待规划裁定', REVIEW_PENDING: '等待卷末审查', CONTINUITY: '等待连续性',
}

const STAGE_LABEL: Record<string, string> = { PLANNING: '规划', WRITING: '写作', CRITIC: '评审', POLISHING: '润色' }

export function stageLabel(stage?: string | null): string {
  return stage ? STAGE_LABEL[stage] ?? stage : '准备中'
}

/** 可采用章：候选就绪且连续性通过 */
export function adoptable(chapter: BookRunChapter): boolean {
  return chapter.status === 'READY' && chapter.continuityReady && !!chapter.candidateId
}

export function formatTime(at?: string | null): string {
  if (!at) return ''
  const date = new Date(at)
  return Number.isNaN(date.getTime()) ? '' : date.toLocaleTimeString('zh-CN', { hour12: false })
}

export function canonPages(event: RunActivityEvent): Array<{ id?: number; title?: string; version?: number }> {
  const pages = event.data?.pages
  return Array.isArray(pages) ? (pages as Array<{ id?: number; title?: string; version?: number }>) : []
}

export interface PendingCheck {
  chapterOrdinal: number
  chapterKey: string
  candidateId: number
  candidateRevision: number
  checkId: string
  kind?: string
  description?: string
  verdict?: string
  reason?: string | null
}

export interface BookAdoptionConflictItem {
  type: string
  ordinal?: number | null
  message: string
}

type PlanBusy = 'submitting' | 'saving' | 'confirming' | 'extending' | 'refining' | null
type RunBusy = 'creating' | 'pausing' | 'resuming' | 'cancelling' | 'adopting' | 'retrying' | 'pending' | 'rebuilding' | null

/* ---------------- localStorage 恢复键（工作台建书后写入，这里恢复） ---------------- */

function planStorageKey(bookId: number): string {
  return `lingmo:book-plan:${bookId}`
}

export function writeStoredPlanId(bookId: number, planId: number): void {
  if (typeof localStorage !== 'undefined') scopedSetItem(planStorageKey(bookId), String(planId))
}

export function clearStoredPlanId(bookId: number): void {
  if (typeof localStorage !== 'undefined') scopedRemoveItem(planStorageKey(bookId))
}

export function readStoredPlanId(bookId: number): number | null {
  if (typeof localStorage === 'undefined') return null
  const id = Number(scopedGetItem(planStorageKey(bookId)))
  return Number.isFinite(id) && id > 0 ? id : null
}

/* ---------------- 轮询参数与错误提示 ---------------- */

const POLL_MS = 3000
const STREAM_POLL_MS = 30000
const MAX_POLL_MS = 30000
const ACTIVE_RUN_STATUSES = new Set(['QUEUED', 'RUNNING', 'WAITING_CONFIRMATION', 'PAUSING', 'NEEDS_ATTENTION'])

export function notifyError(err: unknown, fallback = '操作失败'): void {
  if (err instanceof Error && err.message.includes('已变化') && !err.message.includes('续写前文')) {
    toast.warning('版本已变化', '内容已被更新，正在为你刷新最新状态')
    return
  }
  toast.error(fallback, err instanceof Error ? err.message : undefined)
}

type WholeBookEvent = (type: 'confirmed' | 'adopted', payload?: unknown) => void

/** store 类型：由 createStore 返回值推导（状态/派生/操作，见函数主体） */
export type WholeBookStore = ReturnType<typeof createStore>

const WHOLE_BOOK_KEY: InjectionKey<WholeBookStore> = Symbol('whole-book-store')

/** 创建独立 store 实例（provideWholeBook 内部使用；测试也可直接创建） */
export function createWholeBookStore(bookId: number): WholeBookStore {
  return createStore(bookId)
}

/** 页面级调用一次：创建唯一 store 并 provide */
export function provideWholeBook(bookId: number): WholeBookStore {
  const store = createStore(bookId)
  provide(WHOLE_BOOK_KEY, store)
  return store
}

/** 子面板调用：获取共享 store */
export function useWholeBook(): WholeBookStore {
  const store = inject(WHOLE_BOOK_KEY)
  if (!store) throw new Error('整书状态未初始化：缺少 provideWholeBook')
  return store
}

/* ================= store 实现 ================= */

function createStore(bookId: number) {
  /* ---- 基础状态 ---- */
  const unavailable = ref(false)
  const plan = ref<BookPlanVo | null>(null)
  const planLoading = ref(false)
  const planError = ref<string | null>(null)
  const planBusy = ref<PlanBusy>(null)
  const planVersions = ref<BookPlanSummary[]>([])
  const versionListLoading = ref(false)

  const run = ref<BookRunDetail | null>(null)
  const runLoading = ref(false)
  const runBusy = ref<RunBusy>(null)
  /** 任务所基于的旧版规划（run.planId !== plan.id 时按需拉取缓存，不覆盖 plan） */
  const runPlan = ref<BookPlanVo | null>(null)
  const runPlanLoading = ref(false)
  const selectedOrdinal = ref<number | null>(null)
  const selectionNotice = ref<string | null>(null)

  const activity = ref<RunActivity | null>(null)
  const activityError = ref(false)
  const activityTab = ref<'all' | 'chapter' | 'tools' | 'canon'>('all')
  const activityChapter = ref<number | null>(null)
  const reconnecting = ref(false)
  const dialogueRefreshTick = ref(0)
  let reloadChapterKey: string | null = null

  const review = ref<BookVolumeReview | null>(null)
  const reviewBusy = ref(false)
  const maxPerRun = ref(12)
  const autonomousEnabled = ref(true)

  const selectedOrdinals = ref<number[]>([])
  const openOrdinal = ref<number | null>(null)
  const candidate = ref<BookRunCandidate | null>(null)
  const candidateLoading = ref(false)
  const adjudicating = ref(false)
  const chapterActionError = ref<string | null>(null)
  let candidateRequestSeq = 0
  const conflicts = ref<BookAdoptionConflictItem[]>([])
  const pendingChecks = ref<PendingCheck[]>([])
  const scanning = ref(false)
  const scanned = ref(false)
  const batchBusy = ref(false)
  const confirmBatch = ref(false)
  const rewrite = reactive({
    chapterKey: '', ordinal: 0, candidateId: null as number | null, reason: '', laterCount: 0,
    evidence: [] as Array<{ ordinal: number; reason: string }>,
    conservative: true, loaded: false,
  })

  const decisions = ref<DirectorDecision[]>([])
  const directorBusy = ref(false)
  const directorActive = ref(false)
  const cards = ref<ExecutionCard[]>([])
  const cardsChapterKey = ref<string | null>(null)

  let eventSink: WholeBookEvent = () => {}

  /* ---- 派生 ---- */
  const draftPlan = computed(() => (plan.value?.status === 'DRAFT' ? plan.value : null))
  const confirmedPlan = computed(() => (plan.value?.status === 'CONFIRMED' ? plan.value : null))
  const generating = computed(() => plan.value?.status === 'GENERATING')
  const planStart = computed(() => plan.value?.continuation?.startOrdinal ?? 1)
  const planEnd = computed(() => planStart.value + (plan.value?.intent.chapterCount ?? 0) - 1)
  const runActions = computed(() => run.value?.run.actions ?? [])

  const progress = computed(() => {
    const fromActivity = activity.value?.progress
    if (fromActivity) return fromActivity
    const chapters = run.value?.chapters ?? []
    return {
      adopted: chapters.filter((c) => c.status === 'ADOPTED').length,
      ready: chapters.filter((c) => c.status === 'READY').length,
      running: chapters.filter((c) => c.status === 'RUNNING').length,
      pending: chapters.filter((c) => c.status === 'PENDING').length,
      total: chapters.length,
    }
  })
  const progressPercent = computed(() => {
    const total = progress.value.total || 0
    return total ? Math.round((progress.value.adopted / total) * 100) : 0
  })

  const currentLine = computed(() => {
    const current = activity.value?.current
    if (current?.waitingReason) return RUN_WAITING_LABEL[current.waitingReason] ?? current.waitingReason
    if (current?.chapterOrdinal) {
      const round = current.round ? ` · 第 ${current.round} 轮` : ''
      return `第 ${current.chapterOrdinal} 章 · ${stageLabel(current.stage)}${round}`
    }
    if (current?.runStatus) return RUN_STATUS_LABEL[current.runStatus] ?? current.runStatus
    if (run.value) return RUN_STATUS_LABEL[run.value.run.status] ?? run.value.run.status
    return '—'
  })
  const recentEvent = computed(() => activity.value?.events?.[0] ?? null)

  const filteredEvents = computed(() => {
    const events = activity.value?.events ?? []
    if (activityTab.value === 'tools') return events.filter((e) => e.kind === 'TOOL' || e.kind === 'DECISION')
    if (activityTab.value === 'canon') return events.filter((e) => e.kind === 'CANON' || e.kind === 'SETTLEMENT')
    if (activityTab.value === 'chapter') {
      const ordinal = activityChapter.value ?? activity.value?.current?.chapterOrdinal ?? null
      return ordinal == null ? [] : events.filter((e) => e.chapterOrdinal === ordinal)
    }
    return events
  })

  const knowledgeBaseHref = computed(() => `/knowledgeBase/${bookId}`)
  const planMatches = computed(() => !run.value || !plan.value || run.value.run.planId === plan.value.id)
  const spinePlan = computed<BookPlanVo | null>(() => {
    const current = run.value
    if (current && plan.value && current.run.planId !== plan.value.id) {
      return runPlan.value?.id === current.run.planId ? runPlan.value : null
    }
    return plan.value
  })
  const planSpine = computed(() => buildPlanSpine(spinePlan.value, run.value))
  const selectedChapter = computed(
    () => run.value?.chapters.find((chapter) => chapter.ordinal === selectedOrdinal.value) ?? null,
  )
  const awaitingTrial = computed(
    () => run.value?.run.status === 'WAITING_CONFIRMATION' && run.value.run.waitingReason === 'TRIAL',
  )
  const pendingRequest = computed(() => run.value?.pending?.authorRequest ?? null)
  const pendingProposal = computed(() => run.value?.pending?.planProposal ?? null)

  const firstAdoptableOrdinal = computed(() => {
    for (const chapter of run.value?.chapters ?? []) {
      if (chapter.status === 'ADOPTED') continue
      if (adoptable(chapter)) return chapter.ordinal
      break
    }
    return null
  })
  const blockingChapter = computed(() => {
    for (const chapter of run.value?.chapters ?? []) {
      if (chapter.status === 'ADOPTED') continue
      return chapter
    }
    return null
  })
  const adoptionBlocked = computed(
    () => blockingChapter.value != null && !adoptable(blockingChapter.value) && blockingChapter.value.status !== 'ADOPTED',
  )
  const selectionComplete = computed(
    () => selectedOrdinals.value.length > 0
      && selectedOrdinals.value.every((o, i) => o === selectedOrdinals.value[i])
      && selectedOrdinals.value[0] === firstAdoptableOrdinal.value,
  )

  const planVolumes = ref<NonNullable<BookPlanVo['content']>['volumes']>([])
  const planRangeEnd = ref<number | null>(null)
  const nextSegment = computed(() => {
    const current = run.value
    if (!current || current.run.status !== 'READY') return null
    if (!current.chapters.length || !current.chapters.every((c) => c.status === 'ADOPTED')) return null
    const end = planRangeEnd.value
    if (!end || end <= current.run.endOrdinal) return null
    const start = current.run.endOrdinal + 1
    return { start, end: Math.min(end, start + maxPerRun.value - 1) }
  })
  const planExhausted = computed(() => {
    const current = run.value
    if (!current || current.run.status !== 'READY') return false
    if (!current.chapters.length || !current.chapters.every((c) => c.status === 'ADOPTED')) return false
    return !!planRangeEnd.value && current.run.endOrdinal >= planRangeEnd.value
  })

  const reviewIssues = computed<BookReviewIssue[]>(() => {
    const report = review.value?.report
    return report ? [...(report.deterministicIssues ?? []), ...(report.modelIssues ?? [])] : []
  })
  const totalPendingContinuity = computed(() => {
    const counts = (run.value?.chapters ?? []).map((c) => c.pendingContinuityCount)
    return counts.some((n) => n != null)
      ? counts.reduce<number>((sum, n) => sum + (n ?? 0), 0)
      : pendingChecks.value.length
  })

  /* ---- 卷章选中与任务版规划缓存 ---- */

  const runPlanCache = new Map<string, BookPlanVo>()
  let runPlanFetch: { key: string; promise: Promise<void> } | null = null
  let runPlanEpoch = 0

  function runPlanKey(planId: number): string {
    return `${bookId}:${planId}`
  }

  function invalidateRunPlan(): void {
    runPlanEpoch += 1
    runPlanCache.clear()
    runPlanFetch = null
    runPlanLoading.value = false
    runPlan.value = null
  }

  function canSelectOrdinal(ordinal: number): boolean {
    return planSpine.value.some((group) => group.chapters.some((chapter) => chapter.ordinal === ordinal && chapter.selectable))
  }

  /** 保持当前选中章；不可选时回落默认优先级，并给出一次范围外定位提示 */
  function syncSelection(options: { fallbackNotice?: boolean } = {}): void {
    const current = selectedOrdinal.value
    if (current != null && canSelectOrdinal(current)) return
    const currentRun = run.value
    if (currentRun && plan.value && currentRun.run.planId !== plan.value.id
      && runPlan.value?.id !== currentRun.run.planId) return
    const fallback = defaultSelectedOrdinal(planSpine.value, currentRun)
    if (current != null && fallback != null && fallback !== current && currentRun && options.fallbackNotice !== false) {
      selectionNotice.value = `所选章不在本次任务范围，已定位到第 ${fallback} 章`
    }
    selectedOrdinal.value = fallback
  }

  function selectOrdinal(ordinal: number): boolean {
    if (!Number.isInteger(ordinal) || !canSelectOrdinal(ordinal)) return false
    selectedOrdinal.value = ordinal
    selectionNotice.value = null
    chapterActionError.value = null
    return true
  }

  function applyDeepLinkChapter(raw: unknown): boolean {
    const value = Array.isArray(raw) ? raw[0] : raw
    const text = typeof value === 'number' ? String(value) : typeof value === 'string' ? value.trim() : ''
    if (!/^\d+$/.test(text)) return false
    const ordinal = Number(text)
    if (!Number.isSafeInteger(ordinal) || ordinal < 1) return false
    return selectOrdinal(ordinal)
  }

  async function syncRunPlan(): Promise<void> {
    const currentRun = run.value
    if (!currentRun || !plan.value || currentRun.run.planId === plan.value.id) {
      runPlan.value = null
      return
    }
    const targetId = currentRun.run.planId
    if (runPlan.value?.id === targetId) return
    const key = runPlanKey(targetId)
    const cached = runPlanCache.get(key)
    if (cached) {
      runPlan.value = cached
      return
    }
    if (runPlanFetch?.key === key) {
      await runPlanFetch.promise
      return
    }
    const epoch = runPlanEpoch
    runPlanLoading.value = true
    const promise = (async () => {
      try {
        const fetched = await getBookPlan(bookId, targetId)
        if (epoch !== runPlanEpoch || fetched?.id !== targetId) return
        runPlanCache.set(key, fetched)
        const latest = run.value
        if (latest && plan.value && latest.run.planId !== plan.value.id && latest.run.planId === targetId) {
          runPlan.value = fetched
          syncSelection()
        }
      } catch {
        if (epoch === runPlanEpoch && run.value?.run.planId === targetId) runPlan.value = null
      } finally {
        if (runPlanFetch?.key === key) runPlanFetch = null
        if (epoch === runPlanEpoch) runPlanLoading.value = false
      }
    })()
    runPlanFetch = { key, promise }
    await promise
  }

  /* ---- 统一轮询：单链 setTimeout + 指数退避 + 页面隐藏暂停 ---- */

  let pollTimer: ReturnType<typeof setTimeout> | null = null
  let pollSeq = 0
  let failCount = 0

  function stopPolling() {
    if (pollTimer !== null) {
      clearTimeout(pollTimer)
      pollTimer = null
    }
  }

  function needsPoll(): boolean {
    if (typeof document !== 'undefined' && document.hidden) return false
    return plan.value?.status === 'GENERATING'
      || (!!run.value && ACTIVE_RUN_STATUSES.has(run.value.run.status))
  }

  function basePollMs(): number {
    return stream.connectionState.value === 'connected' && plan.value?.status !== 'GENERATING'
      ? STREAM_POLL_MS
      : POLL_MS
  }

  function schedulePoll(delayMs = basePollMs()) {
    stopPolling()
    if (!needsPoll()) {
      reconnecting.value = false
      return
    }
    pollTimer = setTimeout(() => {
      pollTimer = null
      void pollTick()
    }, delayMs)
  }

  async function refreshRunIssues(): Promise<void> {
    const id = run.value?.run.id
    if (id == null) return
    const list = await listRunIssues(bookId, id)
    if (run.value?.run.id === id) {
      pendingChecks.value = list
      scanned.value = true
    }
  }

  async function handleStreamRefresh(): Promise<void> {
    const key = reloadChapterKey
    reloadChapterKey = null
    await refreshRun()
    const target = key
      ? run.value?.chapters.find((c) => c.chapterKey === key && (c.ordinal === openOrdinal.value || c.ordinal === selectedOrdinal.value))
      : null
    if (target) await openChapter(target)
  }

  const STREAM_EVENT_THROTTLE_MS = 250
  function createBurstThrottle(fn: () => void) {
    let timer: ReturnType<typeof setTimeout> | null = null
    let trailing = false
    return {
      trigger() {
        if (timer !== null) { trailing = true; return }
        fn()
        timer = setTimeout(() => {
          timer = null
          if (trailing) { trailing = false; fn() }
        }, STREAM_EVENT_THROTTLE_MS)
      },
      clear() {
        if (timer !== null) { clearTimeout(timer); timer = null }
        trailing = false
      },
    }
  }
  const throttledRunRefresh = createBurstThrottle(() => { void refreshRun().catch(() => {}) })
  const throttledIssuesRefresh = createBurstThrottle(() => { void refreshRunIssues().catch(() => {}) })

  const stream = useWholeBookStream({
    bookId,
    onRefreshRun: () => { void handleStreamRefresh().catch(() => {}) },
    onConflict: () => {
      throttledIssuesRefresh.trigger()
      throttledRunRefresh.trigger()
    },
    onTodo: () => {
      dialogueRefreshTick.value += 1
      throttledRunRefresh.trigger()
    },
    onChapterDone: (ev) => {
      if (openOrdinal.value === ev.ordinal || selectedOrdinal.value === ev.ordinal) reloadChapterKey = ev.chapterKey
    },
  })

  function syncStreamForRun() {
    const current = run.value?.run
    if (current && ACTIVE_RUN_STATUSES.has(current.status)) stream.connect(current.id)
    else stream.disconnect(true)
  }

  watch(stream.connectionState, (next, prev) => {
    if (next !== prev && needsPoll()) schedulePoll(basePollMs())
  })

  /** 单个轮询节拍：生成中的规划 + 活跃任务详情/活动流合并到一个 tick 并行拉取 */
  async function pollTick() {
    if (!needsPoll()) {
      reconnecting.value = false
      return
    }
    const seq = ++pollSeq
    const jobs: Promise<boolean>[] = []

    if (plan.value?.status === 'GENERATING') {
      jobs.push(
        getBookPlan(bookId, plan.value.id)
          .then((next) => {
            if (seq === pollSeq) applyPlan(next, false)
            return true
          })
          .catch(() => false),
      )
    }

    const activeRun = run.value
    if (activeRun && ACTIVE_RUN_STATUSES.has(activeRun.run.status)) {
      const prevStatus = activeRun.run.status
      const prevVersion = activeRun.run.version
      jobs.push(
        Promise.all([
          getBookRun(bookId, activeRun.run.id),
          getRunActivity(bookId, activeRun.run.id, { limit: 80 }),
          directorActive.value ? loadDirector().catch(() => null) : Promise.resolve(null),
        ])
          .then(async ([detail, stream]) => {
            if (seq !== pollSeq) return true
            run.value = detail
            activity.value = stream
            activityError.value = false
            if (detail.run.version !== prevVersion || detail.run.status !== prevStatus) {
              void loadReview().catch(() => {})
            }
            await syncRunPlan()
            syncSelection()
            syncStreamForRun()
            return true
          })
          .catch(() => false),
      )
    }

    if (!jobs.length) {
      schedulePoll()
      return
    }
    const results = await Promise.all(jobs)
    if (results.some(Boolean)) {
      // 任一数据流成功即视为链路可用，重置退避
      failCount = 0
      reconnecting.value = false
    } else {
      failCount += 1
      reconnecting.value = true
    }
    schedulePoll(Math.min(basePollMs() * 2 ** failCount, MAX_POLL_MS))
  }

  function applyPlan(next: BookPlanVo, reschedule = true) {
    plan.value = next
    writeStoredPlanId(bookId, next.id)
    syncPlanVolumes()
    if (run.value) {
      void syncRunPlan().then(() => syncSelection())
    } else if (reschedule) {
      syncSelection()
    }
    if (reschedule) schedulePoll()
    if (!needsPoll()) stopPolling()
  }

  function syncPlanVolumes() {
    planVolumes.value = plan.value?.content?.volumes ?? null
    const start = plan.value?.continuation?.startOrdinal
    const count = plan.value?.intent?.chapterCount
    const lastVolumeEnd = (planVolumes.value ?? [])
      .map((v) => v.endOrdinal ?? 0)
      .reduce((max, v) => Math.max(max, v), 0)
    planRangeEnd.value = start && count ? start + count - 1 : lastVolumeEnd || null
  }

  async function loadReview(): Promise<void> {
    const runId = run.value?.run.id
    if (runId == null) return
    try {
      review.value = await getBookReview(bookId, runId)
    } catch {
      review.value = null
    }
  }

  /* ---- 初始化：并行恢复规划 + 任务 + 能力上限 ---- */

  async function restorePlan(): Promise<boolean> {
    const stored = readStoredPlanId(bookId)
    if (stored != null) {
      try {
        applyPlan(await getBookPlan(bookId, stored), false)
        return true
      } catch {
        clearStoredPlanId(bookId)
        plan.value = null
      }
    }
    const summaries = await listBookPlans(bookId, 20)
    const target = summaries.find((s) => s.status === 'CONFIRMED')
      ?? summaries.find((s) => s.status === 'DRAFT' || s.status === 'GENERATING')
    if (!target) return false
    applyPlan(await getBookPlan(bookId, target.id), false)
    return true
  }

  async function restoreRun(): Promise<boolean> {
    const summaries = await listBookRuns(bookId, 10)
    const target = summaries.find((s) => s.status !== 'CANCELLED') ?? summaries[0]
    if (!target) return false
    const [detail, stream] = await Promise.all([
      getBookRun(bookId, target.id),
      getRunActivity(bookId, target.id, { limit: 80 }),
    ])
    run.value = detail
    activity.value = stream
    return true
  }

  async function loadCapabilities() {
    try {
      const cap = await getCreationCapabilities(bookId)
      if (cap?.maxChaptersPerRun) maxPerRun.value = cap.maxChaptersPerRun
      if (typeof cap?.autonomousEnabled === 'boolean') autonomousEnabled.value = cap.autonomousEnabled
    } catch { /* 保持默认 12 / 自主开关维持原值 */ }
  }

  async function init() {
    planLoading.value = true
    runLoading.value = true
    planError.value = null
    try {
      const [planResult, runResult] = await Promise.allSettled([restorePlan(), restoreRun()])
      const planFailed = planResult.status === 'rejected' ? planResult.reason : null
      const runFailed = runResult.status === 'rejected' ? runResult.reason : null

      // 功能开关关闭（40400）：规划/任务两个控制器都未装配，任一返回 40400 即整体不可用
      if ((planFailed != null && isWholeBookUnavailable(planFailed))
        || (runFailed != null && isWholeBookUnavailable(runFailed))) {
        unavailable.value = true
        return
      }
      if (planFailed) {
        planError.value = planFailed instanceof Error ? planFailed.message : '请稍后重试'
      }
      if (runFailed) {
        toast.warning('整书任务加载失败', runFailed instanceof Error ? runFailed.message : undefined)
      }
      await syncRunPlan()
      syncSelection()
    } finally {
      planLoading.value = false
      runLoading.value = false
      if (run.value?.run.id != null) void loadReview().catch(() => {})
      void loadCapabilities()
      syncStreamForRun()
      schedulePoll()
    }
  }

  /* ---- 规划操作 ---- */

  async function generatePlan(intent: BookPlanIntent, sourcePlanId?: number | null): Promise<void> {
    planBusy.value = 'submitting'
    try {
      const next = await createBookPlan(bookId, { intent, sourcePlanId: sourcePlanId ?? null })
      applyPlan(next)
    } catch (err) {
      if (isWholeBookUnavailable(err)) {
        unavailable.value = true
        return
      }
      notifyError(err, '整书规划发起失败')
      throw err
    } finally {
      planBusy.value = null
    }
  }

  async function saveDraft(content: BookPlanContent): Promise<void> {
    if (!plan.value) throw new Error('尚未创建规划')
    planBusy.value = 'saving'
    try {
      applyPlan(await editBookPlan(bookId, plan.value.id, plan.value.version, content))
    } catch (err) {
      notifyError(err, '保存规划失败'); throw err
    } finally {
      planBusy.value = null
    }
  }

  async function confirmPlan(content: BookPlanContent): Promise<void> {
    if (!plan.value) throw new Error('尚未创建规划')
    // 有未保存修改时先落库（服务端按最新草稿确认），保存失败则中断不确认
    await saveDraft(content)
    planBusy.value = 'confirming'
    try {
      const next = await confirmBookPlan(bookId, plan.value.id, plan.value.version)
      applyPlan(next)
      toast.success('整书规划已确认', '可在下方启动整书任务')
      eventSink('confirmed', next)
    } catch (err) {
      notifyError(err, '确认规划失败'); throw err
    } finally {
      planBusy.value = null
    }
  }

  async function extendPlan(additionalChapters: number, targetChapterWords: number): Promise<void> {
    if (!plan.value) return
    planBusy.value = 'extending'
    try {
      const next = await extendBookPlan(bookId, plan.value.id, {
        expectedVersion: plan.value.version,
        additionalChapters,
        targetChapterWords,
      })
      applyPlan(next)
    } catch (err) {
      notifyError(err, '扩展规划失败')
    } finally {
      planBusy.value = null
    }
  }

  async function refineVolume(volumeKey: string): Promise<void> {
    if (!plan.value) return
    planBusy.value = 'refining'
    try {
      applyPlan(await refineBookVolume(bookId, plan.value.id, volumeKey))
    } catch (err) {
      notifyError(err, '卷细化失败')
    } finally {
      planBusy.value = null
    }
  }

  async function loadPlanVersions(): Promise<void> {
    versionListLoading.value = true
    try {
      planVersions.value = await listBookPlans(bookId, 20)
    } finally {
      versionListLoading.value = false
    }
  }

  async function switchPlanVersion(planId: number): Promise<void> {
    if (plan.value?.id === planId) return
    try {
      applyPlan(await getBookPlan(bookId, planId))
    } catch (err) {
      notifyError(err, '切换规划版本失败')
    }
  }

  /* ---- 任务操作 ---- */

  async function refreshRun(runId?: number): Promise<void> {
    const id = runId ?? run.value?.run.id
    if (id == null) return
    const previousId = run.value?.run.id
    const [detail, stream] = await Promise.all([
      getBookRun(bookId, id),
      getRunActivity(bookId, id, { limit: 80 }).catch(() => null),
    ])
    if (previousId != null && previousId !== detail.run.id) {
      invalidateRunPlan()
      selectedOrdinal.value = null
      selectionNotice.value = null
    }
    run.value = detail
    if (stream) activity.value = stream
    await syncRunPlan()
    syncSelection()
    syncStreamForRun()
    schedulePoll()
  }

  async function createRun(payload: {
    trialEnabled: boolean
    executionMode: BookExecutionMode
    mode: CreationMode
    endOrdinal?: number
    sourceRunId?: number
    idempotencyKey?: string
  }): Promise<void> {
    const basePlanId = confirmedPlan.value?.id ?? run.value?.run.planId
    if (basePlanId == null) return
    runBusy.value = 'creating'
    try {
      const summary: BookRunSummary = await createBookRun(bookId, {
        planId: basePlanId,
        expectedPlanVersion: confirmedPlan.value?.version ?? run.value?.run.planVersion,
        executionMode: payload.executionMode,
        mode: payload.mode,
        trialEnabled: payload.trialEnabled,
        idempotencyKey: payload.idempotencyKey ?? `web-run-${basePlanId}-${Date.now()}`,
        ...(payload.endOrdinal != null ? { endOrdinal: payload.endOrdinal } : {}),
        ...(payload.sourceRunId != null && run.value
          ? { sourceRunId: payload.sourceRunId, expectedSourceVersion: run.value.run.version }
          : {}),
      })
      invalidateRunPlan()
      selectedOrdinal.value = null
      selectionNotice.value = null
      await refreshRun(summary.id)
      toast.success('整书任务已启动', payload.trialEnabled ? '先试写第一章，完成后需要你确认' : '开始连续生成')
    } catch (err) {
      notifyError(err, '任务启动失败')
    } finally {
      runBusy.value = null
    }
  }

  /**
   * 前缀过期后基于最新正文重建任务：取消旧任务、按当前正文重建续写基线与确认版规划，
   * 并从首个未写章新建任务；已采用正文保留，旧候选作废。成功返回 true。
   */
  async function rebuildRun(): Promise<boolean> {
    const current = run.value
    if (!current) return false
    runBusy.value = 'rebuilding'
    try {
      const summary = await rebuildBookRun(bookId, current.run.id, current.run.version)
      invalidateRunPlan()
      selectedOrdinal.value = null
      selectionNotice.value = null
      conflicts.value = []
      chapterActionError.value = null
      await refreshRun(summary.id)
      toast.success('已基于最新正文重建任务', '续写基线已按当前正文更新，将从首个未写章重新生成')
      return true
    } catch (err) {
      notifyError(err, '重建任务失败')
      return false
    } finally {
      runBusy.value = null
    }
  }

  async function pauseRun(): Promise<void> {
    if (!run.value) return
    runBusy.value = 'pausing'
    try {
      await pauseBookRun(bookId, run.value.run.id, run.value.run.version)
      await refreshRun()
      toast.success('已请求暂停', '当前章节写完即停')
    } catch (err) {
      notifyError(err, '暂停失败')
    } finally {
      runBusy.value = null
    }
  }

  async function resumeRun(endOrdinal?: number): Promise<void> {
    if (!run.value) return
    runBusy.value = 'resuming'
    try {
      await resumeBookRun(bookId, run.value.run.id, run.value.run.version, endOrdinal)
      await refreshRun()
    } catch (err) {
      notifyError(err, '继续任务失败')
    } finally {
      runBusy.value = null
    }
  }

  async function cancelRun(): Promise<void> {
    if (!run.value) return
    runBusy.value = 'cancelling'
    try {
      await cancelBookRun(bookId, run.value.run.id, run.value.run.version)
      await refreshRun()
      toast.warning('任务已取消', '未交付章节作废，已采用正文保留')
    } catch (err) {
      notifyError(err, '取消失败')
    } finally {
      runBusy.value = null
    }
  }

  /** 基于当前确认规划重启（取消终结态后的出口，规划已派生时按新版） */
  async function restartRun(executionMode: BookExecutionMode): Promise<void> {
    if (!run.value) return
    await createRun({
      trialEnabled: true,
      executionMode,
      mode: (run.value.run.policy?.mode as CreationMode | undefined) ?? 'STANDARD',
    })
  }

  /** 章末切换模式：创建后继任务复用已采用前缀（幂等键防双击重复派生） */
  async function switchRunMode(mode: BookExecutionMode): Promise<void> {
    const current = run.value?.run
    if (!current) return
    await createRun({
      trialEnabled: false,
      executionMode: mode,
      mode: (current.policy?.mode as CreationMode | undefined) ?? 'STANDARD',
      sourceRunId: current.id,
      idempotencyKey: `mode-switch-${current.id}-${mode}`,
    })
  }

  async function startNextSegment(): Promise<void> {
    const segment = nextSegment.value
    const current = run.value?.run
    if (!segment || !current) return
    await createRun({
      trialEnabled: true,
      executionMode: (current.policy?.executionMode as BookExecutionMode | undefined) ?? 'WORKFLOW',
      mode: (current.policy?.mode as CreationMode | undefined) ?? 'STANDARD',
      endOrdinal: segment.end,
    })
  }

  async function createReview(): Promise<void> {
    const runId = run.value?.run.id
    if (runId == null) return
    reviewBusy.value = true
    try {
      review.value = await createBookReview(bookId, runId)
    } catch (err) {
      notifyError(err, '卷末审查发起失败')
    } finally {
      reviewBusy.value = false
    }
  }

  /* ---- 章节交互（采用并行化：原来 12 章串行 12 次往返） ---- */

  function toggleSelect(ordinal: number) {
    const first = firstAdoptableOrdinal.value
    if (first == null || ordinal < first) return
    if (selectedOrdinals.value.includes(ordinal)) {
      selectedOrdinals.value = selectedOrdinals.value.filter((o) => o < ordinal)
      return
    }
    const chapters = run.value?.chapters ?? []
    const additions = chapters
      .filter((c) => adoptable(c) && c.ordinal >= first && c.ordinal <= ordinal)
      .map((c) => c.ordinal)
    const merged = [...new Set([...selectedOrdinals.value, ...additions])].sort((a, b) => a - b)
    if (merged.length > 12) {
      selectedOrdinals.value = merged.slice(0, 12)
      toast.warning('单次最多采用 12 章', '已选中前 12 章，其余章节可下一批采用')
      return
    }
    selectedOrdinals.value = merged
  }

  function selectAllAdoptable() {
    const first = firstAdoptableOrdinal.value
    if (first == null) return
    selectedOrdinals.value = (run.value?.chapters ?? []).filter((c) => adoptable(c)).map((c) => c.ordinal).slice(0, 12)
  }

  async function adoptChapters(chapters: BookRunChapter[]): Promise<void> {
    const current = run.value
    if (!current || !chapters.length) return
    conflicts.value = []
    chapterActionError.value = null
    runBusy.value = 'adopting'
    try {
      // 并行拉取各章候选的占位章绑定信息（draftId / expectedContentRevision 必须成对）
      const candidates = await Promise.all(
        chapters.map((c) => getRunChapterCandidate(bookId, current.run.id, c.chapterKey)),
      )
      const selections: AdoptionSelection[] = chapters.map((chapter, i) => ({
        chapterKey: chapter.chapterKey,
        candidateId: chapter.candidateId!,
        candidateRevision: chapter.attempt,
        draftId: candidates[i]?.draftId ?? null,
        expectedContentRevision: candidates[i]?.expectedContentRevision ?? null,
      }))
      const result = await adoptBookRun(bookId, current.run.id, current.run.version, selections)
      toast.success(`已采用 ${result.chapters.length} 章`, '摘要/状态/RAG/Wiki 将在后台自动推进')
      eventSink('adopted', result.chapters.map((c) => c.ordinal))
      await refreshRun()
    } catch (err) {
      const list = adoptionConflicts(err)
      if (list?.length) {
        conflicts.value = list
        await refreshRun().catch(() => {})
      } else {
        // 过期快照失败先刷新对齐；目标章仍可采用才保留内联错误
        await refreshRun().catch(() => {})
        if (chapters.some((c) => run.value?.chapters.some((n) => n.chapterKey === c.chapterKey && adoptable(n)))) {
          chapterActionError.value = err instanceof Error ? err.message : '采用失败'
          notifyError(err, '采用失败')
        }
      }
    } finally {
      runBusy.value = null
    }
  }

  async function adoptSelected(): Promise<void> {
    const chapters = (run.value?.chapters ?? []).filter((c) => selectedOrdinals.value.includes(c.ordinal))
    await adoptChapters(chapters)
    if (!chapterActionError.value && !conflicts.value.length) selectedOrdinals.value = []
  }

  async function adoptChapter(chapter: BookRunChapter): Promise<void> {
    await adoptChapters([chapter])
  }

  async function openChapter(chapter: BookRunChapter): Promise<void> {
    const current = run.value
    if (!current) return
    const previousId = candidate.value?.id
    openOrdinal.value = chapter.ordinal
    if (chapter.candidateId != null && previousId === chapter.candidateId && candidateLoading.value) return
    if (chapter.candidateId != null && candidate.value?.id === chapter.candidateId && !candidateLoading.value) return
    chapterActionError.value = null
    candidate.value = null
    if (chapter.candidateId == null) return
    const seq = ++candidateRequestSeq
    candidateLoading.value = true
    try {
      const loaded = await getRunChapterCandidate(bookId, current.run.id, chapter.chapterKey)
      if (seq === candidateRequestSeq && openOrdinal.value === chapter.ordinal) candidate.value = loaded
    } catch (err) {
      if (seq === candidateRequestSeq) chapterActionError.value = err instanceof Error ? err.message : '候选正文加载失败'
      notifyError(err, '候选正文加载失败')
    } finally {
      if (seq === candidateRequestSeq) candidateLoading.value = false
    }
  }

  async function adjudicateCheck(checkId?: string): Promise<void> {
    const current = run.value
    if (!current || !candidate.value || !checkId || openOrdinal.value == null) return
    const chapter = current.chapters.find((c) => c.ordinal === openOrdinal.value)
    if (!chapter) return
    adjudicating.value = true
    try {
      await resolveContinuityIssue(bookId, current.run.id, chapter.chapterKey, checkId, {
        expectedVersion: current.run.version,
        candidateId: candidate.value.id,
        candidateRevision: candidate.value.revision,
        reason: '作者核对正文：该判定为误报，约束实际未违反',
      })
      pendingChecks.value = pendingChecks.value.filter(
        (item) => !(item.chapterKey === chapter.chapterKey && item.checkId === checkId),
      )
      if (!pendingChecks.value.length) confirmBatch.value = false
      await refreshRun()
      candidate.value = await getRunChapterCandidate(bookId, current.run.id, chapter.chapterKey)
    } catch (err) {
      notifyError(err, '裁定失败')
    } finally {
      adjudicating.value = false
    }
  }

  async function scanIssues(): Promise<void> {
    const current = run.value
    if (!current) return
    scanning.value = true
    confirmBatch.value = false
    try {
      pendingChecks.value = await listRunIssues(bookId, current.run.id)
      scanned.value = true
    } finally {
      scanning.value = false
    }
  }

  async function adjudicateAll(): Promise<void> {
    const current = run.value
    if (!current || !pendingChecks.value.length) return
    if (!confirmBatch.value) {
      confirmBatch.value = true
      return
    }
    batchBusy.value = true
    try {
      await resolveContinuityIssues(bookId, current.run.id, {
        expectedVersion: current.run.version,
        items: pendingChecks.value.map((check) => ({
          chapterKey: check.chapterKey,
          issueId: check.checkId,
          candidateId: check.candidateId,
          candidateRevision: check.candidateRevision,
          reason: '作者汇总核对：该判定为误报，约束实际未违反',
        })),
      })
      pendingChecks.value = []
      confirmBatch.value = false
      await refreshRun()
    } catch (err) {
      notifyError(err, '批量裁定失败')
    } finally {
      batchBusy.value = false
    }
  }

  async function openRewrite(chapter: BookRunChapter, initialReason?: string): Promise<void> {
    const current = run.value
    if (!current) return
    rewrite.chapterKey = chapter.chapterKey
    rewrite.ordinal = chapter.ordinal
    rewrite.candidateId = chapter.candidateId ?? null
    rewrite.reason = initialReason?.trim() ?? ''
    rewrite.laterCount = 0
    rewrite.evidence = []
    rewrite.conservative = true
    rewrite.loaded = false
    chapterActionError.value = null
    try {
      const impact = await getRewriteImpact(bookId, current.run.id, chapter.chapterKey)
      rewrite.laterCount = impact.laterCandidates.length
      rewrite.evidence = impact.evidence ?? []
      rewrite.conservative = impact.conservative ?? true
    } catch (err) {
      chapterActionError.value = err instanceof Error ? err.message : '重写影响评估失败'
      notifyError(err, '重写影响评估失败')
      rewrite.chapterKey = ''
      return
    }
    rewrite.loaded = true
  }

  async function retryChapter(
    chapterKey: string,
    request: { mode: 'EXTRACTION' | 'STEP' | 'REWRITE'; reason?: string; candidateId?: number | null; confirmImpact?: boolean },
  ): Promise<void> {
    const current = run.value
    if (!current) return
    chapterActionError.value = null
    runBusy.value = 'retrying'
    try {
      await retryRunChapter(bookId, current.run.id, chapterKey, { ...request, expectedVersion: current.run.version })
      await refreshRun()
    } catch (err) {
      chapterActionError.value = err instanceof Error ? err.message : '重试失败'
      notifyError(err, '重试失败')
    } finally {
      runBusy.value = null
    }
  }

  async function confirmRewrite(): Promise<void> {
    const reason = rewrite.reason.trim() || '作者不满意本稿，要求换版重写'
    // 服务端定向重写必须携带当前候选稿 ID；优先取 run 最新快照，弹窗打开后轮询可能刷新了候选
    const chapter = run.value?.chapters.find((c) => c.chapterKey === rewrite.chapterKey)
    const candidateId = chapter?.candidateId ?? rewrite.candidateId
    await retryChapter(rewrite.chapterKey, { mode: 'REWRITE', reason, candidateId, confirmImpact: true })
    if (!chapterActionError.value) {
      rewrite.chapterKey = ''
      selectedOrdinals.value = []
    }
  }

  function cancelRewrite() {
    rewrite.chapterKey = ''
  }

  async function retryStep(chapter: BookRunChapter): Promise<void> {
    await retryChapter(chapter.chapterKey, { mode: 'STEP' })
  }

  async function retryExtraction(chapter: BookRunChapter): Promise<void> {
    await retryChapter(chapter.chapterKey, { mode: 'EXTRACTION', candidateId: chapter.candidateId ?? null })
  }

  /* ---- 卡点答复与导演 ---- */

  /** 提交失败（含版本冲突）后立即对齐服务端状态，不只等 3 秒轮询；刷新失败不覆盖原始失败提示。 */
  async function refreshAfterSubmitFailure(): Promise<void> {
    try {
      await refreshRun()
      if (directorActive.value) await loadDirector().catch(() => {})
    } catch {
      /* 已提示提交失败，轮询会再次对齐 */
    }
  }

  async function answerRequest(text: string | null, optionId?: string | null): Promise<boolean> {
    const current = run.value
    const request = pendingRequest.value
    if (!current || !request) return false
    runBusy.value = 'pending'
    try {
      await respondAuthorRequest(bookId, current.run.id, request.requestId, {
        expectedVersion: request.version,
        replyType: 'ANSWER',
        text: text ?? null,
        candidateId: request.candidateId ?? null,
        optionId: optionId ?? null,
      })
      toast.success('答复已提交', '导演将在下一回合采纳')
      await refreshRun()
      if (directorActive.value) await loadDirector().catch(() => {})
      return true
    } catch (err) {
      notifyError(err, '答复提交失败')
      await refreshAfterSubmitFailure()
      return false
    } finally {
      runBusy.value = null
    }
  }

  async function decideRequest(replyType: 'APPROVE' | 'REJECT', note?: string | null): Promise<boolean> {
    const current = run.value
    const request = pendingRequest.value
    if (!current || !request) return false
    runBusy.value = 'pending'
    try {
      await respondAuthorRequest(bookId, current.run.id, request.requestId, {
        expectedVersion: request.version,
        replyType,
        text: note ?? null,
        candidateId: request.candidateId ?? null,
      })
      toast.success(replyType === 'APPROVE' ? '已同意重写' : '已拒绝重写')
      await refreshRun()
      if (directorActive.value) await loadDirector().catch(() => {})
      return true
    } catch (err) {
      notifyError(err, '处理失败')
      await refreshAfterSubmitFailure()
      return false
    } finally {
      runBusy.value = null
    }
  }

  async function resolveProposal(accept: boolean, note?: string | null): Promise<boolean> {
    const current = run.value
    const proposal = pendingProposal.value
    if (!current || !proposal) return false
    runBusy.value = 'pending'
    try {
      await resolvePlanProposal(bookId, current.run.id, proposal.proposalId, {
        expectedVersion: proposal.version,
        accept,
        note: note ?? null,
      })
      toast.success(accept ? '提案已接受' : '提案已拒绝', accept ? '将派生新确认版并创建后继任务' : '保持原规划继续')
      await refreshRun()
      if (directorActive.value) await loadDirector().catch(() => {})
      return true
    } catch (err) {
      notifyError(err, '提案裁定失败')
      await refreshAfterSubmitFailure()
      return false
    } finally {
      runBusy.value = null
    }
  }

  function setDirectorActive(active: boolean) {
    directorActive.value = active
    if (active) void loadDirector().catch(() => {})
  }

  async function loadDirector(): Promise<void> {
    const runId = run.value?.run.id
    if (runId == null) return
    decisions.value = await listDirectorDecisions(bookId, runId, 50)
  }

  async function loadCards(chapterKey: string): Promise<void> {
    const runId = run.value?.run.id
    if (runId == null) return
    cardsChapterKey.value = chapterKey
    cards.value = await listExecutionCards(bookId, runId, chapterKey)
  }

  function focusChapterActivity(chapter: BookRunChapter) {
    activityChapter.value = chapter.ordinal
    activityTab.value = 'chapter'
    document.querySelector('[data-run-activity]')?.scrollIntoView?.({ behavior: 'smooth', block: 'start' })
  }

  /* ---- 可见性：标签页隐藏暂停轮询，回到前台立即补拉 ---- */

  function onVisibilityChange() {
    if (document.hidden) {
      stopPolling()
    } else if (needsPoll()) {
      failCount = 0
      reconnecting.value = false
      void pollTick()
    } else if (run.value) void refreshRun().catch(() => {}) // 非轮询态回前台补拉对齐
  }

  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', onVisibilityChange)
  }

  onBeforeUnmount(() => {
    stopPolling()
    throttledRunRefresh.clear()
    throttledIssuesRefresh.clear()
    stream.disconnect(true)
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', onVisibilityChange)
    }
  })

  return {
    bookId, unavailable, plan, planLoading, planError, planBusy, planVersions, versionListLoading,
    run, runLoading, runBusy, runActions, runPlan, runPlanLoading,
    activity, activityError, activityTab, activityChapter, reconnecting,
    streamState: stream.connectionState, liveDrafts: stream.liveDrafts, dialogueRefreshTick, totalPendingContinuity,
    review, reviewBusy, maxPerRun, autonomousEnabled,
    selectedOrdinals, openOrdinal, candidate, candidateLoading, chapterActionError, adjudicating,
    conflicts, pendingChecks, scanning, scanned, batchBusy, confirmBatch, rewrite,
    decisions, directorBusy, cards, cardsChapterKey,
    bindEvents: (sink: WholeBookEvent) => { eventSink = sink },
    draftPlan, confirmedPlan, generating, planStart, planEnd, progress, progressPercent,
    currentLine, recentEvent, filteredEvents, knowledgeBaseHref, planMatches, spinePlan, planSpine,
    selectedOrdinal, selectedChapter, selectionNotice, awaitingTrial, pendingRequest, pendingProposal,
    firstAdoptableOrdinal, blockingChapter, adoptionBlocked, selectionComplete, planVolumes,
    nextSegment, planExhausted, reviewIssues,
    init, syncRunPlan, invalidateRunPlan, syncSelection, selectOrdinal, applyDeepLinkChapter,
    generatePlan, saveDraft, confirmPlan, extendPlan, refineVolume, loadPlanVersions, switchPlanVersion,
    createRun, refreshRun, pauseRun, resumeRun, cancelRun, restartRun, switchRunMode, startNextSegment, createReview, rebuildRun,
    toggleSelect, selectAllAdoptable, adoptSelected, adoptChapter, openChapter, adjudicateCheck,
    scanIssues, adjudicateAll, openRewrite, confirmRewrite, cancelRewrite, retryStep, retryExtraction,
    answerRequest, decideRequest, resolveProposal, setDirectorActive, loadDirector, loadCards, focusChapterActivity,
  }
}
