<script setup lang="ts">
/**
 * 右栏单章工作台：一次只展开当前选中章。
 * - 章头：当前章 kicker / 标题 / 状态（符号 + 文字）/ 章节目标 + 本章主操作；
 * - 正文：按状态渲染定稿/候选稿/实时进度/排队/卡点/作废，不提前渲染空稿纸；
 * - 审校理由、连续性裁定与本章过程复用统一组件，接口调用全部走页面级 store。
 */
import { computed, watch } from 'vue'
import { Maximize2, Minimize2, RefreshCw, RotateCcw } from 'lucide-vue-next'
import { Button } from '@/components/ui'
import type { ReviewIssue } from '@/api/types'
import type { RunActivityEvent } from '@/api/wholeBook'
import {
  adoptable,
  stageLabel,
  useWholeBook,
} from '@/composables/useWholeBookStore'
import { chapterStateVisual, type PlanChapterState } from '@/utils/planProgress'
import ChapterFocusDock from './ChapterFocusDock.vue'
import ProcessCard from './ProcessCard.vue'
import ReviewReasons from './ReviewReasons.vue'
import { injectStudioFocus } from './studioFocus'

const emit = defineEmits<{ (e: 'handle'): void; (e: 'locate'): void }>()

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
  candidate,
  candidateLoading,
  chapterActionError,
  conflicts,
} = store

const CN_NUM = ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十', '十一', '十二']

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

/* ---------------- 审校原因摘要（候选稿徽标用） ---------------- */

function reviewIssuesOf(review: unknown): ReviewIssue[] {
  if (!review || typeof review !== 'object') return []
  const raw = (review as { issues?: unknown }).issues
  if (!Array.isArray(raw)) return []
  return raw.filter((item): item is ReviewIssue => !!item && typeof item === 'object')
}

const reviewIssues = computed(() => reviewIssuesOf(candidate.value?.review))
const highCount = computed(() => reviewIssues.value.filter((issue) => issue.severity === 'HIGH').length)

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
const showDraftCard = computed(() =>
  hasCandidate.value && ['ready', 'adopted', 'blocked'].includes(state.value))
const showLiveCard = computed(() => state.value === 'running')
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

const rawStage = computed(() => runChapter.value?.currentStage ?? activity.value?.current?.stage ?? null)
const liveStage = computed(() => {
  const label = stageLabel(rawStage.value)
  return label === '准备中' ? '准备中' : `${label}中 · 正在生成候选稿`
})
const livePercent = computed(() => {
  const target = targetWords.value
  if (!target || target <= 0) return 0
  return Math.max(0, Math.min(100, Math.round((words.value / target) * 100)))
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
  emit('handle')
}
</script>

<template>
  <article v-if="spineChapter" class="pb-8" data-chapter-workbench>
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
        <pre
          v-else-if="candidate"
          class="whitespace-pre-wrap bg-paper-surface px-6 py-7 font-read text-body-lg leading-[1.95] tracking-[0.01em] text-ink sm:px-8"
          data-candidate-text
        >{{ candidate.text }}</pre>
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

      <!-- 审校理由 + 连续性裁定 -->
      <ReviewReasons
        v-if="candidate"
        :review="candidate.review"
        :continuity="candidate.continuity ?? null"
      />

      <!-- 实时进度卡：运行中不渲染空稿纸与采用/重写入口 -->
      <section
        v-if="showLiveCard"
        class="overflow-hidden rounded-lg border border-mist-line bg-paper-surface"
        data-live-card
      >
        <header class="flex flex-wrap items-center gap-2 border-b border-mist-line px-4 py-2.5">
          <h3 class="text-xs font-semibold text-ink">写作中 · 候选稿尚未生成</h3>
          <span class="ml-auto text-caption text-ink-tertiary">实时</span>
        </header>
        <div class="bg-paper px-5 py-4">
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
