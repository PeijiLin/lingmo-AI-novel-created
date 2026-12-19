<script setup lang="ts">
/**
 * 右栏顶部 sticky 任务条：任务状态 / 卡点计数 / 章范围与当前章 / 用量 /
 * 已采用进度 + 暂停/继续/重试失败章/切换模式/取消任务操作。
 * 卡点计数可点击，事件交给父级定位到第一个卡点章。
 */
import { computed } from 'vue'
import { Ban, Pause, Play, RefreshCw, RotateCcw, ScrollText } from 'lucide-vue-next'
import { Badge, Button } from '@/components/ui'
import {
  RUN_STATUS_LABEL,
  RUN_WAITING_LABEL,
  useWholeBook,
} from '@/composables/useWholeBookStore'

const props = withDefaults(defineProps<{ switchOpen?: boolean }>(), { switchOpen: false })
const emit = defineEmits<{
  (e: 'select-chapter', ordinal: number): void
  (e: 'open-switch'): void
  (e: 'open-cancel'): void
}>()

const store = useWholeBook()
const {
  run, runBusy, runActions, progress, progressPercent, selectedOrdinal,
  reconnecting, awaitingTrial, currentLine,
} = store

const busy = (name: typeof runBusy.value) => runBusy.value === name
const can = (action: string) => runActions.value.includes(action)

const blockedChapters = computed(() =>
  (run.value?.chapters ?? [])
    .filter((chapter) => chapter.status === 'NEEDS_ATTENTION')
    .sort((a, b) => a.ordinal - b.ordinal),
)
const blockedCount = computed(() => blockedChapters.value.length)
const firstBlocked = computed(() => blockedChapters.value[0] ?? null)
const attentionChapter = firstBlocked
const canSwitchRun = computed(() => {
  const current = run.value?.run
  return !!current && (current.status === 'READY' || current.status === 'PAUSED') && !current.successorRunId
})
const currentOrdinal = computed(() => selectedOrdinal.value ?? run.value?.run.startOrdinal ?? null)

function formatNumber(value: number | null | undefined): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '0'
  return value.toLocaleString('en-US')
}

function locateBlocked() {
  const target = firstBlocked.value
  if (target) emit('select-chapter', target.ordinal)
}
</script>

<template>
  <section
    v-if="run"
    class="sticky top-0 z-20 border-b border-mist-line bg-paper-surface px-4 py-2.5"
    aria-label="任务状态"
    data-run-strip
    data-run-header
  >
    <div class="flex flex-wrap items-center gap-x-2 gap-y-1.5">
      <h3 class="text-xs font-semibold text-ink">任务 #{{ run.run.id }}</h3>
      <Badge variant="outline" data-run-status>{{ RUN_STATUS_LABEL[run.run.status] ?? run.run.status }}</Badge>
      <span v-if="run.run.waitingReason" class="text-caption text-ink-secondary" data-run-waiting>
        {{ RUN_WAITING_LABEL[run.run.waitingReason] ?? run.run.waitingReason }}
      </span>
      <button
        v-if="blockedCount > 0 && firstBlocked"
        type="button"
        class="inline-flex items-center gap-1 rounded-full border border-warning/40 bg-warning-wash px-2 py-0.5 text-caption font-semibold text-warning transition-colors hover:border-warning focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        :aria-label="`有 ${blockedCount} 个卡点待处理，定位到第 ${firstBlocked.ordinal} 章`"
        data-run-blocked-count
        @click="locateBlocked"
      >
        ! {{ blockedCount }} 个卡点
      </button>
      <span v-if="reconnecting" class="inline-flex items-center gap-1 text-caption text-warning" data-run-reconnecting>
        <RefreshCw class="size-3 motion-safe:animate-spin" aria-hidden="true" />
        网络不稳，自动重连中
      </span>
      <span class="ml-auto text-caption tabular-nums text-ink-tertiary" data-run-meta>
        第 {{ run.run.startOrdinal }}–{{ run.run.endOrdinal }} 章 · 当前第 {{ currentOrdinal ?? '—' }} 章 · 已用 {{ formatNumber(run.usage.usedTokens) }} tokens
      </span>
    </div>

    <p v-if="run.run.detail" class="mt-1 text-caption text-cinnabar">{{ run.run.detail }}</p>

    <div class="mt-2 flex flex-wrap items-center gap-2">
      <span class="shrink-0 text-caption tabular-nums text-ink-secondary" data-run-progress-count>
        已采用 {{ progress.adopted }} / {{ progress.total }}
      </span>
      <div
        class="h-1.5 min-w-[72px] flex-1 overflow-hidden rounded-full bg-mist-line/50"
        role="progressbar"
        aria-label="整书任务采用进度"
        aria-valuemin="0"
        aria-valuemax="100"
        :aria-valuenow="progressPercent"
        data-run-progress-bar
      >
        <div
          class="h-full rounded-full bg-cinnabar transition-[width]"
          :style="{ width: `${progressPercent}%` }"
        ></div>
      </div>
      <div class="flex flex-wrap items-center gap-1.5" data-run-actions>
        <Button
          v-if="can('pause')"
          variant="outline"
          size="sm"
          :loading="busy('pausing')"
          data-run-pause
          @click="store.pauseRun()"
        >
          <Pause class="size-3.5" />
          暂停任务
        </Button>
        <Button
          v-if="can('resume') && !awaitingTrial"
          variant="outline"
          size="sm"
          :loading="busy('resuming')"
          data-run-resume
          @click="store.resumeRun()"
        >
          <Play class="size-3.5" />
          继续任务
        </Button>
        <Button
          v-if="can('retry-step') && attentionChapter"
          variant="outline"
          size="sm"
          :loading="busy('retrying')"
          data-run-retry-step
          @click="store.retryStep(attentionChapter)"
        >
          <RotateCcw class="size-3.5" />
          重试失败章
        </Button>
        <Button
          v-if="canSwitchRun && !props.switchOpen"
          variant="outline"
          size="sm"
          data-switch-open
          @click="emit('open-switch')"
        >
          <ScrollText class="size-3.5" />
          切换模式继续
        </Button>
        <Button
          v-if="can('cancel')"
          variant="ghost"
          size="sm"
          :loading="busy('cancelling')"
          data-run-cancel
          @click="emit('open-cancel')"
        >
          <Ban class="size-3.5" />
          取消任务
        </Button>
      </div>
    </div>

    <p class="mt-1.5 truncate text-caption text-ink-tertiary" data-run-current-line>{{ currentLine }}</p>
  </section>
</template>
