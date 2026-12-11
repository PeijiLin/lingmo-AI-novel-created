<script setup lang="ts">
/**
 * 整书任务面板（M13 · runs 接口前端接入）
 *
 * 职责：从确认规划创建任务 → 试写确认/暂停/继续/取消 → 章节进度轮询 → 候选正文审阅
 * → 连续范围批量采用 → 失败章重试（提取/重跑/带反馈换版重写 + 影响确认）。
 * 与 WholeBookPanel（规划职责）分离：本组件挂在其 CONFIRMED 分支下方。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { Ban, BookOpen, Check, ChevronDown, ChevronUp, ClipboardCheck, Pause, Play, RefreshCw, RotateCcw } from 'lucide-vue-next'
import { Badge, Button, Input, Textarea } from '@/components/ui'
import { useBookRun } from '@/composables/useBookRun'
import {
  adoptionConflicts,
  createBookReview,
  getBookPlan,
  resolveContinuityIssue,
  resolveContinuityIssues,
  getBookReview,
  getRewriteImpact,
  getRunChapterCandidate,
  type AdoptionSelection,
  type BookExecutionMode,
  type BookReviewIssue,
  type BookVolumeSummary,
  type BookRunCandidate,
  type BookRunChapter,
  type BookVolumeReview,
  type CreationMode,
} from '@/api/wholeBook'

const props = defineProps<{
  bookId: number
  /** 确认版规划：任务创建的依据；planId 不一致说明规划已派生，任务仍可展示但不可创建 */
  confirmedPlanId?: number | null
  confirmedPlanVersion?: number | null
}>()

const emit = defineEmits<{
  (e: 'adopted', ordinals: number[]): void
  (e: 'error', err: unknown): void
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
})

/* ---------------- 无任务：创建表单 ---------------- */

const trialEnabled = ref(true)
const executionMode = ref<BookExecutionMode>('WORKFLOW')
const qualityMode = ref<CreationMode>('STANDARD')

/** 质量档：后端当前只接入 STANDARD（章内 L2 适配完成前其余档位不可选） */
const qualityOptions: Array<{ value: CreationMode; label: string; ready: boolean }> = [
  { value: 'STANDARD', label: '标准', ready: true },
  { value: 'FAST', label: '快速', ready: false },
  { value: 'REFINED', label: '精修', ready: false },
  { value: 'PRECISE', label: '精确定稿', ready: false },
]

async function handleCreate() {
  if (!props.confirmedPlanId) return
  try {
    await create(props.confirmedPlanId, {
      planVersion: props.confirmedPlanVersion ?? undefined,
      trialEnabled: trialEnabled.value,
      executionMode: executionMode.value,
      mode: qualityMode.value,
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

const statusLabel: Record<string, string> = {
  QUEUED: '排队中',
  RUNNING: '生成中',
  WAITING_CONFIRMATION: '待确认',
  PAUSING: '暂停中',
  PAUSED: '已暂停',
  NEEDS_ATTENTION: '需处理',
  READY: '已完成',
  CANCELLED: '已取消',
}

/** 等待原因（A2/A4 新增 DECIDING 与作者卡点） */
const waitingLabel: Record<string, string> = {
  DECIDING: '导演决策中',
  WAITING_CHILD: '等待子任务',
  TRIAL: '待确认试写',
  AUTHOR_QUESTION: '等待作者答复',
  REWRITE_AUTHORIZATION: '等待重写授权',
  PLAN_CHANGE: '等待规划裁定',
  REVIEW_PENDING: '等待卷末审查',
  CONTINUITY: '等待连续性',
}

/** 试写确认态：首章已出候选，等待作者放行范围 */
const awaitingTrial = computed(
  () => detail.value?.run.status === 'WAITING_CONFIRMATION' && detail.value.run.waitingReason === 'TRIAL',
)

const trialEnd = ref('')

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

/** 可采用章：候选就绪且连续性通过；采用须从首个未采用章连续选择 */
function adoptable(chapter: BookRunChapter): boolean {
  return chapter.status === 'READY' && chapter.continuityReady && !!chapter.candidateId
}

const firstAdoptableOrdinal = computed(() => {
  const chapters = detail.value?.chapters ?? []
  for (const chapter of chapters) {
    if (chapter.status === 'ADOPTED') continue
    if (adoptable(chapter)) return chapter.ordinal
    break
  }
  return null
})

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
interface BookAdoptionConflictItem { type: string; ordinal?: number | null; message: string }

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

type PendingCheck = {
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

const reviewStatusLabel: Record<string, string> = { GENERATING: '审查中', DONE: '已完成', FAILED: '失败' }
const reviewKindLabel: Record<string, string> = {
  CONFLICT: '跨章冲突',
  FORESHADOW: '伏笔',
  CHARACTER_ARC: '人物弧光',
  TIMELINE: '时间线',
  PLAN_DEVIATION: '计划偏差',
  CONTINUITY_MISSING: '连续性缺失',
  OTHER: '其他',
}

const reviewIssues = computed<BookReviewIssue[]>(() => {
  const report = volumeReview.value?.report
  if (!report) return []
  return [...(report.deterministicIssues ?? []), ...(report.modelIssues ?? [])]
})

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

async function loadVolumes() {
  if (!detail.value) return
  try {
    const plan = await getBookPlan(props.bookId, detail.value.run.planId)
    planVolumes.value = plan.content?.volumes ?? []
  } catch {
    planVolumes.value = []
  }
}

/** 换任务时清掉上一任务的审查与卷信息，重新按新任务规划装载 */
watch(
  () => detail.value?.run.id,
  (id) => {
    volumeReview.value = null
    planVolumes.value = []
    if (id) void loadVolumes()
  },
)

/** 本章全采用且任务完成时，下一卷入口指向本任务范围之后的第一个卷 */
const nextVolume = computed(() => {
  const current = detail.value
  if (!current || current.run.status !== 'READY') return null
  if (!current.chapters.length || !current.chapters.every((c) => c.status === 'ADOPTED')) return null
  return planVolumes.value.find(
    (v) => v.startOrdinal != null && v.startOrdinal > current.run.endOrdinal,
  ) ?? null
})

async function handleStartNextVolume() {
  const volume = nextVolume.value
  if (!volume || !detail.value || volume.endOrdinal == null) return
  const run = detail.value.run
  try {
    await create(run.planId, {
      executionMode: (run.policy?.executionMode as BookExecutionMode | undefined) ?? 'WORKFLOW',
      mode: (run.policy?.mode as CreationMode | undefined) ?? 'STANDARD',
      trialEnabled: true,
      endOrdinal: Math.min(volume.endOrdinal, run.endOrdinal + 12),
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
    <section v-if="!detail && !loading" aria-label="启动整书任务">
      <p class="text-sm leading-6 text-ink-secondary">
        规划已确认，可启动整书任务连续生成剩余章节。
      </p>
      <fieldset class="mt-4">
        <legend class="text-xs font-semibold text-ink">执行模式</legend>
        <label class="mt-2 flex items-start gap-2 rounded border border-mist-line bg-paper-surface/60 px-3 py-2">
          <input v-model="executionMode" type="radio" value="WORKFLOW" class="mt-0.5" data-execution-mode-workflow />
          <span class="text-xs leading-5 text-ink-secondary">
            工作流
            <span class="block text-[10px] text-mist">固定流程按章推进，稳定可预期</span>
          </span>
        </label>
        <label class="mt-1.5 flex items-start gap-2 rounded border border-mist-line bg-paper-surface/60 px-3 py-2">
          <input v-model="executionMode" type="radio" value="AUTONOMOUS" class="mt-0.5" data-execution-mode-autonomous />
          <span class="text-xs leading-5 text-ink-secondary">
            自主导演
            <span class="block text-[10px] text-mist">导演按任务黑板选择动作（问询/提案/重写），费用与决策次数可见；需后端开启自主创作</span>
          </span>
        </label>
      </fieldset>

      <fieldset class="mt-3">
        <legend class="text-xs font-semibold text-ink">质量档</legend>
        <div class="mt-2 flex flex-wrap gap-1.5">
          <label
            v-for="option in qualityOptions"
            :key="option.value"
            :class="[
              'flex items-center gap-1.5 rounded border px-2.5 py-1.5 text-xs transition-colors',
              option.ready
                ? 'cursor-pointer border-mist-line text-ink-secondary hover:border-ink-indigo/40'
                : 'cursor-not-allowed border-dashed border-mist-line text-mist',
            ]"
          >
            <input
              v-model="qualityMode"
              type="radio"
              :value="option.value"
              :disabled="!option.ready"
              :data-quality-mode="option.value"
            />
            {{ option.label }}
            <span v-if="!option.ready" class="text-[10px]">待接入</span>
          </label>
        </div>
      </fieldset>

      <label class="mt-3 flex items-start gap-2 rounded border border-mist-line bg-paper-surface/60 px-3 py-2">
        <input v-model="trialEnabled" type="checkbox" class="mt-0.5" data-trial-enabled />
        <span class="text-xs leading-5 text-ink-secondary">
          先试写第一章
          <span class="block text-[10px] text-mist">任务先生成首章候选，你确认后继续剩余章节（推荐）</span>
        </span>
      </label>
      <Button class="mt-4 w-full" variant="cinnabar" :loading="creating" data-create-run @click="handleCreate">
        <BookOpen class="size-4" />
        启动整书任务
      </Button>
    </section>

    <div v-else-if="detail">
      <!-- 任务状态头 -->
      <header class="flex flex-wrap items-center gap-2" data-run-header>
        <Badge>{{ statusLabel[detail.run.status] ?? detail.run.status }}</Badge>
        <span v-if="detail.run.waitingReason" class="text-xs text-ink-secondary" data-run-waiting>
          {{ waitingLabel[detail.run.waitingReason] ?? detail.run.waitingReason }}
        </span>
        <span class="text-xs text-ink-secondary">
          第 {{ detail.run.startOrdinal }}–{{ detail.run.endOrdinal }} 章 · 已用 {{ detail.usage.usedTokens }} tokens
        </span>
        <span v-if="!planMatches" class="text-[10px] text-cinnabar">规划已派生新版本，本任务基于旧确认版</span>
        <span v-if="detail.run.detail" class="w-full text-xs text-cinnabar">{{ detail.run.detail }}</span>
      </header>

      <!-- 待处理卡点（刷新不丢；详细答复/裁定在「导演」工作区） -->
      <section
        v-if="detail.pending?.authorRequest || detail.pending?.planProposal"
        class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3"
        aria-label="待处理卡点"
        data-run-pending
      >
        <h4 class="text-xs font-semibold text-ink">待处理卡点</h4>
        <p v-if="detail.pending?.authorRequest" class="mt-1 text-xs leading-5 text-ink-secondary">
          {{ detail.pending.authorRequest.requestType === 'REWRITE_AUTHORIZATION' ? '重写授权：' : '作者问询：' }}
          {{ detail.pending.authorRequest.question }}
        </p>
        <p v-else-if="detail.pending?.planProposal" class="mt-1 text-xs leading-5 text-ink-secondary">
          规划变更提案：{{ detail.pending.planProposal.reason }}
        </p>
        <p class="mt-1 text-[10px] text-mist">请到「导演」工作区答复或裁定。</p>
      </section>

      <!-- 试写确认 -->
      <section
        v-if="awaitingTrial"
        class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3"
        aria-label="试写确认"
        data-trial-confirm
      >
        <h4 class="text-xs font-semibold text-ink">首章试写已生成，请确认后继续</h4>
        <p class="mt-1 text-xs leading-5 text-ink-secondary">
          可先在下方章节列表审阅首章候选；确认后按规划范围继续，或指定末章缩减任务。
        </p>
        <div class="mt-3 flex flex-wrap items-center gap-2">
          <div class="flex items-center gap-1">
            <Input v-model="trialEnd" class="h-7 w-20" inputmode="numeric" placeholder="末章" data-trial-end />
            <Button variant="outline" size="sm" :disabled="!trialEnd" :loading="busy" data-trial-confirm-scope @click="handleResume(Number(trialEnd) || undefined)">
              缩减到该章
            </Button>
          </div>
          <Button variant="cinnabar" size="sm" :loading="busy" data-trial-confirm-all @click="handleResume()">
            <Play class="size-3.5" />
            确认继续全范围
          </Button>
          <Button variant="ghost" size="sm" :loading="busy" data-trial-pause @click="handlePause()">
            <Pause class="size-3.5" />
            暂停
          </Button>
        </div>
      </section>

      <!-- 任务操作 -->
      <div v-if="can('pause') || can('resume') || can('cancel') || can('retry-step')" class="flex flex-wrap gap-2" data-run-actions>
        <Button v-if="can('pause')" variant="outline" size="sm" :loading="busy" data-run-pause @click="handlePause">
          <Pause class="size-3.5" />
          暂停任务
        </Button>
        <Button v-if="can('resume') && !awaitingTrial" variant="outline" size="sm" :loading="busy" data-run-resume @click="handleResume(undefined)">
          <Play class="size-3.5" />
          继续任务
        </Button>
        <Button
          v-if="can('retry-step') && (detail.chapters.find((c) => c.status === 'NEEDS_ATTENTION')?.ordinal)"
          variant="outline"
          size="sm"
          :loading="retrying"
          data-run-retry-step
          @click="retryStep(detail.chapters.find((c) => c.status === 'NEEDS_ATTENTION')!)"
        >
          <RotateCcw class="size-3.5" />
          重试失败章
        </Button>
        <Button v-if="can('cancel')" variant="ghost" size="sm" :loading="busy" data-run-cancel @click="openCancelConfirm">
          <Ban class="size-3.5" />
          取消任务
        </Button>
      </div>

      <!-- 取消确认：取消为终结态，未确认不调接口 -->
      <section v-if="cancelConfirmOpen" class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-cancel-dialog>
        <h4 class="text-xs font-semibold text-ink">确认取消整书任务？</h4>
        <p class="mt-1 text-xs leading-5 text-ink-secondary">
          取消后不可恢复：未交付与未就绪的章节会作废，已采用的正文保留。之后可在当前确认规划上重新启动。
        </p>
        <div class="mt-2 flex justify-end gap-2">
          <Button variant="ghost" size="sm" data-cancel-dismiss @click="dismissCancelConfirm">继续任务</Button>
          <Button variant="cinnabar" size="sm" :loading="busy" data-cancel-confirm @click="confirmCancel">确认取消</Button>
        </div>
      </section>

      <!-- 已取消：不可恢复，但给出基于当前确认规划的重启出口 -->
      <section v-if="isCancelled" class="rounded border border-mist-line bg-paper/60 p-3" data-run-cancelled>
        <h4 class="text-xs font-semibold text-ink">任务已取消</h4>
        <p class="mt-1 text-xs leading-5 text-ink-secondary">
          已取消任务不可恢复，未交付章节已作废；已采用的正文保留。
        </p>
        <p v-if="!planMatches && confirmedPlanId" class="mt-1 text-xs leading-5 text-cinnabar" data-restart-plan-hint>
          当前确认规划已是第 {{ confirmedPlanVersion }} 版，重新启动将基于当前新版规划。
        </p>
        <div class="mt-2 flex flex-wrap items-center gap-3">
          <span class="text-[10px] text-mist">执行模式</span>
          <label class="flex items-center gap-1.5 text-xs text-ink-secondary">
            <input v-model="restartMode" type="radio" value="WORKFLOW" data-restart-mode-workflow />
            工作流（逐章推进，默认）
          </label>
          <label class="flex items-center gap-1.5 text-xs text-ink-secondary">
            <input v-model="restartMode" type="radio" value="AUTONOMOUS" data-restart-mode-autonomous />
            自主导演
          </label>
        </div>
        <Button class="mt-2 w-full" variant="cinnabar" :loading="creating" data-restart-run @click="handleRestart">
          <RefreshCw class="size-4" />
          基于当前确认规划重新启动
        </Button>
      </section>

      <!-- A6 章末切换模式：来源任务已结束，创建后继并复用已采用前缀 -->
      <section v-if="canSwitchRun" class="rounded border border-mist-line bg-paper/60 p-3" data-switch-run>
        <div v-if="!switchOpen" class="flex flex-wrap items-center gap-2">
          <Button variant="outline" size="sm" data-switch-open @click="openSwitchRun">
            <RefreshCw class="size-3.5" />
            切换模式继续
          </Button>
          <span class="text-[10px] text-mist">已采用章节会复用，新任务从正文前缀之后继续</span>
        </div>
        <div v-else class="space-y-2">
          <p class="text-xs leading-5 text-ink-secondary">
            为剩余章节创建后继任务：已采用章节复用，新起点由后端按正文前缀重算；来源任务将归档为已取代。
          </p>
          <div class="flex flex-wrap gap-3">
            <label class="flex items-center gap-1.5 text-xs text-ink-secondary">
              <input v-model="switchMode" type="radio" value="WORKFLOW" data-switch-mode-workflow />
              工作流
            </label>
            <label class="flex items-center gap-1.5 text-xs text-ink-secondary">
              <input v-model="switchMode" type="radio" value="AUTONOMOUS" data-switch-mode-autonomous />
              自主导演
            </label>
          </div>
          <div class="flex flex-wrap gap-2">
            <Button size="sm" variant="cinnabar" :loading="creating" data-switch-confirm @click="confirmSwitchRun">
              确认切换
            </Button>
            <Button size="sm" variant="ghost" @click="switchOpen = false">取消</Button>
          </div>
        </div>
      </section>

      <!-- 卷末审查（L5） -->
      <section
        v-if="can('review') || volumeReview"
        class="rounded border border-mist-line bg-paper/60 p-3"
        aria-label="卷末审查"
        data-volume-review
      >
        <div class="flex flex-wrap items-center gap-2">
          <h4 class="text-xs font-semibold text-ink">卷末审查</h4>
          <Badge v-if="volumeReview" variant="outline" data-review-status>
            第 {{ volumeReview.version }} 版 · {{ reviewStatusLabel[volumeReview.status] ?? volumeReview.status }}
          </Badge>
          <span v-if="volumeReview && !volumeReview.scopeComplete" class="text-[10px] text-mist">
            仅覆盖本卷一部分（第 {{ volumeReview.startOrdinal }}–{{ volumeReview.endOrdinal }} 章）
          </span>
          <Button
            v-if="can('review') && volumeReview?.status !== 'GENERATING'"
            class="ml-auto"
            variant="outline"
            size="sm"
            :loading="reviewBusy"
            data-review-create
            @click="handleCreateReview"
          >
            <ClipboardCheck class="size-3.5" />
            发起卷末审查
          </Button>
        </div>
        <p v-if="volumeReview?.status === 'GENERATING'" class="mt-2 text-xs text-ink-secondary">审查进行中，完成后自动刷新…</p>
        <p v-else-if="volumeReview?.status === 'FAILED'" class="mt-2 text-xs text-cinnabar" data-review-failed>
          审查失败：{{ volumeReview.failureReason }}
        </p>
        <template v-else-if="volumeReview?.report">
          <p v-if="volumeReview.report.summary" class="mt-2 text-xs leading-5 text-ink-secondary" data-review-summary>
            {{ volumeReview.report.summary }}
          </p>
          <p class="mt-1 text-[10px] text-mist">
            阻断 {{ volumeReview.report.blockingCount }} · 警告 {{ volumeReview.report.warningCount }} · 提示 {{ volumeReview.report.infoCount }}
          </p>
          <ul v-if="reviewIssues.length" class="mt-2 space-y-1.5" data-review-issues>
            <li
              v-for="(issue, index) in reviewIssues"
              :key="index"
              class="rounded border border-mist-line bg-paper px-2 py-1.5"
            >
              <div class="flex flex-wrap items-center gap-1.5">
                <Badge variant="outline" :class="issue.severity === 'BLOCKING' ? 'text-cinnabar' : ''">
                  {{ issue.severity === 'BLOCKING' ? '阻断' : issue.severity === 'WARNING' ? '警告' : '提示' }}
                </Badge>
                <button
                  type="button"
                  class="text-xs font-semibold text-cinnabar underline-offset-2 hover:underline"
                  :data-review-jump="issue.chapterOrdinal"
                  @click="jumpToChapter(issue.chapterOrdinal)"
                >
                  第 {{ issue.chapterOrdinal }} 章
                </button>
                <span class="text-[10px] text-ink-secondary">
                  {{ reviewKindLabel[issue.kind] ?? issue.kind }}
                  <template v-if="issue.relatedOrdinals?.length"> · 关联第 {{ issue.relatedOrdinals.join('、') }} 章</template>
                </span>
                <span class="text-[10px] text-mist">{{ issue.source === 'DETERMINISTIC' ? '确定性预检' : '模型审查' }}</span>
              </div>
              <p class="mt-0.5 text-xs leading-5 text-ink-secondary">{{ issue.description }}</p>
              <blockquote v-if="issue.quote" class="mt-1 border-l-2 border-mist-line pl-2 text-xs leading-5 text-ink-secondary">
                「{{ issue.quote }}」<span v-if="!issue.quoteVerified" class="text-mist">（引文未核实）</span>
              </blockquote>
            </li>
          </ul>
          <p v-else class="mt-2 text-xs text-ink-secondary">未发现问题。</p>
        </template>
        <p v-else class="mt-2 text-xs text-ink-secondary">
          章节就绪后可发起卷末审查：检查跨章冲突、伏笔回收、时间线与计划偏差。
        </p>
      </section>

      <!-- 分卷导航与下一卷入口（L7） -->
      <section v-if="planVolumes.length" aria-label="分卷导航" data-volume-nav>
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
          v-if="nextVolume"
          class="mt-2 w-full"
          variant="cinnabar"
          :loading="creating"
          data-next-volume
          @click="handleStartNextVolume"
        >
          启动下一卷（第 {{ nextVolume.startOrdinal }}–{{ nextVolume.endOrdinal }} 章）
        </Button>
      </section>

      <!-- 章节进度列表 -->
      <section class="mt-2" aria-label="章节进度">
        <div class="flex items-center gap-2">
          <h4 class="text-xs font-semibold text-ink-secondary">章节（{{ detail.chapters.length }}）</h4>
          <span v-if="selectionComplete" class="text-[10px] text-cinnabar" data-selection-hint>
            已选 {{ selectedOrdinals.length }} 章（连续）
          </span>
        </div>
        <div class="mt-2 space-y-1.5">
          <div v-for="chapter in detail.chapters" :key="chapter.chapterKey" class="rounded border border-mist-line bg-paper/60 px-3 py-2" :data-run-chapter-ordinal="chapter.ordinal">
            <div class="flex flex-wrap items-center gap-2">
              <label v-if="adoptable(chapter) && (!firstAdoptableOrdinal || chapter.ordinal >= firstAdoptableOrdinal)" class="flex items-center gap-1.5">
                <input
                  type="checkbox"
                  :checked="selectedOrdinals.includes(chapter.ordinal)"
                  :data-adopt-check="chapter.ordinal"
                  @change="toggleSelect(chapter.ordinal)"
                />
              </label>
              <span class="font-book text-xs font-semibold text-cinnabar">第 {{ chapter.ordinal }} 章</span>
              <Badge variant="outline">
                {{ chapter.status === 'ADOPTED' ? `已采用·v${chapter.adoptedContentRevision}` : statusLabel[chapter.status] ?? chapter.status }}
              </Badge>
              <span class="text-[10px] text-ink-secondary">
                {{ chapter.actualWords ? `${chapter.actualWords}/${chapter.targetWords} 字` : `目标 ${chapter.targetWords} 字` }}
                <template v-if="chapter.candidateId"> · 候选 v{{ chapter.attempt }}</template>
                <template v-if="chapter.qualityMode"> · {{ chapter.qualityMode === 'PRECISE' ? '精确提档' : '精修提档' }}</template>
                <template v-if="chapter.tokensUsed"> · {{ chapter.tokensUsed }} tokens</template>
                <template v-if="chapter.continuityReady"> · 连续性通过</template>
              </span>
              <span v-if="chapter.failureReason" class="text-[10px] text-cinnabar">
                {{ chapter.failureReason }}<template v-if="chapter.retryAt">（稍后可重试）</template>
              </span>
              <div class="ml-auto flex items-center gap-1">
                <!-- 需处理章：重跑 / 提取重试 / 换版重写 -->
                <Button v-if="chapter.status === 'NEEDS_ATTENTION'" variant="ghost" size="sm" :aria-label="`重跑第 ${chapter.ordinal} 章`" :loading="retrying" @click="retryStep(chapter)">
                  <RotateCcw class="size-3.5" />
                </Button>
                <Button v-if="chapter.status === 'NEEDS_ATTENTION' && chapter.candidateId" variant="ghost" size="sm" :aria-label="`重试提取第 ${chapter.ordinal} 章`" :loading="retrying" @click="retryExtraction(chapter)">
                  <RefreshCw class="size-3.5" />
                </Button>
                <Button v-if="adoptable(chapter)" variant="ghost" size="sm" :aria-label="`换版重写第 ${chapter.ordinal} 章`" data-rewrite-open @click="openRewrite(chapter)">
                  重写
                </Button>
                <Button variant="ghost" size="sm" :aria-label="`查看第 ${chapter.ordinal} 章候选`" @click="openChapter(chapter)">
                  <ChevronDown v-if="openOrdinal !== chapter.ordinal" class="size-3.5" />
                  <ChevronUp v-else class="size-3.5" />
                </Button>
              </div>
            </div>

            <!-- 候选正文审阅 -->
            <div v-if="openOrdinal === chapter.ordinal" class="mt-2 border-t border-mist-line pt-2" :data-candidate-view="chapter.ordinal">
              <div v-if="candidateLoading" class="py-4 text-center text-xs text-ink-secondary">候选正文加载中…</div>
              <template v-else-if="candidateText">
                <p v-if="candidateText.continuity?.report?.summary" class="mb-2 rounded bg-cinnabar-wash/50 px-2 py-1 text-xs leading-5 text-ink-secondary" data-candidate-summary>
                  连续性摘要：{{ candidateText.continuity.report.summary }}
                </p>
                <p v-for="warning in candidateText.continuity?.report?.warnings ?? []" :key="warning" class="mb-1 text-xs text-cinnabar">
                  {{ warning }}
                </p>
                <div
                  v-for="check in (candidateText.continuity?.report?.checks ?? []).filter((c) => c.verdict !== 'PASS')"
                  :key="check.checkId ?? check.description"
                  class="mb-1 flex flex-wrap items-center gap-1.5"
                  :data-continuity-check="check.checkId"
                >
                  <span class="text-xs text-cinnabar">
                    {{ check.description }}（{{ check.verdict }}）{{ check.reason ? `：${check.reason}` : '' }}
                  </span>
                  <span v-if="check.adjudicated" class="text-[10px] text-mist">已裁定误报</span>
                  <Button
                    v-else
                    variant="ghost"
                    size="sm"
                    :disabled="!check.checkId"
                    :loading="adjudicating"
                    :data-adjudicate="check.checkId"
                    @click="handleAdjudicate(check.checkId)"
                  >
                    裁定误报
                  </Button>
                </div>
                <pre class="max-h-80 overflow-y-auto whitespace-pre-wrap rounded bg-paper px-3 py-2 font-book text-sm leading-7 text-ink" data-candidate-text>{{ candidateText.text }}</pre>
              </template>
              <div v-else-if="chapter.candidateId == null" class="py-2 text-xs text-ink-secondary">本章尚未生成候选稿。</div>
            </div>
          </div>
        </div>

        <!-- 待裁定汇总：跨章收集 UNKNOWN/未通过判定，一次批量放行 -->
        <div class="mt-3 rounded border border-mist-line p-2" data-pending-checks>
          <div class="flex items-center justify-between gap-2">
            <span class="text-xs text-ink-secondary">待裁定连续性问题</span>
            <Button variant="ghost" size="sm" :loading="scanning" data-scan-issues @click="scanPendingChecks">
              汇总待裁定
            </Button>
          </div>
          <ul v-if="pendingChecks.length" class="mt-1 space-y-1">
            <li
              v-for="check in pendingChecks"
              :key="check.chapterKey + check.checkId"
              class="text-xs leading-5 text-cinnabar"
              :data-pending-check="check.checkId"
            >
              第 {{ check.chapterOrdinal }} 章 · {{ check.description || check.kind }}（{{ check.verdict }}）
              {{ check.reason ? `：${check.reason}` : '' }}
            </li>
            <li class="pt-1">
              <Button
                variant="ghost"
                size="sm"
                :loading="batchAdjudicating"
                data-batch-adjudicate
                @click="adjudicateAllPending"
              >
                {{ confirmingBatch ? `确认全部放行（${pendingChecks.length} 项）` : '全部按误报放行' }}
              </Button>
            </li>
          </ul>
          <p v-else-if="scanned" class="mt-1 text-xs text-mist">没有待裁定项。</p>
        </div>

        <!-- 批量采用 -->
        <Button
          v-if="selectionComplete && selectedOrdinals.length > 0"
          class="mt-3 w-full"
          variant="cinnabar"
          :loading="adopting"
          data-adopt-run
          @click="handleAdopt"
        >
          <Check class="size-4" />
          采用 {{ selectedOrdinals.length }} 章（第 {{ selectedOrdinals[0] }}–{{ selectedOrdinals[selectedOrdinals.length - 1] }} 章）
        </Button>
        <ul v-if="adoptionConflictsList.length" class="mt-2 space-y-1" data-adopt-conflicts>
          <li v-for="(conflict, index) in adoptionConflictsList" :key="index" class="text-xs text-cinnabar">
            {{ conflict.ordinal ? `第 ${conflict.ordinal} 章：` : '' }}{{ conflict.message }}
          </li>
        </ul>
      </section>

      <!-- 换版重写确认 -->
      <div v-if="rewriteState.chapterKey" class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-rewrite-dialog>
        <h4 class="text-xs font-semibold text-ink">换版重写第 {{ rewriteState.ordinal }} 章</h4>
        <p v-if="rewriteState.loaded" class="mt-1 text-xs leading-5 text-ink-secondary">
          重写将作废之后的 {{ rewriteState.laterCount }} 个候选章节卡，后章基于新稿重新生成。
        </p>
        <ul v-if="rewriteState.evidence.length" class="mt-1 space-y-0.5 text-[10px] leading-4 text-ink-secondary" data-rewrite-evidence>
          <li v-for="item in rewriteState.evidence" :key="`${item.ordinal}-${item.reason}`">
            第 {{ item.ordinal }} 章：{{ item.reason }}
          </li>
        </ul>
        <p v-else-if="rewriteState.loaded && rewriteState.conservative" class="mt-1 text-[10px] text-mist">
          暂无依赖证据，按保守范围失效。
        </p>
        <Textarea v-model="rewriteState.reason" class="mt-2" :rows="2" placeholder="重写方向与反馈（如：节奏太拖，直接从冲突爆发写起）" data-rewrite-reason />
        <div class="mt-2 flex justify-end gap-2">
          <Button variant="ghost" size="sm" @click="cancelRewrite">取消</Button>
          <Button variant="cinnabar" size="sm" :disabled="!rewriteState.reason.trim()" :loading="retrying" data-rewrite-confirm @click="confirmRewrite">
            确认重写
          </Button>
        </div>
      </div>
    </div>
  </div>
</template>
