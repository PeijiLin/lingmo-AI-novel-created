<script setup lang="ts">
/**
 * 左栏卷章导航（瘦身卷脊）：
 * - 头部约 110px：eyebrow＋「规划管理 ⌄」菜单（版本历史 / 扩展规划 / 细化当前卷 / 派生新版）；
 *   书名＋版本徽标（点击展开续写提示）；统计一行＋细进度；状态筛选 chips（全部 / 待采用 / 卡点）。
 * - 卷组可折叠；底部「下一待处理章 →」一键定位（首个卡点，否则首个待采用）。
 * 数据全部来自页面级 useWholeBook store；本组件只渲染与转发选择/规划操作事件。
 */
import { computed, ref } from 'vue'
import { Button } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { PlanChapterTone, PlanSpineChapter } from '@/utils/planProgress'

const props = defineProps<{
  bookName?: string
  showBackToCockpit?: boolean
}>()

const emit = defineEmits<{
  select: [chapter: PlanSpineChapter]
  history: []
  extend: []
  derive: []
  'back-to-cockpit': []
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

/* ---------------- 规划管理菜单 ---------------- */

const menuOpen = ref(false)
const hintOpen = ref(false)

function pick(action: 'history' | 'extend' | 'refine' | 'derive') {
  menuOpen.value = false
  if (action === 'history') emit('history')
  else if (action === 'extend') emit('extend')
  else if (action === 'derive') emit('derive')
  else if (action === 'refine' && currentVolumeKey.value) void store.refineVolume(currentVolumeKey.value)
}

/* ---------------- 状态筛选 chips ---------------- */

type SpineFilter = 'all' | 'ready' | 'blocked'
const filter = ref<SpineFilter>('all')

const filters = computed<Array<{ key: SpineFilter; label: string; count: number }>>(() => [
  { key: 'all', label: '全部', count: stats.value.total },
  { key: 'ready', label: '待采用', count: stats.value.ready },
  { key: 'blocked', label: '卡点', count: stats.value.blocked },
])

const visibleSpine = computed(() => {
  if (filter.value === 'all') return planSpine.value
  const target = filter.value
  return planSpine.value
    .map((group) => ({ ...group, chapters: group.chapters.filter((c) => effectiveState(c) === target) }))
    .filter((group) => group.chapters.length > 0)
})

/* ---------------- 卷组折叠 ---------------- */

const collapsed = ref<Record<string, boolean>>({})

function toggleGroup(key: string) {
  collapsed.value = { ...collapsed.value, [key]: !collapsed.value[key] }
}

/* ---------------- 下一待处理章 ---------------- */

const nextPendingChapter = computed<PlanSpineChapter | null>(() => {
  const chapters = allChapters.value
  return chapters.find((c) => effectiveState(c) === 'blocked' && c.selectable)
    ?? chapters.find((c) => effectiveState(c) === 'ready' && c.selectable)
    ?? null
})

function goNextPending() {
  const target = nextPendingChapter.value
  if (!target) return
  if (!store.selectOrdinal(target.ordinal)) return
  emit('select', target)
}

function onSelect(chapter: PlanSpineChapter) {
  if (!chapter.selectable) return
  if (!store.selectOrdinal(chapter.ordinal)) return
  emit('select', chapter)
}
</script>

<template>
  <aside class="flex min-h-full flex-col border-r border-mist-line bg-paper" aria-label="卷章导航" data-plan-spine>
    <header class="sticky top-0 z-10 shrink-0 border-b border-mist-line bg-paper px-3 pb-2.5 pt-3" data-spine-head>
      <button
        v-if="props.showBackToCockpit"
        type="button"
        class="mb-2 inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-caption font-medium text-ink-secondary transition-colors hover:bg-paper-surface hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        data-spine-back-cockpit
        @click="emit('back-to-cockpit')"
      >
        <span aria-hidden="true">←</span>
        返回全景驾驶舱
      </button>
      <div class="flex items-center justify-between gap-2">
        <p class="text-caption font-medium tracking-wide text-ink-tertiary">整书规划</p>
        <div class="relative">
          <button
            type="button"
            class="inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-caption font-medium text-ink-secondary transition-colors hover:bg-paper-surface hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            aria-haspopup="menu"
            :aria-expanded="menuOpen"
            data-plan-menu-trigger
            @click="menuOpen = !menuOpen"
          >
            规划管理 ▾
          </button>
          <button
            v-if="menuOpen"
            type="button"
            class="fixed inset-0 z-20 cursor-default"
            aria-label="关闭规划管理菜单"
            tabindex="-1"
            @click="menuOpen = false"
          />
          <div
            v-if="menuOpen"
            role="menu"
            aria-label="规划管理"
            class="absolute right-0 top-full z-30 mt-1 w-44 rounded-md border border-mist-line bg-paper-surface p-1 shadow-overlay"
            data-plan-menu
          >
            <button
              type="button"
              role="menuitem"
              class="flex w-full items-center rounded-sm px-2 py-1.5 text-left text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              data-plan-history
              @click="pick('history')"
            >
              版本历史
            </button>
            <button
              type="button"
              role="menuitem"
              class="flex w-full items-center rounded-sm px-2 py-1.5 text-left text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              data-extend-plan
              @click="pick('extend')"
            >
              扩展规划
            </button>
            <button
              v-if="currentVolumeKey"
              type="button"
              role="menuitem"
              class="flex w-full items-center rounded-sm px-2 py-1.5 text-left text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:opacity-60"
              :disabled="planBusy === 'refining'"
              data-refine-volume
              @click="pick('refine')"
            >
              {{ planBusy === 'refining' ? '细化中…' : '细化当前卷' }}
            </button>
            <button
              type="button"
              role="menuitem"
              class="flex w-full items-center rounded-sm px-2 py-1.5 text-left text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:opacity-60"
              :disabled="planBusy === 'submitting'"
              data-derive-plan
              @click="pick('derive')"
            >
              新建版本
            </button>
          </div>
        </div>
      </div>

      <div class="mt-1 flex items-center gap-2">
        <span class="min-w-0 flex-1 truncate font-book text-base font-semibold text-ink">{{ planTitle }}</span>
        <button
          type="button"
          class="shrink-0 rounded-sm px-1.5 py-0.5 text-caption font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :class="isOldTask ? 'bg-warning-wash text-warning' : 'bg-cinnabar-wash text-cinnabar'"
          :title="continuationHint || versionBadge"
          data-plan-version-badge
          @click="hintOpen = !hintOpen"
        >
          {{ versionBadge }}
        </button>
      </div>

      <p v-if="hintOpen && continuationHint" class="mt-1.5 text-caption leading-4 text-ink-secondary" data-plan-continuation>
        {{ continuationHint }}
      </p>

      <div class="mt-2 flex items-center gap-2.5 text-caption text-ink-tertiary">
        <span class="shrink-0" data-spine-stat="adopted">已采用 <b class="font-semibold text-ink">{{ stats.adopted }}</b></span>
        <span class="shrink-0" data-spine-stat="ready">待采用 <b class="font-semibold text-ink">{{ stats.ready }}</b></span>
        <span class="shrink-0" data-spine-stat="blocked">卡点 <b class="font-semibold" :class="stats.blocked ? 'text-warning' : 'text-ink'">{{ stats.blocked }}</b></span>
        <span
          class="block min-w-8 flex-1 overflow-hidden rounded-full bg-mist-line/50"
          style="height: 5px"
          role="img"
          :aria-label="`全书进度 ${adoptedPercent}%`"
        >
          <span class="block h-full rounded-full bg-cinnabar transition-[width]" :style="{ width: `${adoptedPercent}%` }" />
        </span>
      </div>

      <div class="mt-2 flex flex-wrap items-center gap-1.5" role="group" aria-label="按章节状态筛选" data-spine-filters>
        <button
          v-for="item in filters"
          :key="item.key"
          type="button"
          class="rounded-full border px-2 py-0.5 text-caption transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :class="
            filter === item.key
              ? 'border-ink-indigo bg-ink-indigo/5 font-semibold text-ink-indigo'
              : item.key === 'blocked' && item.count
                ? 'border-mist-line bg-paper-surface text-warning hover:border-ink-indigo/40'
                : 'border-mist-line bg-paper-surface text-ink-secondary hover:border-ink-indigo/40'
          "
          :aria-pressed="filter === item.key"
          :data-spine-filter="item.key"
          @click="filter = item.key"
        >
          {{ item.label }} {{ item.count }}
        </button>
      </div>
    </header>

    <nav class="flex-1 px-2 py-1.5" aria-label="章目">
      <p v-if="runPlanLoading && !spinePlan" class="px-2 py-4 text-xs leading-5 text-ink-secondary" role="status">
        正在加载任务所基于的规划版本…
      </p>
      <p v-else-if="!planSpine.length" class="px-2 py-4 text-xs leading-5 text-ink-tertiary">
        暂无可展示的卷章。
      </p>
      <p v-else-if="!visibleSpine.length" class="px-2 py-4 text-xs leading-5 text-ink-tertiary" data-spine-filter-empty>
        没有符合条件的章节。
      </p>
      <template v-else>
        <section
          v-for="group in visibleSpine"
          :key="group.key"
          class="mb-2 last:mb-0"
          :data-spine-group="group.key"
          :aria-label="`${group.volumeNo ? `卷${cnNumber(group.volumeNo)} ${group.title}` : group.title}，${group.rangeLabel}`"
        >
          <button
            type="button"
            class="flex w-full items-center gap-2 px-2 pb-1 pt-2 text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            :aria-expanded="!collapsed[group.key]"
            :data-vol-toggle="group.key"
            @click="toggleGroup(group.key)"
          >
            <span class="size-1.5 shrink-0 self-center rounded-full bg-mist-line" aria-hidden="true" />
            <span class="min-w-0 truncate font-book text-xs font-semibold text-ink-secondary">
              <template v-if="group.volumeNo">卷{{ cnNumber(group.volumeNo) }} · </template>{{ group.title }}
            </span>
            <span class="ml-auto shrink-0 text-caption text-ink-tertiary">{{ group.rangeLabel }}</span>
            <span class="shrink-0 text-caption text-ink-tertiary" aria-hidden="true">{{ collapsed[group.key] ? '▸' : '▾' }}</span>
          </button>
          <div v-show="!collapsed[group.key]" class="space-y-0.5">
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

    <footer class="flex shrink-0 items-center justify-between gap-2 border-t border-mist-line bg-paper px-3 py-1.5 text-caption text-ink-tertiary" data-spine-foot>
      <span class="shrink-0">{{ volumeCount }} 卷 · {{ stats.total }} 章</span>
      <Button
        v-if="nextPendingChapter"
        variant="outline"
        size="sm"
        data-next-pending
        @click="goNextPending"
      >
        下一待处理章 →
      </Button>
      <span v-else class="truncate">任务基于本版</span>
    </footer>
  </aside>
</template>