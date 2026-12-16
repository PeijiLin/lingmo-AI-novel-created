<script setup lang="ts">
/**
 * 整书任务面板（M13 · runs 接口前端接入）
 *
 * 职责：从确认规划创建任务 → 试写确认/暂停/继续/取消 → 章节进度轮询 → 候选正文审阅
 * → 连续范围批量采用 → 失败章重试（提取/重跑/带反馈换版重写 + 影响确认）。
 * 与 WholeBookPanel（规划职责）分离：本组件挂在其 CONFIRMED 分支下方。
 *
 * 本文件只保留数据流与事件编排；展示拆在 components/creation/Run*.vue。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { Button, Textarea } from '@/components/ui'
import { useBookRun } from '@/composables/useBookRun'
import {
  adoptionConflicts,
  createBookReview,
  getBookPlan,
  getRunActivity,
  respondAuthorRequest,
  resolveContinuityIssue,
  resolveContinuityIssues,
  resolvePlanProposal,
  getBookReview,
  getRewriteImpact,
  getRunChapterCandidate,
  getCreationCapabilities,
  type AdoptionSelection,
  type AuthorRequest,
  type BookExecutionMode,
  type BookVolumeSummary,
  type BookRunCandidate,
  type BookRunChapter,
  type BookVolumeReview,
  type CreationMode,
  type PlanProposal,
  type RunActivity,
  type RunActivityEvent,
} from '@/api/wholeBook'
import RunActivityFeed from '@/components/creation/RunActivityFeed.vue'
import RunChapterList from '@/components/creation/RunChapterList.vue'
import RunModeDialog from '@/components/creation/RunModeDialog.vue'
import RunProgressCard from '@/components/creation/RunProgressCard.vue'
import RunStartForm from '@/components/creation/RunStartForm.vue'
import RunVolumeReview from '@/components/creation/RunVolumeReview.vue'
import {
  adoptable,
  RUN_STATUS_LABEL,
  RUN_WAITING_LABEL,
  stageLabel,
  type BookAdoptionConflictItem,
  type PendingCheck,
} from '@/components/creation/runShared'

const props = defineProps<{
  bookId: number
  /** 确认版规划：任务创建的依据；planId 不一致说明规划已派生，任务仍可展示但不可创建 */
  confirmedPlanId?: number | null
  confirmedPlanVersion?: number | null
}>()

const emit = defineEmits<{
  (e: 'adopted', ordinals: number[]): void
  (e: 'error', err: unknown): void
  /** 规划已写完：请求父面板打开扩展规划 */
  (e: 'extend-plan'): void
}>()

const { run, loading, creating, busy, adopting, retrying, restore, create, pause, resume, cancel, adopt, retry } =
  useBookRun(props.bookId)

onMounted(async () => {
  try {
    await restore()
  } catch (err) {
    emit('error', err)
  }
  void loadReview()
  void loadVolumes()
  void loadCapabilities()
})

/* ---------------- 无任务：创建表单 ---------------- */

async function handleCreate(payload: { trialEnabled: boolean; executionMode: BookExecutionMode; mode: CreationMode }) {
  if (!props.confirmedPlanId) return
  try {
    await create(props.confirmedPlanId, {
      planVersion: props.confirmedPlanVersion ?? undefined,
      trialEnabled: payload.trialEnabled,
      executionMode: payload.executionMode,
      mode: payload.mode,
    })
  } catch (err) {
    emit('error', err)
  }
}

const planMatches = computed(
  () => !run.value || !props.confirmedPlanId || run.value.run.planId === props.confirmedPlanId,
)

/* ---------------- 任务视图 ---------------- */

const detail = computed(() => run.value)

/* ---------------- 当前进度与活动（P0/P1） ---------------- */

const activity = ref<RunActivity | null>(null)
const activityLoading = ref(false)
const activityError = ref(false)
const activityTab = ref<'all' | 'chapter' | 'tools' | 'canon'>('all')
const activityChapter = ref<number | null>(null)
let activityTimer: ReturnType<typeof setInterval> | null = null

const ACTIVITY_STATUSES = new Set(['QUEUED', 'RUNNING', 'WAITING_CONFIRMATION', 'PAUSING', 'NEEDS_ATTENTION'])

async function loadActivity() {
  const runId = detail.value?.run.id
  if (!runId) {
    activity.value = null
    return
  }
  activityLoading.value = true
  try {
    activity.value = await getRunActivity(props.bookId, runId, { limit: 80 })
    activityError.value = false
  } catch {
    // 过程信息失败不影响任务主面板：保留上次成功结果，页面给一行提示
    activityError.value = true
  } finally {
    activityLoading.value = false
  }
}

function syncActivityPolling() {
  const active = !!detail.value && ACTIVITY_STATUSES.has(detail.value.run.status)
  if (active && activityTimer === null) {
    activityTimer = setInterval(() => {
      void loadActivity()
    }, 3000)
  } else if (!active && activityTimer !== null) {
    clearInterval(activityTimer)
    activityTimer = null
  }
}

watch(
  () => detail.value?.run.id,
  async (id) => {
    activity.value = null
    activityChapter.value = null
    activityTab.value = 'all'
    if (id) await loadActivity()
    syncActivityPolling()
  },
  { immediate: true },
)

watch(
  () => detail.value?.run.status,
  () => {
    void loadActivity()
    syncActivityPolling()
  },
)

onBeforeUnmount(() => {
  if (activityTimer !== null) {
    clearInterval(activityTimer)
    activityTimer = null
  }
})

const progress = computed(() => {
  const fromActivity = activity.value?.progress
  if (fromActivity) return fromActivity
  const chapters = detail.value?.chapters ?? []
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
  if (detail.value) return RUN_STATUS_LABEL[detail.value.run.status] ?? detail.value.run.status
  return '—'
})

const recentEvent = computed<RunActivityEvent | null>(() => activity.value?.events?.[0] ?? null)

const activityEvents = computed(() => {
  const events = activity.value?.events ?? []
  if (activityTab.value === 'tools') {
    return events.filter((event) => event.kind === 'TOOL' || event.kind === 'DECISION')
  }
  if (activityTab.value === 'canon') {
    return events.filter((event) => event.kind === 'CANON' || event.kind === 'SETTLEMENT')
  }
  if (activityTab.value === 'chapter') {
    const ordinal = activityChapter.value ?? activity.value?.current?.chapterOrdinal ?? null
    return ordinal == null ? [] : events.filter((event) => event.chapterOrdinal === ordinal)
  }
  return events
})

function focusChapterActivity(chapter: BookRunChapter) {
  activityChapter.value = chapter.ordinal
  activityTab.value = 'chapter'
  document.querySelector('[data-run-activity]')?.scrollIntoView?.({ behavior: 'smooth', block: 'start' })
}

const knowledgeBaseHref = computed(() => `/knowledgeBase/${props.bookId}`)

/** 试写确认态：首章已出候选，等待作者放行范围 */
const awaitingTrial = computed(
  () => detail.value?.run.status === 'WAITING_CONFIRMATION' && detail.value.run.waitingReason === 'TRIAL',
)

async function handleResume(endOrdinal?: number) {
  try {
    await resume(endOrdinal)
  } catch (err) {
    emit('error', err)
  }
}

async function handlePause() {
  try {
    await pause()
  } catch (err) {
    emit('error', err)
  }
}

/* ---------------- 待处理卡点（就地答复/裁定，携带期望版本） ---------------- */

const pendingRequest = computed<AuthorRequest | null>(() => detail.value?.pending?.authorRequest ?? null)
const pendingProposal = computed<PlanProposal | null>(() => detail.value?.pending?.planProposal ?? null)
const pendingBusy = ref(false)

async function answerPending(text: string): Promise<boolean> {
  const current = detail.value
  const request = pendingRequest.value
  if (!current || !request) return false
  pendingBusy.value = true
  try {
    await respondAuthorRequest(props.bookId, current.run.id, request.requestId, {
      expectedVersion: request.version,
      replyType: 'ANSWER',
      text,
      candidateId: request.candidateId ?? null,
    })
    await restore()
    return true
  } catch (err) {
    emit('error', err)
    return false
  } finally {
    pendingBusy.value = false
  }
}

async function decidePending(replyType: 'APPROVE' | 'REJECT'): Promise<boolean> {
  const current = detail.value
  const request = pendingRequest.value
  if (!current || !request) return false
  pendingBusy.value = true
  try {
    await respondAuthorRequest(props.bookId, current.run.id, request.requestId, {
      expectedVersion: request.version,
      replyType,
      text: null,
      candidateId: request.candidateId ?? null,
    })
    await restore()
    return true
  } catch (err) {
    emit('error', err)
    return false
  } finally {
    pendingBusy.value = false
  }
}

async function resolvePendingProposal(accept: boolean): Promise<boolean> {
  const current = detail.value
  const proposal = pendingProposal.value
  if (!current || !proposal) return false
  pendingBusy.value = true
  try {
    await resolvePlanProposal(props.bookId, current.run.id, proposal.proposalId, {
      expectedVersion: proposal.version,
      accept,
      note: null,
    })
    await restore()
    return true
  } catch (err) {
    emit('error', err)
    return false
  } finally {
    pendingBusy.value = false
  }
}

/* ---------------- 取消确认 + 已取消任务重启 ---------------- */

/** 取消是终结态：先二次确认，避免误点把未交付章节一次性作废 */
const cancelConfirmOpen = ref(false)

function openCancelConfirm() {
  cancelConfirmOpen.value = true
}

function dismissCancelConfirm() {
  cancelConfirmOpen.value = false
}

async function confirmCancel() {
  try {
    await cancel()
    cancelConfirmOpen.value = false
  } catch (err) {
    emit('error', err)
  }
}

const isCancelled = computed(() => detail.value?.run.status === 'CANCELLED')

/** 重启默认走工作流（不经过导演回合），可手动切回自主导演；质量档沿用原任务 */
const restartMode = ref<BookExecutionMode>('WORKFLOW')

/** 已取消任务不可恢复；在当前确认规划上重新启动，执行模式由作者选择，质量档沿用原任务 */
async function handleRestart() {
  if (!props.confirmedPlanId) return
  const policy = detail.value?.run.policy
  try {
    await create(props.confirmedPlanId, {
      planVersion: props.confirmedPlanVersion ?? undefined,
      trialEnabled: true,
      executionMode: restartMode.value,
      mode: (policy?.mode as CreationMode | undefined) ?? 'STANDARD',
    })
  } catch (err) {
    emit('error', err)
  }
}

/* ---------------- 章节进度与采用选择 ---------------- */

const firstAdoptableOrdinal = computed(() => {
  const chapters = detail.value?.chapters ?? []
  for (const chapter of chapters) {
    if (chapter.status === 'ADOPTED') continue
    if (adoptable(chapter)) return chapter.ordinal
    break
  }
  return null
})

/** 阻断章：首个未采用且不可采用的章节（采用必须从该章开始连续选择） */
const blockingChapter = computed(() => {
  const chapters = detail.value?.chapters ?? []
  for (const chapter of chapters) {
    if (chapter.status === 'ADOPTED') continue
    return chapter
  }
  return null
})

/** 存在阻断章且尚未就绪时，采用操作被阻塞 */
const adoptionBlocked = computed(
  () => blockingChapter.value != null && !adoptable(blockingChapter.value) && blockingChapter.value.status !== 'ADOPTED',
)

const selectedOrdinals = ref<number[]>([])

/** 勾选保持连续性：选中某章自动带上自首章起的全部可采用章；取消某章则截断其后 */
function toggleSelect(ordinal: number) {
  const first = firstAdoptableOrdinal.value
  if (first == null || ordinal < first) return
  const index = selectedOrdinals.value.indexOf(ordinal)
  if (index >= 0) {
    // 取消该章及其后所有已选（保持前缀连续）
    selectedOrdinals.value = selectedOrdinals.value.filter((o) => o < ordinal)
  } else {
    const chapters = detail.value?.chapters ?? []
    const additions: number[] = []
    for (const chapter of chapters) {
      if (adoptable(chapter) && chapter.ordinal >= first && chapter.ordinal <= ordinal) {
        additions.push(chapter.ordinal)
      }
    }
    const merged = [...new Set([...selectedOrdinals.value, ...additions])].sort((a, b) => a - b)
    // 超过 12 章一次采用上限时截断提示
    if (merged.length > 12) {
      selectedOrdinals.value = merged.slice(0, 12)
      emit('error', Object.assign(new RangeError('单次最多采用 12 章，已截断到前 12 章'), { recoverable: true }))
      return
    }
    selectedOrdinals.value = merged
  }
}

const selectionComplete = computed(
  () => selectedOrdinals.value.length > 0
    && selectedOrdinals.value.every((ordinal, index) => ordinal === selectedOrdinals.value[0] + index)
    && selectedOrdinals.value[0] === firstAdoptableOrdinal.value,
)

const adoptionConflictsList = ref<BookAdoptionConflictItem[]>([])

/** 组装选择：逐章拉候选详情取得占位章绑定（draftId/expectedContentRevision 必须成对） */
async function handleAdopt() {
  if (!detail.value) return
  adoptionConflictsList.value = []
  const chapters = detail.value.chapters.filter((chapter) => selectedOrdinals.value.includes(chapter.ordinal))
  try {
    const selections: AdoptionSelection[] = []
    for (const chapter of chapters) {
      const candidate = await getRunChapterCandidate(props.bookId, detail.value.run.id, chapter.chapterKey)
      selections.push({
        chapterKey: chapter.chapterKey,
        candidateId: chapter.candidateId!,
        candidateRevision: chapter.attempt,
        draftId: candidate?.draftId ?? null,
        expectedContentRevision: candidate?.expectedContentRevision ?? null,
      })
    }
    const result = await adopt(selections)
    selectedOrdinals.value = []
    emit('adopted', result.chapters.map((chapter) => chapter.ordinal))
  } catch (err) {
    const conflicts = adoptionConflicts(err)
    if (conflicts?.length) {
      adoptionConflictsList.value = conflicts
    } else {
      emit('error', err)
    }
  }
}

/* ---------------- 章节审阅（候选正文） ---------------- */

const openOrdinal = ref<number | null>(null)
const candidateText = ref<BookRunCandidate | null>(null)
const candidateLoading = ref(false)

async function openChapter(chapter: BookRunChapter) {
  if (!detail.value) return
  if (openOrdinal.value === chapter.ordinal) {
    openOrdinal.value = null
    candidateText.value = null
    return
  }
  openOrdinal.value = chapter.ordinal
  candidateText.value = null
  if (chapter.candidateId == null) return
  candidateLoading.value = true
  try {
    candidateText.value = await getRunChapterCandidate(props.bookId, detail.value.run.id, chapter.chapterKey)
  } catch (err) {
    emit('error', err)
  } finally {
    candidateLoading.value = false
  }
}

/* ---------------- 连续性语义误报裁定（M8 补齐） ---------------- */

const adjudicating = ref(false)

async function handleAdjudicate(checkId?: string) {
  if (!detail.value || !candidateText.value || !checkId || openOrdinal.value == null) return
  const chapter = detail.value.chapters.find((c) => c.ordinal === openOrdinal.value)
  if (!chapter) return
  adjudicating.value = true
  try {
    await resolveContinuityIssue(props.bookId, detail.value.run.id, chapter.chapterKey, checkId, {
      expectedVersion: detail.value.run.version,
      candidateId: candidateText.value.id,
      candidateRevision: candidateText.value.revision,
      reason: '作者核对正文：该判定为误报，约束实际未违反',
    })
    await restore()
    candidateText.value = await getRunChapterCandidate(props.bookId, detail.value.run.id, chapter.chapterKey)
  } catch (err) {
    emit('error', err)
  } finally {
    adjudicating.value = false
  }
}

/* ---------------- 待裁定问题汇总与批量放行 ---------------- */

const pendingChecks = ref<PendingCheck[]>([])
const scanning = ref(false)
const scanned = ref(false)
const batchAdjudicating = ref(false)
const confirmingBatch = ref(false)

async function scanPendingChecks() {
  if (!detail.value) return
  scanning.value = true
  confirmingBatch.value = false
  const found: PendingCheck[] = []
  try {
    for (const chapter of detail.value.chapters) {
      if (chapter.candidateId == null) continue
      const candidate = await getRunChapterCandidate(props.bookId, detail.value.run.id, chapter.chapterKey)
      if (!candidate) continue
      for (const check of candidate.continuity?.report?.checks ?? []) {
        if (check.verdict === 'PASS' || check.adjudicated || !check.checkId) continue
        found.push({
          chapterOrdinal: chapter.ordinal,
          chapterKey: chapter.chapterKey,
          candidateId: candidate.id,
          candidateRevision: candidate.revision,
          checkId: check.checkId,
          kind: check.kind,
          description: check.description,
          verdict: check.verdict,
          reason: check.reason,
        })
      }
    }
    pendingChecks.value = found
    scanned.value = true
  } catch (err) {
    emit('error', err)
  } finally {
    scanning.value = false
  }
}

async function adjudicateAllPending() {
  if (!detail.value || !pendingChecks.value.length) return
  if (!confirmingBatch.value) {
    confirmingBatch.value = true
    return
  }
  batchAdjudicating.value = true
  try {
    await resolveContinuityIssues(props.bookId, detail.value.run.id, {
      expectedVersion: detail.value.run.version,
      items: pendingChecks.value.map((check) => ({
        chapterKey: check.chapterKey,
        issueId: check.checkId,
        candidateId: check.candidateId,
        candidateRevision: check.candidateRevision,
        reason: '作者汇总核对：该判定为误报，约束实际未违反',
      })),
    })
    pendingChecks.value = []
    confirmingBatch.value = false
    await restore()
  } catch (err) {
    emit('error', err)
  } finally {
    batchAdjudicating.value = false
  }
}

/* ---------------- 失败章重试 / 换版重写 ---------------- */

/** 重写对话框（简化为内联卡）：reason 必填，先查影响再确认 */
const rewriteState = reactive({
  chapterKey: '',
  ordinal: 0,
  reason: '',
  laterCount: 0,
  evidence: [] as Array<{ ordinal: number; reason: string }>,
  conservative: true,
  loaded: false,
})

async function openRewrite(chapter: BookRunChapter) {
  if (!detail.value) return
  rewriteState.chapterKey = chapter.chapterKey
  rewriteState.ordinal = chapter.ordinal
  rewriteState.reason = ''
  rewriteState.laterCount = 0
  rewriteState.evidence = []
  rewriteState.conservative = true
  rewriteState.loaded = false
  try {
    const impact = await getRewriteImpact(props.bookId, detail.value.run.id, chapter.chapterKey)
    rewriteState.laterCount = impact.laterCandidates.length
    rewriteState.evidence = impact.evidence ?? []
    rewriteState.conservative = impact.conservative ?? true
  } catch (err) {
    emit('error', err)
    return
  }
  rewriteState.loaded = true
}

async function confirmRewrite() {
  const reason = rewriteState.reason.trim() || '作者不满意本稿，要求换版重写'
  try {
    await retry(rewriteState.chapterKey, { mode: 'REWRITE', reason, confirmImpact: true })
    rewriteState.chapterKey = ''
    selectedOrdinals.value = []
  } catch (err) {
    emit('error', err)
  }
}

function cancelRewrite() {
  rewriteState.chapterKey = ''
}

async function retryStep(chapter: BookRunChapter) {
  try {
    await retry(chapter.chapterKey, { mode: 'STEP' })
  } catch (err) {
    emit('error', err)
  }
}

async function retryExtraction(chapter: BookRunChapter) {
  try {
    await retry(chapter.chapterKey, { mode: 'EXTRACTION', candidateId: chapter.candidateId ?? null })
  } catch (err) {
    emit('error', err)
  }
}

/* ---------------- 卷末审查（L5） ---------------- */

const volumeReview = ref<BookVolumeReview | null>(null)
const reviewBusy = ref(false)

async function loadReview() {
  if (!detail.value) return
  try {
    volumeReview.value = await getBookReview(props.bookId, detail.value.run.id)
  } catch {
    // 审查拉取失败不打断主面板（报告仍可经创建响应或下次刷新获得）
  }
}

/** 任务恢复/状态推进时同步最新审查（导演发起的审查在状态离开等待后可见） */
watch(
  () => [detail.value?.run.id, detail.value?.run.status, detail.value?.run.version] as const,
  () => {
    if (detail.value?.run.id) void loadReview()
  },
)

async function handleCreateReview() {
  if (!detail.value) return
  reviewBusy.value = true
  try {
    volumeReview.value = await createBookReview(props.bookId, detail.value.run.id)
  } catch (err) {
    emit('error', err)
  } finally {
    reviewBusy.value = false
  }
}

function jumpToChapter(ordinal: number) {
  const chapter = detail.value?.chapters.find((c) => c.ordinal === ordinal)
  if (chapter && openOrdinal.value !== ordinal) void openChapter(chapter)
}

/* ---------------- 分卷导航与下一卷入口（L7） ---------------- */

const planVolumes = ref<BookVolumeSummary[]>([])
const planRangeEnd = ref<number | null>(null)
const maxChaptersPerRun = ref(12)

async function loadCapabilities() {
  try {
    const capabilities = await getCreationCapabilities(props.bookId)
    if (capabilities?.maxChaptersPerRun) maxChaptersPerRun.value = capabilities.maxChaptersPerRun
  } catch {
    maxChaptersPerRun.value = 12
  }
}

async function loadVolumes() {
  if (!detail.value) return
  try {
    const planId = props.confirmedPlanId ?? detail.value.run.planId
    const plan = await getBookPlan(props.bookId, planId)
    planVolumes.value = plan.content?.volumes ?? []
    const start = plan.continuation?.startOrdinal
    const count = plan.intent?.chapterCount
    const lastVolumeEnd = planVolumes.value
      .map((volume) => volume.endOrdinal ?? 0)
      .reduce((max, value) => Math.max(max, value), 0)
    planRangeEnd.value = start && count ? start + count - 1 : lastVolumeEnd || null
  } catch {
    planVolumes.value = []
    planRangeEnd.value = null
  }
}

/** 换任务或切换确认版时清掉上一任务的审查与卷信息，重新装载 */
watch(
  [() => detail.value?.run.id, () => props.confirmedPlanId],
  ([id]) => {
    volumeReview.value = null
    planVolumes.value = []
    if (id) void loadVolumes()
  },
)

/** 本段全部采用且规划还有后续章时，给出“继续生成第 x–y 章” */
const nextSegment = computed(() => {
  const current = detail.value
  if (!current || current.run.status !== 'READY') return null
  if (!current.chapters.length || !current.chapters.every((c) => c.status === 'ADOPTED')) return null
  const planEnd = planRangeEnd.value
  if (!planEnd || planEnd <= current.run.endOrdinal) return null
  const start = current.run.endOrdinal + 1
  return { start, end: Math.min(planEnd, start + maxChaptersPerRun.value - 1) }
})

/** 任务已覆盖到规划末尾：显示“继续规划后续章节”出口 */
const planExhausted = computed(() => {
  const current = detail.value
  if (!current || current.run.status !== 'READY') return false
  if (!current.chapters.length || !current.chapters.every((c) => c.status === 'ADOPTED')) return false
  return !!planRangeEnd.value && current.run.endOrdinal >= planRangeEnd.value
})

async function handleStartNextSegment() {
  const segment = nextSegment.value
  if (!segment || !detail.value) return
  const run = detail.value.run
  try {
    await create(props.confirmedPlanId ?? run.planId, {
      planVersion: props.confirmedPlanVersion ?? undefined,
      executionMode: (run.policy?.executionMode as BookExecutionMode | undefined) ?? 'WORKFLOW',
      mode: (run.policy?.mode as CreationMode | undefined) ?? 'STANDARD',
      trialEnabled: true,
      endOrdinal: segment.end,
    })
  } catch (err) {
    emit('error', err)
  }
}

function jumpToVolume(volume: BookVolumeSummary) {
  if (volume.startOrdinal == null) return
  document.querySelector(`[data-run-chapter-ordinal="${volume.startOrdinal}"]`)
    ?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
}

/** 面板主操作（按钮显隐由后端 actions 驱动） */
function can(action: string): boolean {
  return detail.value?.run.actions.includes(action) ?? false
}

/* ---------------- A6 章末模式切换 ---------------- */

/** 来源任务须已结束（READY/PAUSED）且未派生后继；后端按已采用正文前缀重算起点 */
const switchOpen = ref(false)
const switchMode = ref<BookExecutionMode>('AUTONOMOUS')
const canSwitchRun = computed(() => {
  const current = detail.value?.run
  return !!current && (current.status === 'READY' || current.status === 'PAUSED') && !current.successorRunId
})

function openSwitchRun() {
  const currentMode = detail.value?.run.policy?.executionMode as BookExecutionMode | undefined
  switchMode.value = currentMode === 'AUTONOMOUS' ? 'WORKFLOW' : 'AUTONOMOUS'
  switchOpen.value = true
}

async function confirmSwitchRun() {
  const current = detail.value?.run
  if (!current) return
  try {
    await create(current.planId, {
      planVersion: current.planVersion,
      executionMode: switchMode.value,
      // 沿用来源任务的推理模式档位：只切换执行模式，不重置为 STANDARD
      mode: (current.policy?.mode as CreationMode | undefined) ?? 'STANDARD',
      trialEnabled: false,
      // 确定性幂等键：双击/重试不重复派生后继任务
      idempotencyKey: `mode-switch-${current.id}-${switchMode.value}`,
      sourceRunId: current.id,
      expectedSourceVersion: current.version,
    })
    switchOpen.value = false
  } catch (err) {
    emit('error', err)
  }
}
</script>

<template>
  <div class="space-y-4" data-run-panel>
    <!-- 无任务：从确认规划创建 -->
    <RunStartForm v-if="!detail && !loading" :creating="creating" @create="handleCreate" />

    <div v-else-if="detail" class="space-y-4">
      <RunProgressCard
        :detail="detail"
        :current-line="currentLine"
        :activity="activity"
        :activity-loading="activityLoading"
        :progress="progress"
        :progress-percent="progressPercent"
        :recent-event="recentEvent"
        :plan-matches="planMatches"
        :confirmed-plan-version="confirmedPlanVersion"
        :awaiting-trial="awaitingTrial"
        :actions="detail.run.actions"
        :busy="busy"
        :creating="creating"
        :retrying="retrying"
        :pending-request="pendingRequest"
        :pending-proposal="pendingProposal"
        :pending-busy="pendingBusy"
        :answer="answerPending"
        :decision="decidePending"
        :resolve-proposal="resolvePendingProposal"
        @pause="handlePause"
        @resume="handleResume"
        @retry-step="retryStep"
        @cancel="openCancelConfirm"
      />

      <RunModeDialog
        v-model:restart-mode="restartMode"
        v-model:switch-mode="switchMode"
        v-model:switch-open="switchOpen"
        :cancel-confirm-open="cancelConfirmOpen"
        :is-cancelled="isCancelled"
        :plan-matches="planMatches"
        :confirmed-plan-id="confirmedPlanId"
        :confirmed-plan-version="confirmedPlanVersion"
        :can-switch-run="canSwitchRun"
        :creating="creating"
        :busy="busy"
        @cancel-dismiss="dismissCancelConfirm"
        @cancel-confirm="confirmCancel"
        @restart="handleRestart"
        @switch-confirm="confirmSwitchRun"
      />

      <!-- 卷末审查（L5） -->
      <RunVolumeReview
        :volume-review="volumeReview"
        :review-busy="reviewBusy"
        :can-review="can('review')"
        @create-review="handleCreateReview"
        @jump-chapter="jumpToChapter"
      />

      <!-- 分卷导航与继续生成（P0：不再要求必须存在下一卷） -->
      <section v-if="planVolumes.length || nextSegment || planExhausted" aria-label="分卷导航" data-volume-nav>
        <div class="flex flex-wrap gap-1.5">
          <button
            v-for="volume in planVolumes"
            :key="volume.volumeKey ?? String(volume.volumeNo)"
            type="button"
            class="rounded border border-mist-line bg-paper/60 px-2 py-1 text-xs text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink"
            :data-volume-jump="volume.volumeNo"
            @click="jumpToVolume(volume)"
          >
            第 {{ volume.volumeNo }} 卷（{{ volume.startOrdinal }}–{{ volume.endOrdinal }} 章）
          </button>
        </div>
        <Button
          v-if="nextSegment"
          class="mt-2 w-full"
          variant="default"
          :loading="creating"
          data-next-volume
          @click="handleStartNextSegment"
        >
          继续生成第 {{ nextSegment.start }}–{{ nextSegment.end }} 章
        </Button>
        <Button
          v-if="planExhausted"
          class="mt-2 w-full"
          variant="outline"
          data-plan-exhausted
          @click="emit('extend-plan')"
        >
          规划已写完 · 继续规划后续章节
        </Button>
      </section>

      <!-- 活动：阶段 / 工具 / 决策 / 正典 / 结算（过程可回看） -->
      <RunActivityFeed
        :activity="activity"
        :loading="activityLoading"
        :error="activityError"
        :tab="activityTab"
        :chapter="activityChapter"
        :events="activityEvents"
        :knowledge-base-href="knowledgeBaseHref"
        @update:tab="activityTab = $event"
        @clear-chapter="activityChapter = null"
      />

      <!-- 章节进度列表 + 采用 -->
      <RunChapterList
        :detail="detail"
        :first-adoptable-ordinal="firstAdoptableOrdinal"
        :selected-ordinals="selectedOrdinals"
        :blocking-chapter="blockingChapter"
        :adoption-blocked="adoptionBlocked"
        :selection-complete="selectionComplete"
        :adopting="adopting"
        :retrying="retrying"
        :scanning="scanning"
        :scanned="scanned"
        :batch-adjudicating="batchAdjudicating"
        :confirming-batch="confirmingBatch"
        :pending-checks="pendingChecks"
        :open-ordinal="openOrdinal"
        :candidate-text="candidateText"
        :candidate-loading="candidateLoading"
        :adjudicating="adjudicating"
        :adoption-conflicts-list="adoptionConflictsList"
        @toggle-select="toggleSelect"
        @adopt="handleAdopt"
        @open-chapter="openChapter"
        @adjudicate="handleAdjudicate"
        @scan-issues="scanPendingChecks"
        @batch-adjudicate="adjudicateAllPending"
        @retry-step="retryStep"
        @retry-extraction="retryExtraction"
        @rewrite-open="openRewrite"
        @focus-activity="focusChapterActivity"
      />

      <!-- 换版重写确认 -->
      <div v-if="rewriteState.chapterKey" class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-rewrite-dialog>
        <h4 class="text-xs font-semibold text-ink">换版重写第 {{ rewriteState.ordinal }} 章</h4>
        <p v-if="rewriteState.loaded" class="mt-1 text-xs leading-5 text-ink-secondary">
          重写将作废之后的 {{ rewriteState.laterCount }} 个候选章节卡，后章基于新稿重新生成。
        </p>
        <ul v-if="rewriteState.evidence.length" class="mt-1 space-y-0.5 text-caption leading-4 text-ink-secondary" data-rewrite-evidence>
          <li v-for="item in rewriteState.evidence" :key="`${item.ordinal}-${item.reason}`">
            第 {{ item.ordinal }} 章：{{ item.reason }}
          </li>
        </ul>
        <p v-else-if="rewriteState.loaded && rewriteState.conservative" class="mt-1 text-caption text-ink-tertiary">
          暂无依赖证据，按保守范围失效。
        </p>
        <Textarea v-model="rewriteState.reason" class="mt-2" :rows="2" placeholder="重写方向与反馈（如：节奏太拖，直接从冲突爆发写起）" data-rewrite-reason />
        <div class="mt-2 flex justify-end gap-2">
          <Button variant="ghost" size="sm" @click="cancelRewrite">取消</Button>
          <Button variant="default" size="sm" :disabled="!rewriteState.reason.trim()" :loading="retrying" data-rewrite-confirm @click="confirmRewrite">
            确认重写
          </Button>
        </div>
      </div>
    </div>
  </div>
</template>
