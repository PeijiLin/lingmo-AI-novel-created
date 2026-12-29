<script setup lang="ts">
/**
 * 右栏单章工作台：一次只展开当前选中章。
 * - 章头：当前章 kicker / 标题 / 状态（符号 + 文字）/ 章节目标 + 本章主操作；
 * - 正文：按状态渲染定稿/候选稿/实时进度/排队/卡点/作废，不提前渲染空稿纸；
 * - 审校理由、连续性裁定与本章过程复用统一组件，接口调用全部走页面级 store。
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { AlertTriangle, CircleAlert, Maximize2, Minimize2, RefreshCw, RotateCcw } from 'lucide-vue-next'
import { Button } from '@/components/ui'
import type { RunActivityEvent } from '@/api/wholeBook'
import { useMotionPreference } from '@/composables/useMotionPreference'
import { toast } from '@/composables/useToast'
import {
  adoptable,
  stageLabel,
  useWholeBook,
} from '@/composables/useWholeBookStore'
import { chapterStateVisual, type PlanChapterState } from '@/utils/planProgress'
import ChapterFocusDock from './ChapterFocusDock.vue'
import { getB1Checks, getB2HighIssues, resolveCurrentCandidate } from './ConflictActionPanel.vue'
import ProcessCard from './ProcessCard.vue'
import { injectStudioFocus } from './studioFocus'

const props = withDefaults(defineProps<{
  highlightQuery?: string | null
  highlightSeq?: number
}>(), {
  highlightQuery: null,
  highlightSeq: 0,
})

const emit = defineEmits<{
  (e: 'handle'): void
  (e: 'open-todo'): void
  (e: 'locate'): void
}>()

const { enabled: motionEnabled } = useMotionPreference()

/** 专注阅读上下文由 StudioWorkspace provide；单独挂载组件时为空，不显示专注入口 */
const studioFocus = injectStudioFocus()
const focusMode = computed(() => (studioFocus ? studioFocus.focusMode.value : false))
function toggleFocus() {
  studioFocus?.toggleFocus()
}

const store = useWholeBook()
const {
  bookId,
  runBusy,
  activity,
  planSpine,
  selectedOrdinal,
  openOrdinal,
  candidate,
  candidateLoading,
  chapterActionError,
  conflicts,
  liveDrafts,
  streamState,
  pendingChecks,
} = store

const workbenchRef = ref<HTMLElement | null>(null)
const candidateContainerRef = ref<HTMLElement | null>(null)
const streamTextRef = ref<HTMLElement | null>(null)

const CN_NUM = ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十', '十一', '十二']
const STREAM_STAGE_STEPS = [
  { key: 'planning', label: '规划' },
  { key: 'writing', label: '执笔' },
  { key: 'critic', label: '审校' },
  { key: 'continuity', label: '连续性' },
] as const
const NORMALIZE_STRIP_RE = /[\s\u3000，。！？、；：“”‘’（）()《》【】\[\],.!?;:'"\-—…·]+/g
const STREAM_FOLLOW_THRESHOLD_PX = 48
const EVIDENCE_HIGHLIGHT_MS = 2500
const LOCATE_HINT_MS = 4000

const spineChapter = computed(() => {
  const ordinal = selectedOrdinal.value
  if (ordinal == null) return null
  for (const group of planSpine.value) {
    const hit = group.chapters.find((chapter) => chapter.ordinal === ordinal)
    if (hit) return hit
  }
  return null
})

/** 当前章所属卷组（无卷/合成组没有卷号） */
const spineGroup = computed(() => {
  const ordinal = selectedOrdinal.value
  if (ordinal == null) return null
  return planSpine.value.find((group) => group.chapters.some((chapter) => chapter.ordinal === ordinal)) ?? null
})

const ordinal = computed(() => spineChapter.value?.ordinal ?? selectedOrdinal.value ?? 1)
const title = computed(() => spineChapter.value?.title ?? `第 ${ordinal.value} 章`)
const runChapter = computed(() => spineChapter.value?.runChapter ?? null)
const chapterKey = computed(() => runChapter.value?.chapterKey ?? spineChapter.value?.planCard?.chapterKey ?? null)
const goal = computed(() => {
  const card = spineChapter.value?.planCard
  return card?.objective?.trim() || card?.plotTurn?.trim() || ''
})

/** 任务行真实状态；计划章无任务行时按「待写」呈现 */
const state = computed<PlanChapterState>(() => {
  const chapter = spineChapter.value
  if (!chapter) return 'pending'
  return chapter.operationalState ?? chapter.state
})
const visual = computed(() => chapterStateVisual(state.value))

const kicker = computed(() => {
  let text = `当前章 · 第 ${ordinal.value} 章`
  const group = spineGroup.value
  if (group?.volumeNo != null) {
    const cn = CN_NUM[group.volumeNo - 1] ?? String(group.volumeNo)
    text += `／卷${cn} ${group.title}`
  }
  return text
})

const STATE_PILL_CLASS: Record<PlanChapterState, string> = {
  adopted: 'border border-cinnabar-line bg-cinnabar-wash text-cinnabar',
  ready: 'border border-success/30 bg-success-wash text-success',
  running: 'border border-ink-indigo/25 bg-ink-indigo/10 text-ink-indigo',
  pending: 'border border-mist-line bg-paper text-ink-tertiary',
  blocked: 'border border-warning/30 bg-warning-wash text-warning',
  cancelled: 'border border-mist-line bg-paper text-ink-tertiary',
  outOfPlan: 'border border-mist-line bg-paper text-ink-tertiary',
  outOfRange: 'border border-mist-line bg-paper text-ink-tertiary',
}
const statePillClass = computed(() => STATE_PILL_CLASS[state.value])

/* ---------------- 冲突/审校摘要（章头胶囊与候选稿徽标） ---------------- */

const currentCandidate = computed(() =>
  resolveCurrentCandidate(candidate.value, openOrdinal.value, selectedOrdinal.value),
)
const b1Checks = computed(() => getB1Checks(currentCandidate.value))
const b2HighIssues = computed(() => getB2HighIssues(currentCandidate.value, state.value === 'adopted'))
const unresolvedCheckCount = computed(() => {
  const key = chapterKey.value
  if (currentCandidate.value) {
    const seen = new Set(b1Checks.value.map((check) => check.checkId).filter(Boolean))
    const adjudicated = new Set(
      (currentCandidate.value.continuity?.report?.checks ?? [])
        .filter((check) => check.adjudicated && check.checkId)
        .map((check) => check.checkId as string),
    )
    const extra = key
      ? pendingChecks.value.filter(
        (item) => item.chapterKey === key && !seen.has(item.checkId) && !adjudicated.has(item.checkId),
      ).length
      : 0
    return b1Checks.value.length + extra
  }
  const fromPending = key ? pendingChecks.value.filter((item) => item.chapterKey === key).length : 0
  return Math.max(runChapter.value?.pendingContinuityCount ?? 0, fromPending)
})
const highCount = computed(() => b2HighIssues.value.length)
const showConflictPill = computed(() => unresolvedCheckCount.value > 0 || highCount.value > 0)
const conflictPillText = computed(() => {
  if (unresolvedCheckCount.value > 0 && highCount.value > 0) {
    return `${unresolvedCheckCount.value} 项阻断 · ${highCount.value} 条高优`
  }
  if (unresolvedCheckCount.value > 0) return `${unresolvedCheckCount.value} 项阻断`
  return `${highCount.value} 条高优待看`
})
const conflictPillClass = computed(() => (unresolvedCheckCount.value > 0
  ? 'border-cinnabar-line bg-cinnabar-wash text-cinnabar hover:border-cinnabar'
  : 'border-warning/30 bg-warning-wash text-warning hover:border-warning/60'))

/* ---------------- 段落索引与证据定位 ---------------- */

const candidateParagraphs = computed(() => {
  const text = (candidate.value?.text ?? '').replace(/\[wiki:[^\]\r\n]+\]/g, '')
  if (!text) return []
  return text
    .split(/\r?\n+/)
    .map((line) => line.trimEnd())
    .filter((line) => line.trim().length > 0)
})

const highlightedParagraph = ref<number | null>(null)
const locateHint = ref<string | null>(null)
let highlightTimer: ReturnType<typeof setTimeout> | null = null
let locateHintTimer: ReturnType<typeof setTimeout> | null = null

function clearHighlightTimer() {
  if (highlightTimer !== null) {
    clearTimeout(highlightTimer)
    highlightTimer = null
  }
}

function clearLocateHintTimer() {
  if (locateHintTimer !== null) {
    clearTimeout(locateHintTimer)
    locateHintTimer = null
  }
}

function normalizeText(input: string): string {
  return input.replace(NORMALIZE_STRIP_RE, '').toLowerCase()
}

function findEvidenceParagraphIndex(paragraphs: string[], query: string): number {
  const trimmed = query.trim()
  if (!trimmed || !paragraphs.length) return -1

  const exactIdx = paragraphs.findIndex((p) => p.includes(trimmed))
  if (exactIdx >= 0) return exactIdx

  const normalizedQuery = normalizeText(trimmed)
  if (!normalizedQuery) return -1
  const normalizedParagraphs = paragraphs.map(normalizeText)
  const normIdx = normalizedParagraphs.findIndex((p) => p.includes(normalizedQuery))
  if (normIdx >= 0) return normIdx

  const rawClause = trimmed.slice(0, 16)
  if (rawClause.length >= 2) {
    const clauseIdx = paragraphs.findIndex((p) => p.includes(rawClause))
    if (clauseIdx >= 0) return clauseIdx
  }
  const normClause = normalizedQuery.slice(0, 16)
  if (normClause.length >= 2) {
    const normClauseIdx = normalizedParagraphs.findIndex((p) => p.includes(normClause))
    if (normClauseIdx >= 0) return normClauseIdx
  }
  return -1
}

function scrollChapterTop() {
  const scroller = workbenchRef.value?.closest<HTMLElement>('[data-run-scroll]')
  if (scroller) {
    scroller.scrollTop = 0
    return
  }
  workbenchRef.value?.scrollIntoView?.({
    behavior: motionEnabled.value ? 'smooth' : 'auto',
    block: 'start',
  })
}

function showUnmatchedHint(message: string) {
  clearLocateHintTimer()
  locateHint.value = message
  toast.info('未定位到原句', message)
  locateHintTimer = setTimeout(() => {
    locateHintTimer = null
    locateHint.value = null
  }, LOCATE_HINT_MS)
}

function locateEvidence(query: string): boolean {
  const trimmed = (query ?? '').trim()
  clearHighlightTimer()

  if (!trimmed) {
    highlightedParagraph.value = null
    scrollChapterTop()
    showUnmatchedHint('未在当前稿提供可定位的原句引用，已回到本章开头。')
    return false
  }

  const paragraphs = candidateParagraphs.value
  if (!paragraphs.length) {
    highlightedParagraph.value = null
    scrollChapterTop()
    showUnmatchedHint('当前章暂无可定位的正文内容，已回到本章开头。')
    return false
  }

  const idx = findEvidenceParagraphIndex(paragraphs, trimmed)
  if (idx < 0) {
    highlightedParagraph.value = null
    scrollChapterTop()
    showUnmatchedHint('未在当前稿匹配到对应原句（可能已被改写），已回到本章开头。')
    return false
  }

  clearLocateHintTimer()
  locateHint.value = null
  highlightedParagraph.value = idx
  const target = candidateContainerRef.value?.querySelector<HTMLElement>(`[data-paragraph-index="${idx}"]`)
  target?.scrollIntoView?.({
    behavior: motionEnabled.value ? 'smooth' : 'auto',
    block: 'center',
  })
  highlightTimer = setTimeout(() => {
    highlightTimer = null
    highlightedParagraph.value = null
  }, EVIDENCE_HIGHLIGHT_MS)
  return true
}

watch(
  () => props.highlightSeq ?? 0,
  (seq) => {
    if (seq <= 0) return
    locateEvidence(props.highlightQuery ?? '')
  },
  { flush: 'post' },
)

watch(selectedOrdinal, () => {
  clearHighlightTimer()
  clearLocateHintTimer()
  highlightedParagraph.value = null
  locateHint.value = null
})

defineExpose({ locateEvidence })

/* ---------------- 选中章切换：按候选幂等加载正文 ---------------- */

watch(
  () => [selectedOrdinal.value, runChapter.value?.chapterKey ?? null, runChapter.value?.candidateId ?? null] as const,
  () => {
    const chapter = runChapter.value
    if (!chapter || chapter.candidateId == null) return
    void store.openChapter(chapter)
  },
  { immediate: true },
)

/* ---------------- 本章过程活动：按当前章过滤 ---------------- */

const processEvents = computed<RunActivityEvent[]>(() => {
  const all = activity.value?.events ?? []
  const currentOrdinal = selectedOrdinal.value
  const chapterKey = runChapter.value?.chapterKey
  const scoped = all.filter((event) =>
    (currentOrdinal != null && event.chapterOrdinal === currentOrdinal)
    || (!!chapterKey && !!event.chapterKey && event.chapterKey === chapterKey))
  if (scoped.length) return scoped
  return all.filter((event) => event.chapterOrdinal == null && !event.chapterKey)
})

/* ---------------- 状态数据 ---------------- */

function formatNumber(value: number | null | undefined): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '0'
  return value.toLocaleString('en-US')
}

const candidateRevision = computed(() => candidate.value?.revision ?? runChapter.value?.attempt ?? 1)
const adoptedRevision = computed(() => candidate.value?.revision ?? runChapter.value?.adoptedContentRevision ?? runChapter.value?.attempt ?? 1)
const words = computed(() => runChapter.value?.actualWords ?? 0)
const targetWords = computed(() => runChapter.value?.targetWords ?? 0)

const hasCandidate = computed(() => {
  const chapter = runChapter.value
  return !!chapter && (chapter.candidateId != null || candidate.value != null)
})
const isCheckingContinuity = computed(() => runChapter.value?.status === 'CHECKING_CONTINUITY')
const showDraftCard = computed(() =>
  hasCandidate.value && (['ready', 'adopted', 'blocked'].includes(state.value) || (isCheckingContinuity.value && !hasLiveText.value)))
const showLiveCard = computed(() => state.value === 'running' && (!isCheckingContinuity.value || !hasCandidate.value || hasLiveText.value))
const showPendingCard = computed(() => state.value === 'pending')

const draftTitle = computed(() => {
  if (state.value === 'adopted') return `定稿 · ${title.value}`
  if (state.value === 'blocked') return `候选稿 v${candidateRevision.value} · 待处理`
  return `候选稿 v${candidateRevision.value}`
})

const draftMeta = computed(() => {
  if (state.value === 'adopted') {
    return `定稿 v${adoptedRevision.value} · ${formatNumber(words.value)} 字`
  }
  return `${formatNumber(words.value)} 字 · 目标 ${formatNumber(targetWords.value)} 字`
})

const draftBadge = computed(() => {
  if (state.value === 'adopted') return '已写入正典'
  if (isCheckingContinuity.value) return '连续性检查中…'
  if (state.value === 'blocked') {
    const continuity = candidate.value?.continuity
    if (continuity?.status === 'BLOCKED') return highCount.value ? `${highCount.value} 条 HIGH · 连续性阻断` : '连续性阻断'
    return highCount.value ? `${highCount.value} 条 HIGH` : '待处理'
  }
  if (!candidate.value) return candidateLoading.value ? '审校中…' : '待审校'
  return highCount.value ? `审校完成 · ${highCount.value} 条 HIGH` : '审校完成'
})

const blockedAlertTitle = computed(() => `第 ${ordinal.value} 章「${title.value}」卡点待处理`)
const blockedReason = computed(() => {
  const chapter = runChapter.value
  return chapter?.failureReason
    || candidate.value?.continuity?.failureReason
    || candidate.value?.continuity?.report?.summary
    || '本章处理中断，请重试或去处理卡点。'
})

const cancelledReason = computed(() => runChapter.value?.failureReason || '未交付正文')

const liveDraft = computed(() => {
  const key = chapterKey.value
  if (key && liveDrafts.value[key]) return liveDrafts.value[key]
  return Object.values(liveDrafts.value).find((item) => item.ordinal === ordinal.value) ?? null
})
const rawStage = computed(() => liveDraft.value?.stage ?? runChapter.value?.currentStage ?? activity.value?.current?.stage ?? null)
const hasLiveText = computed(() => state.value === 'running' && !!liveDraft.value && liveDraft.value.text.trim().length > 0)
const liveStageIndex = computed(() => {
  const stage = (rawStage.value ?? '').toUpperCase()
  if (stage === 'PLANNING') return 0
  if (stage === 'WRITING') return 1
  if (stage === 'CRITIC' || stage === 'POLISHING') return 2
  if (stage === 'CONTINUITY') return 3
  return hasLiveText.value ? 1 : 0
})
const liveStreamBadge = computed(() => {
  if (streamState.value === 'reconnecting') return '重连中…'
  if (streamState.value === 'connected') return '实时流'
  return '实时'
})
const liveWords = computed(() => (hasLiveText.value ? (liveDraft.value?.words ?? 0) : words.value))
const liveStage = computed(() => {
  const label = stageLabel(rawStage.value)
  return label === '准备中' ? '准备中' : `${label}中 · 正在生成候选稿`
})
const livePercent = computed(() => {
  const target = targetWords.value
  if (!target || target <= 0) return 0
  return Math.max(0, Math.min(100, Math.round((liveWords.value / target) * 100)))
})

/* ---------------- 流式稿纸智能滚动跟随 ---------------- */

const autoFollow = ref(true)

function scrollStreamToBottom(smooth: boolean) {
  const el = streamTextRef.value
  if (!el) return
  if (smooth && motionEnabled.value && typeof el.scrollTo === 'function') {
    el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' })
  } else {
    el.scrollTop = el.scrollHeight
  }
}

function onStreamScroll() {
  const el = streamTextRef.value
  if (!el) return
  const distance = el.scrollHeight - el.scrollTop - el.clientHeight
  autoFollow.value = distance <= STREAM_FOLLOW_THRESHOLD_PX
}

function resumeStreamFollow() {
  autoFollow.value = true
  scrollStreamToBottom(true)
}

watch(chapterKey, () => {
  autoFollow.value = true
})

watch(
  () => liveDraft.value?.text ?? '',
  (nextText, prevText) => {
    if (!nextText || nextText === prevText || !autoFollow.value) return
    scrollStreamToBottom(false)
  },
  { flush: 'post' },
)

onBeforeUnmount(() => {
  clearHighlightTimer()
  clearLocateHintTimer()
})

const isRetrying = computed(() => runBusy.value === 'retrying')
const isAdopting = computed(() => runBusy.value === 'adopting')
const canAdoptCurrent = computed(() => !!runChapter.value && adoptable(runChapter.value))

/** 当前章的采用冲突（无章号的任务级冲突也显示）；切章后不残留他章冲突 */
const visibleConflicts = computed(() =>
  conflicts.value.filter((c) => c.ordinal == null || runChapter.value == null || c.ordinal === runChapter.value.ordinal))

/* ---------------- 操作 ---------------- */

async function adoptCurrent(): Promise<void> {
  const chapter = runChapter.value
  if (!chapter || !canAdoptCurrent.value || isAdopting.value) return
  await store.adoptChapter(chapter)
}

async function retryCurrent(): Promise<void> {
  const chapter = runChapter.value
  if (!chapter || isRetrying.value) return
  if (chapter.candidateId != null) await store.retryExtraction(chapter)
  else await store.retryStep(chapter)
}

function rewriteCurrent(): void {
  const chapter = runChapter.value
  if (!chapter) return
  void store.openRewrite(chapter)
}

function handleBlocked(): void {
  emit('open-todo')
  emit('handle')
}
</script>

<template>
  <article v-if="spineChapter" ref="workbenchRef" class="pb-8" data-chapter-workbench>
    <!-- 卡点提醒：失败/冲突原因 + 去处理 / 重试本章 -->
    <section
      v-if="state === 'blocked'"
      class="mb-4 flex flex-wrap items-start gap-2.5 rounded-lg border border-cinnabar-line bg-cinnabar-wash px-3.5 py-3"
      role="alert"
      data-blocked-alert
    >
      <span
        class="mt-0.5 inline-flex size-5 shrink-0 items-center justify-center rounded-full bg-cinnabar text-caption font-bold text-white"
        aria-hidden="true"
      >!</span>
      <div class="min-w-0 flex-1">
        <h3 class="text-xs font-semibold leading-5 text-cinnabar">{{ blockedAlertTitle }}</h3>
        <p class="mt-0.5 max-w-[560px] text-caption leading-5 text-ink-secondary">{{ blockedReason }}</p>
      </div>
      <div class="ml-auto flex shrink-0 flex-wrap items-center justify-end gap-1.5">
        <Button variant="outline" size="sm" data-blocked-handle @click="handleBlocked">去处理</Button>
        <Button
          variant="outline"
          size="sm"
          :loading="isRetrying"
          data-blocked-retry
          @click="retryCurrent"
        >
          <RotateCcw class="size-3.5" />
          重试本章
        </Button>
      </div>
    </section>

    <!-- 章头：sticky（随稿纸滚动固定）kicker + 标题 + 状态 + 目标 + 专注入口 + 本章主操作 -->
    <header class="sticky top-0 z-10 -mx-4 mb-4 flex flex-wrap items-start gap-4 bg-paper px-4 pb-3 pt-4" data-chapter-head>
      <div class="min-w-0">
        <p class="mb-1 text-caption tracking-wide text-ink-tertiary" data-chapter-kicker>{{ kicker }}</p>
        <div class="flex flex-wrap items-center gap-2.5">
          <h2
            class="font-book text-2xl font-bold leading-snug tracking-wide text-ink"
            :class="state === 'cancelled' ? 'text-ink-tertiary line-through' : ''"
            tabindex="-1"
            data-chapter-title
          >
            {{ title }}
          </h2>
          <span
            class="inline-flex items-center gap-1 whitespace-nowrap rounded-full px-2 py-0.5 text-caption font-bold"
            :class="statePillClass"
            data-chapter-state-pill
          >
            {{ visual.symbol }} {{ visual.text }}
          </span>
          <button
            v-if="showConflictPill"
            type="button"
            class="inline-flex items-center gap-1 whitespace-nowrap rounded-full border px-2 py-0.5 text-caption font-semibold transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            :class="conflictPillClass"
            data-header-conflict-pill
            @click="emit('open-todo')"
          >
            <AlertTriangle v-if="unresolvedCheckCount > 0" class="size-3 shrink-0" aria-hidden="true" />
            <CircleAlert v-else class="size-3 shrink-0" aria-hidden="true" />
            <span>{{ conflictPillText }}</span>
          </button>
        </div>
        <p v-if="goal" class="mt-1.5 text-caption leading-5 text-ink-tertiary" data-chapter-goal>
          <b class="font-semibold text-ink-secondary">章节目标</b>　{{ goal }}
        </p>
      </div>

      <button
        v-if="studioFocus"
        type="button"
        class="ml-auto inline-flex shrink-0 items-center gap-1.5 rounded-md border border-mist-line bg-paper-surface px-2.5 py-1.5 text-xs font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        :aria-pressed="focusMode ? 'true' : undefined"
        :aria-label="focusMode ? '退出专注阅读' : '专注阅读'"
        :title="focusMode ? '退出专注阅读（Esc）' : '专注阅读：收起左右栏，只留正文'"
        data-focus-toggle
        @click="toggleFocus"
      >
        <component :is="focusMode ? Minimize2 : Maximize2" class="size-3.5" aria-hidden="true" />
        <span class="hidden sm:inline">{{ focusMode ? '退出专注 Esc' : '专注' }}</span>
      </button>

      <div
        v-if="runChapter && (state === 'ready' || state === 'adopted' || state === 'blocked')"
        class="flex shrink-0 flex-wrap items-center justify-end gap-2 pt-0.5 sm:pt-3.5"
      >
        <RouterLink
          v-if="state === 'adopted'"
          :to="`/creator/${bookId}`"
          class="inline-flex h-7 items-center gap-1.5 rounded-md border border-mist-line bg-paper-surface px-2.5 text-xs font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          data-action-open-creator
        >
          在创作台打开
        </RouterLink>
        <Button
          v-if="state === 'ready' || state === 'adopted' || state === 'blocked'"
          variant="outline"
          size="sm"
          data-action-rewrite
          @click="rewriteCurrent"
        >
          换版重写
        </Button>
        <Button
          v-if="state === 'ready'"
          variant="cinnabar"
          size="sm"
          :disabled="!canAdoptCurrent"
          :loading="isAdopting"
          data-action-adopt
          @click="adoptCurrent"
        >
          采用 AI 稿
        </Button>
      </div>
    </header>

    <!-- 内联错误：留在当前章，不跳走 -->
    <p
      v-if="chapterActionError"
      class="mb-4 rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-xs leading-5 text-cinnabar"
      role="alert"
      data-chapter-error
    >
      {{ chapterActionError }}
    </p>

    <!-- 采用冲突（40900）：与内联错误同级展示，不静默失败 -->
    <ul
      v-if="visibleConflicts.length"
      class="mb-4 space-y-1 rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2"
      data-adopt-conflicts
    >
      <li v-for="(conflict, index) in visibleConflicts" :key="index" class="text-xs leading-5 text-cinnabar">
        {{ conflict.ordinal ? `第 ${conflict.ordinal} 章：` : '' }}{{ conflict.message }}
      </li>
    </ul>

    <!-- 证据未命中/空引用提示（不阻塞阅读） -->
    <p
      v-if="locateHint"
      class="mb-3 rounded-md border border-warning/30 bg-warning-wash px-3 py-2 text-caption leading-5 text-warning"
      role="status"
      data-locate-hint
    >
      {{ locateHint }}
    </p>

    <div class="space-y-3.5">
      <!-- 定稿 / 候选稿 -->
      <section
        v-if="showDraftCard"
        class="overflow-hidden rounded-lg border border-mist-line bg-paper-surface shadow-card"
        data-draft-card
      >
        <header class="flex flex-wrap items-center gap-2.5 border-b border-mist-line px-4 py-2.5">
          <div class="min-w-0">
            <h3 class="text-xs font-semibold text-ink">{{ draftTitle }}</h3>
            <p class="mt-0.5 text-caption text-ink-tertiary" data-draft-meta>{{ draftMeta }}</p>
          </div>
          <span class="ml-auto text-caption text-ink-tertiary" data-draft-badge>{{ draftBadge }}</span>
        </header>
        <div v-if="candidateLoading && !candidate" class="px-4 py-6 text-center text-xs text-ink-secondary">
          候选正文加载中…
        </div>
        <div
          v-else-if="candidate"
          ref="candidateContainerRef"
          class="space-y-4 bg-paper-surface px-6 py-7 font-read text-body-lg leading-[1.95] tracking-[0.01em] text-ink sm:px-8"
          data-candidate-text
        >
          <p
            v-for="(paragraph, index) in candidateParagraphs"
            :key="index"
            :data-paragraph-index="index"
            :data-evidence-highlighted="highlightedParagraph === index ? 'true' : undefined"
            class="rounded-sm px-2 py-0.5 -mx-2 whitespace-pre-wrap"
            :class="highlightedParagraph === index
              ? (motionEnabled ? 'bg-warning-wash ring-1 ring-warning/30 transition-colors duration-300' : 'bg-warning-wash ring-1 ring-warning/30')
              : ''"
          >{{ paragraph }}</p>
        </div>
        <p v-else class="px-4 py-6 text-center text-xs text-ink-secondary">候选正文暂未加载。</p>
        <footer
          v-if="state === 'adopted'"
          class="flex items-center gap-2 border-t border-success/20 bg-success-wash px-4 py-2.5 text-caption text-success"
          data-adopted-note
        >
          <span aria-hidden="true">✓</span>
          已采用并写入正典，章节摘要与知识库已同步
        </footer>
      </section>

      <!-- 实时稿纸 / 进度卡：有流式正文时展示稿纸与四步阶段条，无正文时保持骨架态 -->
      <section
        v-if="showLiveCard"
        class="relative overflow-hidden rounded-lg border border-mist-line bg-paper-surface"
        :class="hasLiveText ? 'shadow-card' : ''"
        data-live-card
      >
        <header class="flex flex-wrap items-center gap-2 border-b border-mist-line px-4 py-2.5">
          <h3 class="text-xs font-semibold text-ink">
            {{ hasLiveText ? '实时稿纸 · 生成中' : '写作中 · 候选稿尚未生成' }}
          </h3>
          <span class="ml-auto text-caption text-ink-tertiary">{{ liveStreamBadge }}</span>
        </header>
        <div v-if="hasLiveText" class="bg-paper-surface">
          <div class="flex flex-wrap items-center justify-between gap-2 border-b border-mist-line bg-paper px-5 py-3">
            <ol class="flex flex-wrap items-center gap-1.5" aria-label="生成阶段" data-live-stage-steps>
              <li
                v-for="(step, idx) in STREAM_STAGE_STEPS"
                :key="step.key"
                :data-stage-step="step.key"
                :data-stage-state="idx < liveStageIndex ? 'done' : idx === liveStageIndex ? 'active' : 'pending'"
                class="inline-flex items-center gap-1 rounded-full border px-2 py-0.5 text-caption"
                :class="idx < liveStageIndex
                  ? 'border-success/30 bg-success-wash text-success font-medium'
                  : idx === liveStageIndex
                    ? 'border-ink-indigo/30 bg-ink-indigo/10 text-ink-indigo font-semibold'
                    : 'border-mist-line bg-paper-surface text-ink-tertiary'"
              >
                <span aria-hidden="true">{{ idx < liveStageIndex ? '✓' : idx === liveStageIndex ? '●' : '○' }}</span>
                <span>{{ step.label }}</span>
              </li>
            </ol>
            <p class="text-caption tabular-nums text-ink-tertiary" data-live-meta>
              {{ formatNumber(liveWords) }}<template v-if="targetWords > 0"> / {{ formatNumber(targetWords) }}</template> 字
            </p>
          </div>
          <div
            ref="streamTextRef"
            class="max-h-[min(60vh,560px)] overflow-y-auto whitespace-pre-wrap px-6 py-6 font-read text-body-lg leading-[1.95] tracking-[0.01em] text-ink sm:px-8"
            data-live-stream-text
            @scroll="onStreamScroll"
          >{{ (liveDraft?.text ?? '').replace(/\[wiki:[^\]\r\n]+\]/g, '') }}<span
            class="ml-0.5 inline-block h-[1.05em] w-[2px] translate-y-[0.15em] bg-cinnabar/80 align-baseline"
            :class="motionEnabled ? 'motion-safe:animate-pulse' : ''"
            aria-hidden="true"
            data-live-caret
          /></div>
          <div
            v-if="!autoFollow"
            class="pointer-events-none absolute inset-x-0 bottom-3 flex justify-center"
          >
            <button
              type="button"
              class="pointer-events-auto inline-flex items-center gap-1 rounded-full border border-ink-indigo/30 bg-paper-surface px-3 py-1 text-caption font-semibold text-ink-indigo shadow-overlay transition-colors hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              data-stream-follow-resume
              @click="resumeStreamFollow"
            >
              回到底部继续跟随 ↓
            </button>
          </div>
        </div>
        <div v-else class="bg-paper px-5 py-4">
          <p class="flex items-center gap-2 text-xs font-semibold text-ink-indigo" data-live-stage>
            <span class="size-2 rounded-full bg-cinnabar motion-safe:animate-pulse" aria-hidden="true"></span>
            {{ liveStage }}
          </p>
          <div
            class="mt-3 h-1 max-w-[360px] overflow-hidden rounded-sm bg-mist-line"
            role="progressbar"
            aria-label="本章生成进度"
            aria-valuemin="0"
            aria-valuemax="100"
            :aria-valuenow="livePercent"
          >
            <div class="h-full rounded-sm bg-ink-indigo transition-[width]" :style="{ width: `${livePercent}%` }"></div>
          </div>
          <p class="mt-2 text-caption tabular-nums text-ink-tertiary" data-live-meta>
            {{ formatNumber(words) }} / {{ formatNumber(targetWords) }} 字
          </p>
          <div class="mt-4 grid gap-2.5" aria-hidden="true" data-live-skeleton>
            <span class="block h-2.5 w-[86%] rounded-sm bg-mist-line/60 motion-safe:animate-pulse"></span>
            <span class="block h-2.5 w-[96%] rounded-sm bg-mist-line/60 motion-safe:animate-pulse"></span>
            <span class="block h-2.5 w-[72%] rounded-sm bg-mist-line/60 motion-safe:animate-pulse"></span>
            <span class="block h-2.5 w-[58%] rounded-sm bg-mist-line/60 motion-safe:animate-pulse"></span>
          </div>
        </div>
      </section>

      <!-- 待写/排队：不渲染空稿纸与操作入口 -->
      <section
        v-if="showPendingCard"
        class="flex items-start gap-3.5 rounded-lg border border-mist-line bg-paper-surface px-5 py-6"
        data-pending-card
      >
        <span
          class="inline-flex size-9 shrink-0 items-center justify-center rounded-full border border-dashed border-mist-line text-base text-ink-tertiary"
          aria-hidden="true"
        >○</span>
        <div class="min-w-0">
          <h3 class="text-xs font-semibold text-ink">第 {{ ordinal }} 章尚未开始</h3>
          <p class="mt-1 max-w-[560px] text-caption leading-6 text-ink-tertiary">
            排队中 · 前序章节完成后自动开始。这里不会提前渲染空稿纸，也不提供采用或重写入口。
          </p>
        </div>
      </section>

      <!-- 作废说明 -->
      <section
        v-if="state === 'cancelled'"
        class="rounded-lg border border-mist-line bg-paper-surface px-4 py-3.5"
        data-cancelled-card
      >
        <h3 class="text-xs font-semibold text-ink">第 {{ ordinal }} 章已作废</h3>
        <p class="mt-1 text-caption leading-6 text-ink-secondary">
          作废原因：{{ cancelledReason }}。任务取消后未交付章节不再提供采用、重写或重试。
        </p>
      </section>

      <!-- 本章过程：复用统一 InkTrace，默认最近 4 步，可展开完整步骤 -->
      <ProcessCard
        v-if="processEvents.length && state !== 'pending' && state !== 'cancelled'"
        :events="processEvents"
        :running="state === 'running'"
      />
    </div>

    <!-- 专注阅读浮动坞：上一章 / 章目 / 下一章 ＋ 换版重写 / 采用 -->
    <ChapterFocusDock
      v-if="focusMode && runChapter"
      :can-adopt="state === 'ready' && canAdoptCurrent"
      :adopting="isAdopting"
      @locate="emit('locate')"
      @rewrite="rewriteCurrent"
      @adopt="adoptCurrent"
    />
  </article>
  <p v-else class="text-xs text-ink-secondary" data-chapter-workbench-empty>
    <RefreshCw class="mr-1 inline size-3.5" aria-hidden="true" />
    暂无可展示的章节。
  </p>
</template>
