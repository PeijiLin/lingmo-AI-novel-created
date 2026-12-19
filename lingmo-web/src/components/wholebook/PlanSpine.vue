<script setup lang="ts">
/**
 * 左栏卷章导航（卷脊）：规划版本头 + 卷组章目 + 状态双通道 + 底部统计。
 * 数据全部来自页面级 useWholeBook store；本组件只渲染与转发选择/规划操作事件。
 */
import { computed } from 'vue'
import { History, Plus, RefreshCw } from 'lucide-vue-next'
import { Button } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { PlanChapterTone, PlanSpineChapter } from '@/utils/planProgress'

const props = defineProps<{ bookName?: string }>()

const emit = defineEmits<{
  select: [chapter: PlanSpineChapter]
  history: []
  extend: []
  derive: []
}>()

const store = useWholeBook()
const {
  plan, run, runPlanLoading, planSpine, spinePlan, selectedOrdinal, planBusy,
} = store

const CN_NUM = ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十']

function cnNumber(value: number): string {
  if (value <= 10) return CN_NUM[value - 1] ?? String(value)
  if (value < 20) return `十${CN_NUM[value - 11] ?? ''}`
  const tens = Math.floor(value / 10)
  const ones = value % 10
  return `${CN_NUM[tens - 1] ?? tens}十${ones ? CN_NUM[ones - 1] : ''}`
}

const isOldTask = computed(() => !!run.value && !!plan.value && run.value.run.planId !== plan.value.id)
const planTitle = computed(() => {
  const first = spinePlan.value?.intent?.synopsis?.split(/[。\n\r]/).map((part) => part.trim()).find(Boolean)
  return props.bookName || first || '整书规划'
})

const versionBadge = computed(() => {
  if (isOldTask.value && !spinePlan.value) {
    return runPlanLoading.value ? '任务版规划加载中…' : '任务版规划待重试'
  }
  const revision = spinePlan.value?.revision
  if (revision == null) return '整书规划'
  return isOldTask.value ? `任务基于 · 第 ${revision} 版` : `✓ 第 ${revision} 版 · 已确认`
})

const allChapters = computed(() => planSpine.value.flatMap((group) => group.chapters))
const effectiveState = (chapter: PlanSpineChapter) => chapter.operationalState ?? chapter.state
const stats = computed(() => {
  const chapters = allChapters.value
  return {
    adopted: chapters.filter((c) => effectiveState(c) === 'adopted').length,
    ready: chapters.filter((c) => effectiveState(c) === 'ready').length,
    blocked: chapters.filter((c) => effectiveState(c) === 'blocked').length,
    total: chapters.length,
  }
})
const adoptedPercent = computed(() => (
  stats.value.total ? Math.round((stats.value.adopted / stats.value.total) * 100) : 0
))
const volumeCount = computed(() => planSpine.value.filter((group) => group.volumeNo != null).length)
const continuationHint = computed(() => {
  const baseline = store.confirmedPlan.value?.continuation
  if (!baseline) return ''
  const parts: string[] = [`将从第 ${baseline.startOrdinal} 章开始续写`]
  if (baseline.prefix.length > 0) parts.push(`已采用正文前缀 ${baseline.prefix.length} 章`)
  if (baseline.placeholders.length > 0) parts.push(`绑定空占位章 ${baseline.placeholders.length} 个（采用时保留原章）`)
  return parts.join('；')
})
const currentVolumeKey = computed(() => {
  const next = store.confirmedPlan.value?.continuation?.startOrdinal ?? 1
  const volumes = store.confirmedPlan.value?.content?.volumes ?? []
  return volumes.find((volume) => (
    volume.volumeKey && volume.startOrdinal != null && volume.endOrdinal != null
    && next >= volume.startOrdinal && next <= volume.endOrdinal
  ))?.volumeKey ?? null
})

const TONE_TEXT: Record<PlanChapterTone, string> = {
  cinnabar: 'text-cinnabar',
  success: 'text-success',
  indigo: 'text-ink-indigo',
  warning: 'text-warning',
  muted: 'text-ink-tertiary',
}

function onSelect(chapter: PlanSpineChapter) {
  if (!chapter.selectable) return
  if (!store.selectOrdinal(chapter.ordinal)) return
  emit('select', chapter)
}
</script>

<template>
  <aside class="flex min-h-full flex-col border-r border-mist-line bg-paper" aria-label="卷章导航" data-plan-spine>
    <header class="sticky top-0 z-10 shrink-0 border-b border-mist-line bg-paper px-4 pb-3.5 pt-4" data-spine-head>
      <p class="text-caption font-medium tracking-wide text-ink-tertiary">整书规划</p>
      <div class="mt-1 flex flex-wrap items-center justify-between gap-2">
        <span class="min-w-0 truncate font-book text-base font-semibold text-ink">{{ planTitle }}</span>
        <span
          class="shrink-0 rounded-sm px-1.5 py-0.5 text-caption font-medium"
          :class="isOldTask ? 'bg-warning-wash text-warning' : 'bg-cinnabar-wash text-cinnabar'"
          data-plan-version-badge
        >
          {{ versionBadge }}
        </span>
      </div>

      <div class="mt-2.5 flex flex-wrap gap-3 text-caption text-ink-tertiary">
        <span data-spine-stat="adopted">已采用 <b class="font-semibold text-ink">{{ stats.adopted }}</b></span>
        <span data-spine-stat="ready">待采用 <b class="font-semibold text-ink">{{ stats.ready }}</b></span>
        <span data-spine-stat="blocked">卡点 <b class="font-semibold" :class="stats.blocked ? 'text-warning' : 'text-ink'">{{ stats.blocked }}</b></span>
      </div>

      <p v-if="continuationHint" class="mt-2 text-caption leading-4 text-ink-secondary" data-plan-continuation>
        {{ continuationHint }}
      </p>

      <div
        class="mt-2 h-1.5 overflow-hidden rounded-full bg-mist-line/50"
        role="img"
        :aria-label="`全书进度 ${adoptedPercent}%`"
      >
        <div class="h-full rounded-full bg-cinnabar transition-[width]" :style="{ width: `${adoptedPercent}%` }" />
      </div>

      <div class="mt-3 flex flex-wrap items-center gap-1.5">
        <Button variant="outline" size="sm" data-plan-history @click="emit('history')">
          <History class="size-3.5" />
          版本历史
        </Button>
        <Button
          variant="ghost"
          size="sm"
          :loading="planBusy === 'extending'"
          data-extend-plan
          @click="emit('extend')"
        >
          <Plus class="size-3.5" />
          扩展规划
        </Button>
        <Button
          v-if="currentVolumeKey"
          variant="ghost"
          size="sm"
          :loading="planBusy === 'refining'"
          data-refine-volume
          @click="store.refineVolume(currentVolumeKey)"
        >
          细化当前卷
        </Button>
        <Button
          variant="ghost"
          size="sm"
          :loading="planBusy === 'submitting'"
          data-derive-plan
          @click="emit('derive')"
        >
          <RefreshCw class="size-3.5" />
          派生新版
        </Button>
      </div>
    </header>

    <nav class="flex-1 px-2 py-1.5" aria-label="章目">
      <p v-if="runPlanLoading && !spinePlan" class="px-2 py-4 text-xs leading-5 text-ink-secondary" role="status">
        正在加载任务所基于的规划版本…
      </p>
      <p v-else-if="!planSpine.length" class="px-2 py-4 text-xs leading-5 text-ink-tertiary">
        暂无可展示的卷章。
      </p>
      <template v-else>
        <section
          v-for="group in planSpine"
          :key="group.key"
          class="mb-2 last:mb-0"
          :data-spine-group="group.key"
          :aria-label="`${group.volumeNo ? `卷${cnNumber(group.volumeNo)} ${group.title}` : group.title}，${group.rangeLabel}`"
        >
          <div class="flex items-baseline gap-2 px-2 pb-1 pt-2">
            <span class="size-1.5 shrink-0 self-center rounded-full bg-mist-line" aria-hidden="true" />
            <span class="min-w-0 truncate font-book text-xs font-semibold text-ink-secondary">
              <template v-if="group.volumeNo">卷{{ cnNumber(group.volumeNo) }} · </template>{{ group.title }}
            </span>
            <span class="ml-auto shrink-0 text-caption text-ink-tertiary">{{ group.rangeLabel }}</span>
          </div>
          <div class="space-y-0.5">
            <button
              v-for="chapter in group.chapters"
              :key="chapter.ordinal"
              type="button"
              class="relative flex w-full items-center gap-2 rounded-md border px-2 py-1.5 text-left transition-colors duration-150 ease-[var(--ease-paper)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              :class="[
                chapter.ordinal === selectedOrdinal
                  ? 'border-mist-line bg-paper-surface text-ink shadow-card before:absolute before:bottom-1.5 before:left-0 before:top-1.5 before:w-[3px] before:rounded-full before:bg-ink-indigo'
                  : 'border-transparent text-ink-secondary hover:bg-paper-surface/60 hover:text-ink',
                chapter.selectable ? 'cursor-pointer' : 'cursor-not-allowed opacity-60',
                chapter.state === 'cancelled' ? 'line-through decoration-mist-line' : '',
              ]"
              :disabled="!chapter.selectable"
              :aria-current="chapter.ordinal === selectedOrdinal ? 'true' : undefined"
              :aria-label="chapter.ariaLabel"
              :data-spine-chapter="chapter.ordinal"
              :data-state="chapter.state"
              :data-confirmed-card="chapter.planCard ? chapter.ordinal - 1 : undefined"
              @click="onSelect(chapter)"
            >
              <span class="w-5 shrink-0 text-right font-mono text-caption tabular-nums text-ink-tertiary" aria-hidden="true">
                {{ String(chapter.ordinal).padStart(2, '0') }}
              </span>
              <span class="min-w-0 flex-1 truncate font-book text-body-sm font-medium">{{ chapter.title }}</span>
              <span class="shrink-0 text-caption font-semibold" :class="TONE_TEXT[chapter.tone]" aria-hidden="true">
                {{ chapter.symbol }} {{ chapter.text }}
              </span>
            </button>
          </div>
        </section>
      </template>
    </nav>

    <footer class="flex shrink-0 items-center justify-between gap-2 border-t border-mist-line bg-paper px-4 py-2 text-caption text-ink-tertiary" data-spine-foot>
      <span>{{ volumeCount }} 卷 · {{ stats.total }} 章</span>
      <span>任务基于本版</span>
    </footer>
  </aside>
</template>
