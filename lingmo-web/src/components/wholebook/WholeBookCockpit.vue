<script setup lang="ts">
/**
 * 整书创作驾驶舱总览（Command Cockpit）：
 * - 顶部 4 枚纸墨 2.0 语义微晕 KPI 卡（已采用 / 待采用 / 去重卡点冲突 / 全书字数与 tokens），
 *   前 3 枚兼作筛选触发器并与工具栏胶囊双向同步；
 * - 续写下一段 / 规划写完行动横幅，以及可折叠的卷末审查报告面板（失败态自动展开）；
 * - 吸顶工具栏收拢筛选胶囊、规划管理菜单、批量采用内联确认条、卷末审查切换、全宽表格开关与视图分段器；
 * - 卡片视图按卷分组并赋予跨卷连续 0-based 序号；表格视图复用 RunMatrixView；
 * - 全组件严禁使用朱砂实心按钮（批量采用确认使用 default 黛蓝主按钮，单章采用沿用 outline）。
 */
import { computed, ref, watch } from 'vue'
import {
  Button,
  DropdownItem,
  DropdownMenu,
  SegmentedControl,
  Separator,
  type SegmentedOption,
} from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { LiveChapterDraft } from '@/composables/useWholeBookStream'
import type { PlanChapterState, PlanSpineChapter } from '@/utils/planProgress'
import CockpitChapterCard from './CockpitChapterCard.vue'
import RunMatrixView from './RunMatrixView.vue'
import RunVolumeReview from './RunVolumeReview.vue'

type CockpitFilter = 'all' | 'running' | 'ready' | 'blocked'
type CockpitLayoutMode = 'cards' | 'table'

interface IndexedGroupChapter {
  chapter: PlanSpineChapter
  index: number
  liveDraft: LiveChapterDraft | null
}

interface IndexedGroup {
  key: string
  title: string
  volumeNo: number | null
  rangeLabel: string
  adoptedCount: number
  totalCount: number
  chapters: IndexedGroupChapter[]
}

const props = withDefaults(defineProps<{
  railCollapsed?: boolean
  showExpandTable?: boolean
}>(), {
  railCollapsed: false,
  showExpandTable: false,
})

const emit = defineEmits<{
  'inspect-chapter': [ordinal: number]
  'handle-conflict': [ordinal: number]
  'toggle-rail': []
  history: []
  extend: []
  derive: []
}>()

const store = useWholeBook()
const {
  planSpine,
  confirmedPlan,
  run,
  runActions,
  runBusy,
  liveDrafts,
  firstAdoptableOrdinal,
  selectedOrdinal,
  selectedOrdinals,
  selectionComplete,
  conflicts,
  review,
  reviewBusy,
  nextSegment,
  planExhausted,
  planBusy,
} = store

const CN_NUM = ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十']
const RUNNING_STATUSES = new Set(['RUNNING', 'CHECKING_CONTINUITY', 'RETRY_WAIT'])

function cnNumber(value: number): string {
  if (value <= 10) return CN_NUM[value - 1] ?? String(value)
  if (value < 20) return `十${CN_NUM[value - 11] ?? ''}`
  const tens = Math.floor(value / 10)
  const ones = value % 10
  return `${CN_NUM[tens - 1] ?? tens}十${ones ? CN_NUM[ones - 1] : ''}`
}

function formatNumber(value: number | null | undefined): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '0'
  return value.toLocaleString('en-US')
}

function effectiveState(chapter: PlanSpineChapter): PlanChapterState {
  return chapter.operationalState ?? chapter.state
}

function isAttentionChapter(chapter: PlanSpineChapter): boolean {
  if (!chapter.selectable) return false
  return effectiveState(chapter) === 'blocked' || (chapter.runChapter?.pendingContinuityCount ?? 0) > 0
}

function liveDraftFor(chapter: PlanSpineChapter): LiveChapterDraft | null {
  const key = chapter.runChapter?.chapterKey ?? chapter.planCard?.chapterKey ?? null
  return key ? (liveDrafts.value[key] ?? null) : null
}

function chapterWords(chapter: PlanSpineChapter): number {
  const ch = chapter.runChapter
  if (!ch) return 0
  if (RUNNING_STATUSES.has(ch.status)) {
    const draft = liveDraftFor(chapter)
    if (draft && draft.words > 0) return draft.words
  }
  return ch.actualWords ?? 0
}

/* ---------------- 顶部 4 枚 KPI 统计 ---------------- */

const allChapters = computed(() => planSpine.value.flatMap((group) => group.chapters))

const stats = computed(() => {
  const chapters = allChapters.value
  return {
    adopted: chapters.filter((c) => effectiveState(c) === 'adopted').length,
    ready: chapters.filter((c) => effectiveState(c) === 'ready').length,
    running: chapters.filter((c) => effectiveState(c) === 'running').length,
    blocked: chapters.filter((c) => isAttentionChapter(c)).length,
    total: chapters.length,
  }
})

const adoptedPercent = computed(() => (
  stats.value.total > 0 ? Math.round((stats.value.adopted / stats.value.total) * 100) : 0
))

const totalWords = computed(() => {
  let actual = 0
  let target = 0
  for (const chapter of allChapters.value) {
    actual += chapterWords(chapter)
    target += chapter.runChapter?.targetWords ?? chapter.planCard?.targetWords ?? 0
  }
  return { actual, target }
})

const usedTokens = computed(() => run.value?.usage?.usedTokens ?? run.value?.totalTokens ?? 0)

/* ---------------- 规划管理上下文（沿用 PlanSpine 续写基线与当前卷判定） ---------------- */

const continuationHint = computed(() => {
  const baseline = confirmedPlan.value?.continuation
  if (!baseline) return ''
  const parts: string[] = [`将从第 ${baseline.startOrdinal} 章开始续写`]
  if (baseline.prefix.length > 0) parts.push(`已采用正文前缀 ${baseline.prefix.length} 章`)
  if (baseline.placeholders.length > 0) parts.push(`绑定空占位章 ${baseline.placeholders.length} 个（采用时保留原章）`)
  return parts.join('；')
})

const currentVolumeKey = computed(() => {
  const next = confirmedPlan.value?.continuation?.startOrdinal ?? 1
  const volumes = confirmedPlan.value?.content?.volumes ?? []
  return volumes.find((volume) => (
    volume.volumeKey && volume.startOrdinal != null && volume.endOrdinal != null
    && next >= volume.startOrdinal && next <= volume.endOrdinal
  ))?.volumeKey ?? null
})

function onRefineVolume() {
  if (!currentVolumeKey.value) return
  void store.refineVolume(currentVolumeKey.value)
}

/* ---------------- 筛选、布局切换与分组折叠 ---------------- */

const filter = ref<CockpitFilter>('all')
const layoutMode = ref<CockpitLayoutMode>('cards')
const collapsedGroups = ref<Record<string, boolean>>({})

const filterChips = computed<Array<{ key: CockpitFilter; label: string; count: number }>>(() => [
  { key: 'all', label: '全部', count: stats.value.total },
  { key: 'running', label: '进行中', count: stats.value.running },
  { key: 'ready', label: '待采用', count: stats.value.ready },
  { key: 'blocked', label: '卡点', count: stats.value.blocked },
])

const layoutOptions: SegmentedOption[] = [
  { label: '卡片视图', value: 'cards', attrs: { 'data-cockpit-view-cards': '' } },
  { label: '进度表', value: 'table', attrs: { 'data-cockpit-view-table': '' } },
]

function toggleFilter(target: 'ready' | 'blocked') {
  filter.value = filter.value === target ? 'all' : target
}

function onLayoutChange(value: string) {
  layoutMode.value = value === 'table' ? 'table' : 'cards'
}

function matchesFilter(chapter: PlanSpineChapter, target: CockpitFilter): boolean {
  if (target === 'all') return true
  if (target === 'blocked') return isAttentionChapter(chapter)
  return effectiveState(chapter) === target
}

function toggleGroup(key: string) {
  collapsedGroups.value = { ...collapsedGroups.value, [key]: !collapsedGroups.value[key] }
}

const visibleGroups = computed<IndexedGroup[]>(() => {
  const result: IndexedGroup[] = []
  let idx = 0
  for (const group of planSpine.value) {
    const filtered = group.chapters.filter((chapter) => matchesFilter(chapter, filter.value))
    if (!filtered.length) continue
    const adoptedCount = group.chapters.filter((chapter) => effectiveState(chapter) === 'adopted').length
    const chapters = filtered.map((chapter) => ({
      chapter,
      index: idx++,
      liveDraft: liveDraftFor(chapter),
    }))
    result.push({
      key: group.key,
      title: group.title,
      volumeNo: group.volumeNo,
      rangeLabel: group.rangeLabel,
      adoptedCount,
      totalCount: group.chapters.length,
      chapters,
    })
  }
  return result
})

const cardGridClass = computed(() => (
  props.railCollapsed
    ? 'grid-cols-1 md:grid-cols-2 lg:grid-cols-3'
    : 'grid-cols-1 md:grid-cols-2 2xl:grid-cols-3'
))

/* ---------------- 批量采用与卷末审查面板 ---------------- */

const batchPanelOpen = ref(false)

watch(firstAdoptableOrdinal, (val) => {
  if (val == null) batchPanelOpen.value = false
})

function toggleSelectAll() {
  if (selectionComplete.value && selectedOrdinals.value.length) selectedOrdinals.value = []
  else store.selectAllAdoptable()
}

const canReview = computed(() => runActions.value.includes('review'))
const showReviewToggle = computed(() => canReview.value || !!review.value)
const reviewPanelOpen = ref(review.value?.status === 'FAILED')

watch(
  () => review.value?.status,
  (status) => {
    if (status === 'FAILED') reviewPanelOpen.value = true
  },
  { immediate: true },
)

const reviewToggleLabel = computed(() => {
  if (review.value?.status === 'GENERATING' || reviewBusy.value) return '审查中…'
  if (review.value?.status === 'FAILED') return '卷末审查 · 失败'
  if (review.value?.status === 'DONE') return '卷末审查 · 查看报告'
  return '卷末审查'
})
</script>

<template>
  <div class="flex h-full min-h-0 flex-col overflow-hidden bg-paper" data-wholebook-cockpit>
    <div
      :class="layoutMode === 'table'
        ? 'min-h-0 flex-1 overflow-y-auto px-4 pb-6 pt-4 lg:flex lg:flex-col lg:overflow-hidden lg:pb-4 xl:px-5'
        : 'min-h-0 flex-1 overflow-y-auto px-4 pb-8 pt-4 xl:px-5'"
      data-cockpit-body
    >
      <!-- 1. 顶部 4 枚语义 KPI 卡 -->
      <section class="grid shrink-0 grid-cols-2 gap-3 lg:grid-cols-4" aria-label="整书创作核心指标">
        <button
          type="button"
          class="flex flex-col items-start gap-2 rounded-lg border p-3.5 text-left transition-colors duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :class="filter === 'all'
            ? 'border-ink-indigo/35 bg-paper-surface'
            : 'border-mist-line bg-paper-surface hover:border-ink-indigo/40'"
          :aria-pressed="filter === 'all'"
          data-kpi-adopted
          @click="filter = 'all'"
        >
          <span class="text-caption font-medium text-ink-secondary">已采用</span>
          <div class="flex w-full items-baseline justify-between gap-2">
            <span class="font-mono text-xl font-semibold tabular-nums text-ink">
              {{ stats.adopted }} / {{ stats.total }}
            </span>
            <span class="text-caption font-medium tabular-nums text-cinnabar">{{ adoptedPercent }}%</span>
          </div>
          <span
            class="block h-1.5 w-full overflow-hidden rounded-full bg-paper"
            role="img"
            :aria-label="`已采用进度 ${adoptedPercent}%`"
          >
            <span
              class="block h-full rounded-full bg-cinnabar transition-all duration-200"
              :style="{ width: `${adoptedPercent}%` }"
            />
          </span>
        </button>

        <button
          type="button"
          class="flex flex-col items-start gap-2 rounded-lg border p-3.5 text-left transition-colors duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :class="filter === 'ready'
            ? 'border-success/50 bg-success-wash/70'
            : stats.ready > 0
              ? 'border-success/30 bg-success-wash/35 hover:border-success/50'
              : 'border-mist-line bg-paper-surface hover:border-ink-indigo/40'"
          :aria-pressed="filter === 'ready'"
          data-kpi-ready
          @click="toggleFilter('ready')"
        >
          <span class="text-caption font-medium text-ink-secondary">待采用</span>
          <span class="font-mono text-xl font-semibold tabular-nums text-ink">
            {{ stats.ready }}
          </span>
          <span
            class="text-caption font-medium"
            :class="stats.ready > 0 ? 'text-success' : 'text-ink-tertiary'"
          >
            <template v-if="stats.ready > 0">● 可审阅采用</template>
            <template v-else>○ 暂无待采用</template>
          </span>
        </button>

        <button
          type="button"
          class="flex flex-col items-start gap-2 rounded-lg border p-3.5 text-left transition-colors duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :class="stats.blocked > 0
            ? filter === 'blocked'
              ? 'border-cinnabar-line bg-cinnabar-wash/70'
              : 'border-cinnabar-line/80 bg-cinnabar-wash/45 hover:border-cinnabar-line'
            : filter === 'blocked'
              ? 'border-ink-indigo/45 bg-ink-indigo/5'
              : 'border-mist-line bg-paper-surface hover:border-ink-indigo/40'"
          :aria-pressed="filter === 'blocked'"
          data-kpi-attention
          @click="toggleFilter('blocked')"
        >
          <span class="text-caption font-medium text-ink-secondary">卡点 / 冲突</span>
          <span
            class="font-mono text-xl font-semibold tabular-nums"
            :class="stats.blocked > 0 ? 'text-cinnabar' : 'text-ink'"
          >
            {{ stats.blocked }}
          </span>
          <span
            class="text-caption font-medium"
            :class="stats.blocked > 0 ? 'text-cinnabar' : 'text-ink-tertiary'"
          >
            <template v-if="stats.blocked > 0">! 需优先处理</template>
            <template v-else>✓ 无阻断</template>
          </span>
        </button>

        <div
          class="flex flex-col items-start gap-2 rounded-lg border border-mist-line bg-paper-surface p-3.5"
          data-kpi-words
        >
          <span class="text-caption font-medium text-ink-secondary">全书字数与消耗</span>
          <span class="font-mono text-base font-semibold tabular-nums text-ink sm:text-lg">
            {{ formatNumber(totalWords.actual) }} / {{ formatNumber(totalWords.target) }} 字
          </span>
          <span class="font-mono text-caption tabular-nums text-ink-tertiary">
            已消耗 {{ formatNumber(usedTokens) }} tokens
          </span>
        </div>
      </section>

      <!-- 2. 续写下一段 / 规划写完横幅 -->
      <section
        v-if="nextSegment || planExhausted"
        class="mt-3 flex shrink-0 flex-wrap items-center justify-between gap-3 rounded-lg border border-ink-indigo/25 bg-paper-surface px-4 py-3"
        aria-label="续写进度操作"
      >
        <p class="text-body-sm text-ink-secondary">
          <template v-if="nextSegment">
            当前分段已全部采用，可继续生成第 {{ nextSegment.start }}–{{ nextSegment.end }} 章。
          </template>
          <template v-else>
            当前规划章节已全部写完并采用，可扩展规划后继续创作。
          </template>
        </p>
        <Button
          v-if="nextSegment"
          variant="outline"
          size="sm"
          :loading="runBusy === 'creating'"
          data-cockpit-next-segment
          @click="store.startNextSegment()"
        >
          继续生成第 {{ nextSegment.start }}–{{ nextSegment.end }} 章
        </Button>
        <Button
          v-else-if="planExhausted"
          variant="outline"
          size="sm"
          data-cockpit-plan-exhausted
          @click="emit('extend')"
        >
          扩展规划续写
        </Button>
      </section>

      <!-- 3. 可折叠卷末审查卡片（FAILED 时自动展开；表格模式下限高滚动避免挤压视口） -->
      <div
        v-if="reviewPanelOpen && showReviewToggle"
        :class="layoutMode === 'table' ? 'mt-3 max-h-56 shrink-0 overflow-y-auto' : 'mt-3'"
        data-cockpit-review-pane
      >
        <RunVolumeReview />
      </div>

      <!-- 4. 吸顶工具栏（表格模式下作为 non-shrinking 顶栏） -->
      <div
        class="sticky top-0 z-10 -mx-4 mt-4 flex shrink-0 flex-wrap items-center justify-between gap-2 border-y border-mist-line bg-paper/95 px-4 py-2 backdrop-blur-sm xl:-mx-5 xl:px-5"
        data-cockpit-toolbar
      >
        <div class="flex flex-wrap items-center gap-1.5" role="group" aria-label="按章节状态筛选">
          <button
            v-for="item in filterChips"
            :key="item.key"
            type="button"
            class="inline-flex items-center gap-1 rounded-full border px-2.5 py-1 text-caption transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            :class="filter === item.key
              ? 'border-ink-indigo bg-ink-indigo/10 font-semibold text-ink-indigo'
              : item.key === 'blocked' && item.count > 0
                ? 'border-cinnabar-line/70 bg-cinnabar-wash/40 text-cinnabar hover:border-cinnabar-line'
                : 'border-mist-line bg-paper-surface text-ink-secondary hover:border-ink-indigo/40'"
            :aria-pressed="filter === item.key"
            :data-cockpit-filter="item.key"
            @click="filter = item.key"
          >
            <span>{{ item.label }}</span>
            <span class="font-mono tabular-nums">{{ item.count }}</span>
          </button>
        </div>

        <div class="flex flex-wrap items-center gap-2">
          <DropdownMenu align="end">
            <template #trigger>
              <Button variant="outline" size="sm" data-cockpit-plan-menu>
                规划管理 ▾
              </Button>
            </template>
            <DropdownItem data-cockpit-plan-history @select="emit('history')">
              版本历史
            </DropdownItem>
            <DropdownItem data-cockpit-plan-extend @select="emit('extend')">
              扩展规划
            </DropdownItem>
            <DropdownItem
              v-if="currentVolumeKey"
              :disabled="planBusy === 'refining'"
              data-cockpit-plan-refine
              @select="onRefineVolume"
            >
              {{ planBusy === 'refining' ? '细化中…' : '细化当前卷' }}
            </DropdownItem>
            <DropdownItem
              :disabled="planBusy === 'submitting'"
              data-cockpit-plan-derive
              @select="emit('derive')"
            >
              新建版本
            </DropdownItem>
            <template v-if="continuationHint">
              <Separator class="my-1" />
              <p
                class="max-w-56 px-2.5 py-1.5 text-caption leading-snug text-ink-secondary"
                data-cockpit-continuation-hint
              >
                {{ continuationHint }}
              </p>
            </template>
          </DropdownMenu>

          <Button
            v-if="firstAdoptableOrdinal != null"
            variant="outline"
            size="sm"
            :aria-expanded="batchPanelOpen"
            data-cockpit-batch-adopt
            @click="batchPanelOpen = !batchPanelOpen"
          >
            批量采用
          </Button>

          <Button
            v-if="showReviewToggle"
            variant="outline"
            size="sm"
            :aria-expanded="reviewPanelOpen"
            data-cockpit-review-toggle
            @click="reviewPanelOpen = !reviewPanelOpen"
          >
            {{ reviewToggleLabel }}
          </Button>

          <Button
            v-if="layoutMode === 'table' && props.showExpandTable && !props.railCollapsed"
            variant="outline"
            size="sm"
            data-expand-full-table
            @click="emit('toggle-rail')"
          >
            展开全宽表格
          </Button>

          <SegmentedControl
            :model-value="layoutMode"
            :options="layoutOptions"
            size="sm"
            aria-label="切换驾驶舱布局"
            @update:model-value="onLayoutChange"
          />
        </div>
      </div>

      <!-- 批量采用内联确认条（绝不使用朱砂按钮，确认动作使用 default 黛蓝） -->
      <section
        v-if="batchPanelOpen && firstAdoptableOrdinal != null"
        class="mt-3 shrink-0 rounded-lg border border-mist-line bg-paper-surface p-3"
        :class="layoutMode === 'table' ? 'max-h-40 overflow-y-auto' : ''"
        aria-label="批量采用确认"
        data-cockpit-batch-panel
      >
        <div class="flex flex-wrap items-center gap-2">
          <Button
            variant="outline"
            size="sm"
            data-cockpit-batch-select-all
            @click="toggleSelectAll"
          >
            {{ selectionComplete && selectedOrdinals.length ? '取消全选' : '全选可采用' }}
          </Button>
          <span v-if="selectionComplete && selectedOrdinals.length > 0" class="text-caption text-ink-secondary">
            已选 <strong class="font-mono tabular-nums text-ink">{{ selectedOrdinals.length }}</strong> 章（连续）
          </span>
          <Button
            v-if="selectionComplete && selectedOrdinals.length > 0"
            class="ml-auto"
            variant="default"
            size="sm"
            :loading="runBusy === 'adopting'"
            data-cockpit-batch-confirm
            @click="store.adoptSelected()"
          >
            确认采用 {{ selectedOrdinals.length }} 章
          </Button>
        </div>
        <ul v-if="conflicts.length" class="mt-2 space-y-1" data-cockpit-batch-conflicts>
          <li v-for="(conflict, index) in conflicts" :key="index" class="text-caption leading-5 text-cinnabar">
            {{ conflict.ordinal ? `第 ${conflict.ordinal} 章：` : '' }}{{ conflict.message }}
          </li>
        </ul>
        <p
          v-if="conflicts.some((c) => c.type === 'DRAFT_VERSION')"
          class="mt-1 text-caption leading-5 text-ink-secondary"
        >
          草稿已被手动编辑或填入正文，修订号不匹配。请到章节创作台删除该章草稿后重新采用，或换版重写该章。
        </p>
      </section>

      <!-- 5. 主内容区：卡片视图 / 全景进度表 -->
      <div
        v-if="layoutMode === 'cards'"
        :class="['mt-4 space-y-5', props.showExpandTable && props.railCollapsed ? 'lg:pr-14' : '']"
        data-cockpit-cards
      >
        <div
          v-if="!visibleGroups.length"
          class="flex flex-col items-center justify-center gap-3 rounded-lg border border-mist-line bg-paper-surface px-6 py-12 text-center"
        >
          <p class="text-body-sm text-ink-secondary">
            {{ planSpine.length === 0 ? '暂无可展示的卷章。' : '当前筛选下暂无章节。' }}
          </p>
          <Button
            v-if="planSpine.length > 0 && filter !== 'all'"
            variant="outline"
            size="sm"
            data-cockpit-filter-reset
            @click="filter = 'all'"
          >
            重置筛选
          </Button>
        </div>

        <section
          v-for="group in visibleGroups"
          :key="group.key"
          class="space-y-3"
          :data-cockpit-group="group.key"
        >
          <button
            type="button"
            class="flex w-full items-center gap-2 rounded-md border border-transparent px-1 py-1 text-left transition-colors hover:border-mist-line hover:bg-paper-surface/70 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            :aria-expanded="filter !== 'all' || !collapsedGroups[group.key]"
            :data-cockpit-vol-toggle="group.key"
            @click="toggleGroup(group.key)"
          >
            <span class="min-w-0 truncate font-book text-body-sm font-semibold text-ink">
              <template v-if="group.volumeNo">卷{{ cnNumber(group.volumeNo) }} · </template>{{ group.title }}
            </span>
            <span class="shrink-0 text-caption text-ink-tertiary">{{ group.rangeLabel }}</span>
            <span class="ml-auto shrink-0 font-mono text-caption tabular-nums text-ink-secondary">
              已采用 {{ group.adoptedCount }}/{{ group.totalCount }}
            </span>
            <span class="shrink-0 text-caption text-ink-tertiary" aria-hidden="true">
              {{ filter === 'all' && collapsedGroups[group.key] ? '▸' : '▾' }}
            </span>
          </button>

          <div
            v-show="filter !== 'all' || !collapsedGroups[group.key]"
            class="grid gap-3"
            :class="cardGridClass"
          >
            <CockpitChapterCard
              v-for="item in group.chapters"
              :key="`${group.key}-${item.chapter.ordinal}`"
              :index="item.index"
              :chapter="item.chapter"
              :live-draft="item.liveDraft"
              :selected="item.chapter.ordinal === selectedOrdinal"
              :adopting="runBusy === 'adopting'"
              :retrying="runBusy === 'retrying'"
              @inspect="emit('inspect-chapter', $event)"
              @handle-conflict="emit('handle-conflict', $event)"
              @adopt="store.adoptChapter($event)"
              @rewrite="store.openRewrite($event)"
            />
          </div>
        </section>
      </div>

      <div
        v-else
        :class="[
          'mt-4 min-h-[320px] lg:min-h-0 lg:flex-1 lg:overflow-hidden',
          props.showExpandTable && props.railCollapsed ? 'lg:pr-14' : '',
        ]"
        data-cockpit-matrix-pane
      >
        <RunMatrixView
          :filter="filter"
          @reset-filter="filter = 'all'"
          @inspect-chapter="emit('inspect-chapter', $event)"
          @handle-conflict="emit('handle-conflict', $event)"
          @rewrite-chapter="(chapter) => void store.openRewrite(chapter)"
          @adopt-chapter="(chapter) => void store.adoptChapter(chapter)"
        />
      </div>
    </div>
  </div>
</template>
