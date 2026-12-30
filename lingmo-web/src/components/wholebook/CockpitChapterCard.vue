<script setup lang="ts">
/**
 * 整书驾驶舱 · 单章进度卡：
 * - 纸墨 2.0 语义微晕底卡（常规纸白面、卡点/连续性阻断暖红晕、范围外静音灰态）；
 * - 双通道状态胶囊（符号 + 中文标签）、四阶段迷你步进条（规划/执笔/审校/连续性）、字数进度与冲突微徽章；
 * - 流式写作时自动剥离 [wiki:...] 标记并展示末尾实时片段与脉冲光标；
 * - 行内操作统一走 @click.stop，绝不使用朱砂实心主按钮。
 */
import { computed } from 'vue'
import type { BookRunChapter } from '@/api/wholeBook'
import { Button } from '@/components/ui'
import { adoptable } from '@/composables/useWholeBookStore'
import type { LiveChapterDraft } from '@/composables/useWholeBookStream'
import type { PlanChapterTone, PlanSpineChapter } from '@/utils/planProgress'

type MiniStageKey = 'planning' | 'writing' | 'critic' | 'continuity'
type MiniStageState = 'done' | 'active' | 'blocked' | 'pending'

interface MiniStageStep {
  key: MiniStageKey
  label: string
  state: MiniStageState
  symbol: string
}

const props = withDefaults(defineProps<{
  index: number
  chapter: PlanSpineChapter
  liveDraft?: LiveChapterDraft | null
  selected?: boolean
  adopting?: boolean
  retrying?: boolean
}>(), {
  liveDraft: null,
  selected: false,
  adopting: false,
  retrying: false,
})

const emit = defineEmits<{
  inspect: [ordinal: number]
  'handle-conflict': [ordinal: number]
  adopt: [chapter: BookRunChapter]
  rewrite: [chapter: BookRunChapter]
}>()

const WIKI_MARKER_RE = /\[wiki:[^\]\r\n]+\]/g
const LIVE_SNIPPET_MAX_CHARS = 100
const REWRITABLE_STATUSES = new Set(['READY', 'ADOPTED', 'NEEDS_ATTENTION'])
const RUNNING_STATUSES = new Set(['RUNNING', 'CHECKING_CONTINUITY', 'RETRY_WAIT'])

const TONE_BADGE_CLASS: Record<PlanChapterTone, string> = {
  cinnabar: 'border border-cinnabar-line bg-cinnabar-wash text-cinnabar',
  success: 'border border-success/30 bg-success-wash text-success',
  indigo: 'border border-ink-indigo/25 bg-ink-indigo/10 text-ink-indigo',
  warning: 'border border-warning/30 bg-warning-wash text-warning',
  muted: 'border border-mist-line bg-paper text-ink-tertiary',
}

const STAGE_DEFS: ReadonlyArray<{ key: MiniStageKey; label: string }> = [
  { key: 'planning', label: '规划' },
  { key: 'writing', label: '执笔' },
  { key: 'critic', label: '审校' },
  { key: 'continuity', label: '连续性' },
]

const STAGE_STATE_CLASS: Record<MiniStageState, string> = {
  done: 'text-success',
  active: 'font-semibold text-ink-indigo',
  blocked: 'font-semibold text-cinnabar',
  pending: 'text-ink-tertiary',
}

function stripWiki(text: string): string {
  return text.replace(WIKI_MARKER_RE, '')
}

function formatNumber(value: number | null | undefined): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '0'
  return value.toLocaleString('en-US')
}

function stageSymbol(state: MiniStageState): string {
  if (state === 'done') return '✓'
  if (state === 'active') return '●'
  if (state === 'blocked') return '!'
  return '○'
}

function stageIndexFromName(raw: string | null | undefined): number {
  const upper = (raw ?? '').toUpperCase()
  if (upper === 'PLANNING') return 0
  if (upper === 'WRITING') return 1
  if (upper === 'CRITIC' || upper === 'POLISHING') return 2
  if (upper === 'CONTINUITY') return 3
  return -1
}

const runChapter = computed(() => props.chapter.runChapter)
const selectable = computed(() => props.chapter.selectable)
const seqText = computed(() => String(props.index + 1).padStart(2, '0'))
const pendingContinuityCount = computed(() => runChapter.value?.pendingContinuityCount ?? 0)
const highReviewIssueCount = computed(() => runChapter.value?.highReviewIssueCount ?? 0)

const isBlocked = computed(() => {
  if (!selectable.value) return false
  const status = runChapter.value?.status
  return status === 'NEEDS_ATTENTION'
    || props.chapter.operationalState === 'blocked'
    || pendingContinuityCount.value > 0
})

const isRunning = computed(() => {
  if (!selectable.value) return false
  const status = runChapter.value?.status
  return (status != null && RUNNING_STATUSES.has(status))
    || props.chapter.operationalState === 'running'
})

const cardSurfaceClass = computed(() => {
  if (!selectable.value) {
    return 'cursor-not-allowed border-mist-line bg-paper/65 opacity-60'
  }
  if (isBlocked.value) {
    return 'cursor-pointer border-cinnabar-line/70 bg-cinnabar-wash/35 hover:border-cinnabar-line hover:shadow-card'
  }
  return 'cursor-pointer border-mist-line bg-paper-surface hover:border-ink-indigo/40 hover:shadow-card'
})

const statusPillClass = computed(() => TONE_BADGE_CLASS[props.chapter.tone])

const cleanedLiveText = computed(() => {
  if (!isRunning.value || !props.liveDraft?.text) return ''
  return stripWiki(props.liveDraft.text).trim()
})

const hasLiveStreamingText = computed(() => cleanedLiveText.value.length > 0)

const snippetText = computed(() => {
  if (!selectable.value) return '不在本次任务范围'
  if (hasLiveStreamingText.value) {
    const raw = cleanedLiveText.value
    return raw.length > LIVE_SNIPPET_MAX_CHARS ? `…${raw.slice(-LIVE_SNIPPET_MAX_CHARS)}` : raw
  }
  const card = props.chapter.planCard
  const fallback = card?.objective?.trim() || card?.plotTurn?.trim() || '点击审阅查看本章正文与过程'
  return stripWiki(fallback)
})

const targetWords = computed(() => runChapter.value?.targetWords ?? props.chapter.planCard?.targetWords ?? 0)

const displayWords = computed(() => {
  if (isRunning.value && props.liveDraft && props.liveDraft.words > 0) {
    return props.liveDraft.words
  }
  return runChapter.value?.actualWords ?? 0
})

const wordsLabel = computed(() => {
  if (targetWords.value > 0) {
    return `${formatNumber(displayWords.value)} / ${formatNumber(targetWords.value)} 字`
  }
  return `${formatNumber(displayWords.value)} 字`
})

const progressPercent = computed(() => {
  if (targetWords.value <= 0) return 0
  return Math.max(0, Math.min(100, Math.round((displayWords.value / targetWords.value) * 100)))
})

const progressBarClass = computed(() => {
  if (!selectable.value) return 'bg-mist'
  if (isBlocked.value) return 'bg-cinnabar/80'
  if (props.chapter.operationalState === 'adopted') return 'bg-cinnabar'
  if (props.chapter.operationalState === 'ready') return 'bg-success'
  if (isRunning.value) return 'bg-ink-indigo'
  return 'bg-mist'
})

const stageSteps = computed<MiniStageStep[]>(() => {
  const ch = runChapter.value
  const rawStage = ch?.status === 'CHECKING_CONTINUITY'
    ? 'CONTINUITY'
    : (props.liveDraft?.stage ?? ch?.currentStage ?? null)
  const explicitIdx = stageIndexFromName(rawStage)

  const stateFor = (idx: number): MiniStageState => {
    if (!selectable.value || !ch || ch.status === 'PENDING' || ch.status === 'CANCELLED') {
      return 'pending'
    }
    if (ch.status === 'READY' || ch.status === 'ADOPTED') {
      if (idx < 3) return 'done'
      if (ch.continuityReady) return 'done'
      return (ch.pendingContinuityCount ?? 0) > 0 ? 'blocked' : 'pending'
    }
    if (RUNNING_STATUSES.has(ch.status)) {
      const activeIdx = explicitIdx >= 0 ? explicitIdx : (hasLiveStreamingText.value ? 1 : 0)
      if (idx < activeIdx) return 'done'
      if (idx === activeIdx) return 'active'
      return 'pending'
    }
    if (ch.status === 'NEEDS_ATTENTION') {
      let blockedIdx = explicitIdx
      if (blockedIdx < 0) {
        blockedIdx = (ch.pendingContinuityCount ?? 0) > 0 || (ch.actualWords ?? 0) > 0 ? 3 : 1
      }
      if (idx < blockedIdx) return 'done'
      if (idx === blockedIdx) return 'blocked'
      return 'pending'
    }
    return 'pending'
  }

  return STAGE_DEFS.map((def, idx) => {
    const state = stateFor(idx)
    return {
      key: def.key,
      label: def.label,
      state,
      symbol: stageSymbol(state),
    }
  })
})

const canAdopt = computed(() => Boolean(selectable.value && runChapter.value && adoptable(runChapter.value)))
const canRewrite = computed(() => Boolean(selectable.value && runChapter.value && REWRITABLE_STATUSES.has(runChapter.value.status)))

function onCardClick() {
  if (!selectable.value) return
  emit('inspect', props.chapter.ordinal)
}
</script>

<template>
  <article
    class="flex flex-col gap-3 rounded-lg border p-4 transition-all duration-150"
    :class="[cardSurfaceClass, props.selected && selectable ? 'ring-1 ring-ink-indigo/40' : '']"
    :tabindex="selectable ? 0 : undefined"
    :aria-disabled="!selectable ? 'true' : undefined"
    :aria-label="chapter.ariaLabel"
    :data-cockpit-card="chapter.ordinal"
    @click="onCardClick"
    @keydown.enter.self="onCardClick"
  >
    <!-- 顶行：连续两位序号 + 章节标题 + 双通道状态胶囊 -->
    <header class="flex items-start justify-between gap-2">
      <div class="flex min-w-0 items-baseline gap-2">
        <span class="shrink-0 font-mono text-caption font-semibold tabular-nums text-ink-tertiary">
          {{ seqText }}
        </span>
        <h3 class="truncate font-book text-body-sm font-semibold text-ink">
          {{ stripWiki(chapter.title) }}
        </h3>
      </div>
      <span
        class="inline-flex shrink-0 items-center gap-1 rounded-full px-2 py-0.5 text-caption font-medium whitespace-nowrap"
        :class="statusPillClass"
        data-card-status
      >
        <span aria-hidden="true">{{ chapter.symbol }}</span>{{ ' ' }}<span>{{ chapter.text }}</span>
      </span>
    </header>

    <!-- 四阶段迷你步进条 -->
    <ol class="flex flex-wrap items-center gap-2 text-caption" aria-label="章节阶段">
      <li
        v-for="step in stageSteps"
        :key="step.key"
        class="inline-flex items-center gap-1"
        :class="STAGE_STATE_CLASS[step.state]"
        :data-card-stage="step.key"
        :data-stage-state="step.state"
      >
        <span aria-hidden="true">{{ step.symbol }}</span>{{ ' ' }}<span>{{ step.label }}</span>
      </li>
    </ol>

    <!-- 字数进度条与冲突/高优微徽章 -->
    <div class="flex flex-col gap-1.5">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <span class="font-mono text-caption tabular-nums text-ink-secondary" data-card-words>
          {{ wordsLabel }}
        </span>
        <div
          v-if="selectable && (pendingContinuityCount > 0 || highReviewIssueCount > 0)"
          class="flex flex-wrap items-center gap-1.5"
        >
          <span
            v-if="pendingContinuityCount > 0"
            class="inline-flex items-center gap-1 rounded-sm border border-cinnabar-line bg-cinnabar-wash px-1.5 py-0.5 text-caption font-medium tabular-nums text-cinnabar"
            data-card-continuity-badge
          >
            ! {{ pendingContinuityCount }} 项阻断
          </span>
          <span
            v-if="highReviewIssueCount > 0"
            class="inline-flex items-center gap-1 rounded-sm border border-warning/30 bg-warning-wash px-1.5 py-0.5 text-caption font-medium tabular-nums text-warning"
            data-card-review-badge
          >
            ! {{ highReviewIssueCount }} 条高优
          </span>
        </div>
      </div>
      <div class="h-1.5 w-full overflow-hidden rounded-full bg-paper" aria-hidden="true">
        <div
          class="h-full rounded-full transition-all duration-200"
          :class="progressBarClass"
          :style="{ width: `${progressPercent}%` }"
        />
      </div>
    </div>

    <!-- 摘要 / 实时流式片段 -->
    <p
      class="min-h-[2.4rem] text-caption leading-relaxed"
      :class="hasLiveStreamingText ? 'break-words font-read text-ink' : 'line-clamp-2 text-ink-secondary'"
      data-card-snippet
    >
      {{ snippetText }}<span
        v-if="hasLiveStreamingText"
        class="ml-0.5 inline-block h-[1em] w-[2px] translate-y-[0.12em] bg-cinnabar/80 align-baseline motion-safe:animate-pulse"
        aria-hidden="true"
        data-card-live-caret
      />
    </p>

    <!-- 底行：行内快捷操作（范围外章隐藏） -->
    <footer
      v-if="selectable"
      class="mt-auto flex flex-wrap items-center justify-end gap-1.5 border-t border-mist-line/60 pt-2.5"
    >
      <Button
        variant="ghost"
        size="sm"
        class="h-7 px-2.5 text-caption"
        :data-card-inspect="chapter.ordinal"
        @click.stop="emit('inspect', chapter.ordinal)"
      >
        审阅正文
      </Button>
      <Button
        v-if="isBlocked"
        variant="outline"
        size="sm"
        class="h-7 border-cinnabar-line px-2.5 text-caption text-cinnabar hover:bg-cinnabar-wash"
        :data-card-conflict="chapter.ordinal"
        @click.stop="emit('handle-conflict', chapter.ordinal)"
      >
        处理冲突
      </Button>
      <Button
        v-if="canAdopt && runChapter"
        variant="outline"
        size="sm"
        class="h-7 px-2.5 text-caption"
        :loading="adopting"
        :disabled="adopting"
        :data-card-adopt="chapter.ordinal"
        @click.stop="emit('adopt', runChapter)"
      >
        采用
      </Button>
      <Button
        v-if="canRewrite && runChapter"
        variant="ghost"
        size="sm"
        class="h-7 px-2.5 text-caption"
        :loading="retrying"
        :disabled="retrying"
        :data-card-rewrite="chapter.ordinal"
        @click.stop="emit('rewrite', runChapter)"
      >
        重写
      </Button>
    </footer>
  </article>
</template>
