<script setup lang="ts">
/**
 * 整书创作 · 双模式工作台（全景驾驶舱 ↔ 章节审阅）：
 * - cockpit 模式（有任务且非专注态默认）：中栏展示 AttentionBar + WholeBookCockpit，
 *   左栏卷脊收起，右栏 Copilot 副驾保持挂载（桌面端可折叠并持久化）。
 * - reader 模式：≥1280px 左栏卷脊 + 中栏阅读流水线（RunBoard）+ 右栏决策轨；
 *   1024–1279px 右栏收为边缘把手抽屉（同一 WorkRail 实例）；<1024px 章目 ↔ 详情切换。
 * - 专注阅读：隐藏左栏、任务条与右栏，中栏单列；Esc 或章头按钮退出。
 * - 旧版规划横幅 / RAG 警告 / 选中提示固定在中栏顶部，不随稿纸滚动。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Button } from '@/components/ui'
import { useResizablePanes } from '@/composables/useResizablePanes'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { PlanSpineChapter } from '@/utils/planProgress'
import AttentionBar from './AttentionBar.vue'
import PlanSpine from './PlanSpine.vue'
import RewriteDialog from './RewriteDialog.vue'
import RunBoard from './RunBoard.vue'
import RunTaskStrip from './RunTaskStrip.vue'
import WholeBookCockpit from './WholeBookCockpit.vue'
import WorkRail from './WorkRail.vue'
import { provideStudioFocus } from './studioFocus'
import { injectStudioShell, type StudioWorkspaceMode } from './studioShell'

const props = withDefaults(defineProps<{
  bookName?: string
  defaultMode?: StudioWorkspaceMode
}>(), {
  bookName: undefined,
  defaultMode: 'cockpit',
})

const emit = defineEmits<{
  history: []
  extend: []
  derive: []
}>()

const store = useWholeBook()
const {
  plan, run, runPlan, selectionNotice, selectedOrdinal, planSpine, pendingRequest, pendingProposal,
} = store

/* ---------------- 视口分档：窄 <1024 / 中 1024–1279 / 宽 ≥1280 ---------------- */

const viewportWidth = ref(typeof window !== 'undefined' ? window.innerWidth : 1280)
const isNarrow = computed(() => viewportWidth.value < 1024)
const isMid = computed(() => viewportWidth.value >= 1024 && viewportWidth.value < 1280)
const isWide = computed(() => viewportWidth.value >= 1280)

const mobileView = ref<'list' | 'detail'>('list')
const rightPane = ref<HTMLElement | null>(null)

function updateViewport() {
  viewportWidth.value = window.innerWidth
  if (!isMid.value) drawerOpen.value = false
}

/* ---------------- 工作模式（驾驶舱 ↔ 审阅） ---------------- */

const shell = injectStudioShell()
const localMode = ref<StudioWorkspaceMode>(props.defaultMode)
const mode = computed<StudioWorkspaceMode>(() => (shell ? shell.workspaceMode.value : localMode.value))

function setMode(next: StudioWorkspaceMode) {
  if (shell) shell.workspaceMode.value = next
  else localMode.value = next
}

/* ---------------- 专注阅读（纯 UI 状态，provide 给章头与浮动坞） ---------------- */

const focusMode = ref(false)

function toggleFocus() {
  focusMode.value = !focusMode.value
  if (focusMode.value) drawerOpen.value = false
}

provideStudioFocus({ focusMode, toggleFocus })

const isCockpit = computed(() => !!run.value && !focusMode.value && mode.value === 'cockpit')

/* ---------------- 桌面端右栏折叠偏好（持久化） ---------------- */

const RAIL_COLLAPSE_KEY = 'lingmo:studio-rail-collapsed'

function readCollapsedPref(): boolean {
  try {
    return typeof window !== 'undefined' && window.localStorage.getItem(RAIL_COLLAPSE_KEY) === '1'
  } catch {
    return false
  }
}

const railCollapsed = ref(readCollapsedPref())

function setRailCollapsed(next: boolean) {
  railCollapsed.value = next
  try {
    if (typeof window !== 'undefined') window.localStorage.setItem(RAIL_COLLAPSE_KEY, next ? '1' : '0')
  } catch {
    /* 存储不可用时仅保留内存态 */
  }
}

/* ---------------- 右栏抽屉（中宽 / 专注态覆盖层） ---------------- */

const drawerOpen = ref(false)

function openDrawer() {
  drawerOpen.value = true
}

function closeDrawer() {
  drawerOpen.value = false
}

function onRailHandleClick() {
  if (isWide.value) {
    setRailCollapsed(false)
    return
  }
  openDrawer()
}

const pendingCount = computed(
  () => (pendingRequest.value ? 1 : 0) + (pendingProposal.value ? 1 : 0) + store.totalPendingContinuity.value,
)

/* ---------------- 旧版规划横幅（固定在中栏顶部） ---------------- */

const isOldPlan = computed(() => !!run.value && !!plan.value && run.value.run.planId !== plan.value.id)
const oldRevision = computed(() => runPlan.value?.revision ?? run.value?.run.planVersion ?? '?')
const currentRevision = computed(() => plan.value?.revision ?? '?')
const addedChaptersNote = computed(() => {
  const oldChapters = runPlan.value?.content?.chapters ?? []
  const newChapters = plan.value?.content?.chapters ?? []
  if (!oldChapters.length || newChapters.length <= oldChapters.length) return ''
  const start = oldChapters.length + 1
  const end = newChapters.length
  const count = end - start + 1
  const range = start === end ? `第 ${start} 章` : `第 ${start}–${end} 章`
  return `，新版新增 ${count} 章（${range}）`
})

/* ---------------- 选中章展示（窄屏详情顶栏） ---------------- */

const selectedChapter = computed<PlanSpineChapter | null>(() => {
  for (const group of planSpine.value) {
    const hit = group.chapters.find((chapter) => chapter.ordinal === selectedOrdinal.value)
    if (hit) return hit
  }
  return null
})

/* ---------------- 网格与右栏容器类 ---------------- */

const panes = useResizablePanes({
  storageKey: 'lingmo:studio-panes',
  left: { defaultWidth: 292, min: 240, max: 380 },
  right: { defaultWidth: 368, min: 320, max: 480 },
})
const { leftWidth, rightWidth } = panes
const showLeftPane = computed(() => !focusMode.value && !isCockpit.value && (!isNarrow.value || mobileView.value === 'list'))
const showRightRail = computed(() => !!run.value && isWide.value && !focusMode.value && !railCollapsed.value)
const showLeftSplitter = computed(() => showLeftPane.value && isWide.value && !!run.value)
const showRightSplitter = computed(() => showRightRail.value)

const wideGridStyle = computed(() => {
  if (!isWide.value || focusMode.value || !run.value) return undefined
  if (showLeftSplitter.value && showRightSplitter.value) {
    return { gridTemplateColumns: `${leftWidth.value}px 6px minmax(0,1fr) 6px ${rightWidth.value}px` }
  }
  if (showRightSplitter.value) {
    return { gridTemplateColumns: `minmax(0,1fr) 6px ${rightWidth.value}px` }
  }
  if (showLeftSplitter.value) {
    return { gridTemplateColumns: `${leftWidth.value}px 6px minmax(0,1fr)` }
  }
  return { gridTemplateColumns: 'minmax(0,1fr)' }
})

const gridClass = computed(() => {
  if (focusMode.value || isNarrow.value) return 'grid-cols-1'
  if (isCockpit.value) {
    return showRightRail.value
      ? 'grid-cols-1 min-[1280px]:grid-cols-[minmax(0,1fr)_360px] xl:grid-cols-[minmax(0,1fr)_340px] 2xl:grid-cols-[minmax(0,1fr)_368px]'
      : 'grid-cols-1'
  }
  // 无任务态或桌面端收起副驾：右栏收起，两栏给启动表单或稿纸更宽舞台
  if (!run.value || (isWide.value && railCollapsed.value)) {
    return 'lg:grid-cols-[280px_minmax(0,1fr)] xl:grid-cols-[300px_minmax(0,1fr)] 2xl:grid-cols-[320px_minmax(0,1fr)]'
  }
  return 'lg:grid-cols-[280px_minmax(0,1fr)] min-[1280px]:grid-cols-[280px_minmax(0,1fr)_360px] xl:grid-cols-[300px_minmax(0,1fr)_340px] 2xl:grid-cols-[320px_minmax(0,1fr)_368px]'
})

const railAsDrawer = computed(() => drawerOpen.value && (focusMode.value || !isWide.value))

const railPaneClass = computed(() => {
  if (railAsDrawer.value) {
    return 'fixed inset-y-0 right-0 z-[60] flex w-[340px] max-w-[92vw] flex-col overflow-hidden border-l border-mist-line bg-paper-surface shadow-overlay'
  }
  if (focusMode.value || !showRightRail.value) return 'hidden'
  return 'min-h-0 min-w-0 overflow-hidden bg-paper-surface'
})

/* ---------------- 左 → 右联动与窄屏分屏 ---------------- */

function scrollToTopAndFocus() {
  return nextTick().then(() => {
    const scroller = rightPane.value?.querySelector<HTMLElement>('[data-run-scroll]') ?? rightPane.value
    if (scroller) scroller.scrollTop = 0
    const heading = rightPane.value?.querySelector<HTMLElement>('[data-chapter-title]')
    heading?.focus?.({ preventScroll: true })
  })
}

async function onSelect() {
  if (isNarrow.value && !focusMode.value && mobileView.value !== 'detail') {
    mobileView.value = 'detail'
    try {
      window.history.pushState({ ...(window.history.state ?? {}), lingmoStudioDetail: true }, '')
    } catch {
      /* 历史栈不可写时仍保证视图切换 */
    }
  }
  await scrollToTopAndFocus()
}

function onLocate() {
  void scrollToTopAndFocus()
}

/** 任务条卡点徽章 / 注意力条「去处理」：驾驶舱下钻阅读台，阅读态选中目标章并滚回顶部聚焦标题 */
function onLocateOrdinal(ordinal: number) {
  if (isCockpit.value) {
    void onCockpitInspect(ordinal)
    return
  }
  if (!store.selectOrdinal(ordinal)) return
  void scrollToTopAndFocus()
}

/** 驾驶舱卡片「审阅」：切至 reader、选中章并在窄屏进入详情视图 */
async function onCockpitInspect(ordinal: number) {
  if (!store.selectOrdinal(ordinal)) return
  setMode('reader')
  if (isNarrow.value && !focusMode.value && mobileView.value !== 'detail') {
    mobileView.value = 'detail'
    try {
      window.history.pushState({ ...(window.history.state ?? {}), lingmoStudioDetail: true }, '')
    } catch {
      /* 历史栈不可写时仍保证视图切换 */
    }
  }
  await scrollToTopAndFocus()
}

/** 驾驶舱卡片「处理冲突」：无候选且无连续性待裁定则下钻阅读台重试；否则选中章并展开副驾待办 */
function onCockpitConflict(ordinal: number) {
  const chapter = run.value?.chapters.find((c) => c.ordinal === ordinal)
  if (chapter?.candidateId == null && (chapter?.pendingContinuityCount ?? 0) === 0) {
    void onCockpitInspect(ordinal)
    return
  }
  if (!store.selectOrdinal(ordinal)) return
  ensureRailVisibleAndTodo()
}

function onBackToCockpit() {
  setMode('cockpit')
}

/* ---------------- 右栏入口 ---------------- */

const workRailRef = ref<InstanceType<typeof WorkRail> | null>(null)
const highlightQuery = ref<string | null>(null)
const highlightSeq = ref(0)

/** 驾驶舱模式下 ChapterWorkbench 未挂载，需主动按选中章预载候选或清空无候选章残留供副驾读取 */
watch(
  () => {
    const ordinal = selectedOrdinal.value
    const chapter = ordinal == null ? null : (run.value?.chapters ?? []).find((c) => c.ordinal === ordinal) ?? null
    return [isCockpit.value, ordinal, chapter?.chapterKey ?? null, chapter?.candidateId ?? null] as const
  },
  ([cockpit, ordinal]) => {
    if (!cockpit || ordinal == null) return
    const chapter = (run.value?.chapters ?? []).find((c) => c.ordinal === ordinal)
    if (chapter) void store.openChapter(chapter)
  },
  { immediate: true },
)

/** 在驾驶舱内点击原句证据时先切至阅读器并等待 ChapterWorkbench 挂载，中宽抽屉同步收起避免遮挡高亮段落 */
async function onLocateEvidence(query: string) {
  if (railAsDrawer.value) drawerOpen.value = false
  if (isCockpit.value) {
    setMode('reader')
    if (isNarrow.value && !focusMode.value && mobileView.value !== 'detail') {
      mobileView.value = 'detail'
      try {
        window.history.pushState({ ...(window.history.state ?? {}), lingmoStudioDetail: true }, '')
      } catch {
        /* 历史栈不可写时仍保证视图切换 */
      }
    }
    await nextTick()
  }
  highlightQuery.value = query
  highlightSeq.value += 1
}

/** 任何紧急冲突/待办触发都自动展开已收起的副驾并切至待办页签 */
function ensureRailVisibleAndTodo() {
  if (isWide.value && !focusMode.value) {
    if (railCollapsed.value) setRailCollapsed(false)
    void nextTick(() => workRailRef.value?.openTodo())
    return
  }
  if (isMid.value || focusMode.value) {
    drawerOpen.value = true
    void nextTick(() => workRailRef.value?.openTodo())
    return
  }
  if (isNarrow.value) {
    workRailRef.value?.openDialogue()
  }
}

watch(
  () => shell?.todoOpenTick.value ?? 0,
  (tick, prev) => {
    if (tick > 0 && tick !== prev) ensureRailVisibleAndTodo()
  },
)

function onOpenTodo() {
  ensureRailVisibleAndTodo()
}

function onOpenDialogue() {
  if (focusMode.value || isMid.value) {
    drawerOpen.value = true
    void nextTick(() => workRailRef.value?.openTodo())
    return
  }
  if (isWide.value && railCollapsed.value) {
    setRailCollapsed(false)
    void nextTick(() => workRailRef.value?.openDialogue())
    return
  }
  workRailRef.value?.openDialogue()
}

function onOpenEvidence() {
  if (focusMode.value || isMid.value) {
    drawerOpen.value = true
    void nextTick(() => workRailRef.value?.openEvidence())
    return
  }
  if (isWide.value && railCollapsed.value) {
    setRailCollapsed(false)
    void nextTick(() => workRailRef.value?.openEvidence())
    return
  }
  workRailRef.value?.openEvidence()
}

function onRailOpenDrawer() {
  drawerOpen.value = true
}

/* ---------------- 窄屏返回 ---------------- */

function backToList() {
  mobileView.value = 'list'
  if (typeof window !== 'undefined' && window.history.state?.lingmoStudioDetail) {
    try {
      window.history.back()
    } catch {
      /* 忽略历史栈错误 */
    }
  }
}

function onPopState() {
  if (isNarrow.value && mobileView.value === 'detail') mobileView.value = 'list'
}

function onKeydown(event: KeyboardEvent) {
  if (event.key !== 'Escape') return
  if (event.defaultPrevented || store.rewrite.chapterKey) return
  if (document.querySelector('[role="dialog"]')) return
  if (drawerOpen.value) {
    drawerOpen.value = false
    return
  }
  if (focusMode.value) focusMode.value = false
}

onMounted(() => {
  updateViewport()
  window.addEventListener('resize', updateViewport)
  window.addEventListener('popstate', onPopState)
  window.addEventListener('keydown', onKeydown)
  if (isOldPlan.value && !runPlan.value) void store.syncRunPlan()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', updateViewport)
  window.removeEventListener('popstate', onPopState)
  window.removeEventListener('keydown', onKeydown)
  if (isNarrow.value && typeof window !== 'undefined' && window.history.state?.lingmoStudioDetail) {
    try {
      window.history.replaceState({ ...(window.history.state ?? {}), lingmoStudioDetail: undefined }, '')
    } catch {
      /* ignore */
    }
  }
})
</script>

<template>
  <section
    class="relative flex h-full min-h-0 w-full flex-col overflow-hidden"
    :data-narrow="isNarrow ? 'true' : undefined"
    :data-mobile-view="mobileView"
    :data-focus="focusMode ? 'true' : undefined"
    data-studio-workspace
  >
    <!-- 全局任务胶囊条（专注态隐藏） -->
    <RunTaskStrip
      v-show="!focusMode && !!run"
      class="shrink-0"
      :rail-collapsed="railCollapsed"
      :show-rail-toggle="isWide && !focusMode"
      data-focus-hidden
      @select-chapter="onLocateOrdinal"
      @toggle-rail="setRailCollapsed(!railCollapsed)"
    />

    <div
      class="grid min-h-0 flex-1 overflow-hidden"
      :class="gridClass"
      :style="wideGridStyle"
      data-studio-grid
    >
      <!-- 左栏：卷脊导航（独立滚动，驾驶舱模式收起） -->
      <div
        v-show="showLeftPane"
        class="flex min-h-0 min-w-0 flex-col overflow-y-auto bg-paper"
        data-spine-pane
      >
        <div
          v-if="isNarrow && !focusMode && !!run"
          class="flex shrink-0 items-center justify-end border-b border-mist-line bg-paper-surface px-3 py-2"
        >
          <button
            type="button"
            class="inline-flex items-center gap-1 rounded-md border border-mist-line bg-paper px-2.5 py-1 text-caption font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            data-mobile-rail-trigger
            @click="workRailRef?.openDialogue()"
          >
            <span>{{ pendingCount > 0 ? `待办 ${pendingCount}` : '待办与对话' }}</span>
          </button>
        </div>
        <PlanSpine
          :book-name="props.bookName"
          :show-back-to-cockpit="!!run"
          @back-to-cockpit="onBackToCockpit"
          @select="onSelect"
          @history="emit('history')"
          @extend="emit('extend')"
          @derive="emit('derive')"
        />
      </div>

      <!-- 左侧分隔线（≥1280px 审阅三栏可拖拽/键盘调节/双击重置） -->
      <div
        v-if="showLeftSplitter"
        role="separator"
        aria-orientation="vertical"
        aria-label="调整左侧卷章导航宽度"
        :aria-valuemin="240"
        :aria-valuemax="380"
        :aria-valuenow="leftWidth"
        tabindex="0"
        class="group relative z-10 flex cursor-col-resize items-center justify-center bg-transparent transition-colors hover:bg-ink-indigo/15 focus-visible:bg-ink-indigo/20 focus-visible:outline-none"
        data-splitter="left"
        @pointerdown="panes.startDragLeft"
        @keydown="panes.onKeyResizeLeft"
        @dblclick="panes.resetLeft"
      >
        <span class="h-8 w-px rounded-full bg-mist-line transition-colors group-hover:bg-ink-indigo group-focus-visible:bg-ink-indigo" aria-hidden="true" />
      </div>

      <!-- 中栏：全景驾驶舱 或 阅读流水线 -->
      <div
        v-show="isCockpit || focusMode || !isNarrow || mobileView === 'detail'"
        ref="rightPane"
        class="flex min-h-0 min-w-0 flex-col overflow-hidden bg-paper"
        data-run-pane
      >
        <!-- 窄屏驾驶舱：始终可达的待办/对话抽屉入口 -->
        <div
          v-if="isNarrow && isCockpit"
          class="flex h-11 shrink-0 items-center justify-between gap-2 border-b border-mist-line bg-paper-surface px-3"
          data-mobile-cockpit-bar
        >
          <span class="text-caption font-medium text-ink-secondary">全景驾驶舱</span>
          <button
            type="button"
            class="inline-flex shrink-0 items-center gap-1 rounded-md border border-mist-line bg-paper px-2.5 py-1 text-caption font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            data-mobile-rail-trigger
            @click="workRailRef?.openDialogue()"
          >
            <span>{{ pendingCount > 0 ? `待办 ${pendingCount}` : '待办 / 对话' }}</span>
          </button>
        </div>

        <!-- 窄屏详情：返回全景 / 返回章目（文案「卷章」）+ 待办/对话抽屉入口 -->
        <div
          v-if="isNarrow && !focusMode && !isCockpit"
          class="flex h-11 shrink-0 items-center gap-2 border-b border-mist-line bg-paper-surface px-3"
          data-mobile-detail-bar
        >
          <button
            v-if="run"
            type="button"
            class="inline-flex shrink-0 items-center gap-1 rounded-sm px-1.5 py-1 text-xs font-medium text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            aria-label="返回全景驾驶舱"
            data-mobile-back-cockpit
            @click="onBackToCockpit"
          >
            <span aria-hidden="true">←</span>
            全景
          </button>
          <button
            type="button"
            class="inline-flex shrink-0 items-center gap-1 rounded-sm px-1.5 py-1 text-xs font-medium text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            aria-label="返回章目"
            data-mobile-back
            @click="backToList"
          >
            <span aria-hidden="true">←</span>
            卷章
          </button>
          <span v-if="selectedChapter" class="min-w-0 flex-1 truncate text-right text-caption text-ink-tertiary">
            第 {{ selectedChapter.ordinal }} 章 · {{ selectedChapter.text }}
          </span>
          <button
            v-if="run"
            type="button"
            class="inline-flex shrink-0 items-center gap-1 rounded-md border border-mist-line bg-paper px-2 py-1 text-caption font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            data-mobile-rail-trigger
            @click="workRailRef?.openDialogue()"
          >
            <span>{{ pendingCount > 0 ? `待办 ${pendingCount}` : '对话' }}</span>
          </button>
        </div>

        <!-- 旧版规划提示：固定在右栏顶部，查看新版打开版本历史且不自动切换 -->
        <div
          v-if="isOldPlan"
          class="flex shrink-0 flex-wrap items-start gap-2.5 border-b border-warning/30 bg-warning-wash px-4 py-2.5 text-xs leading-5 text-ink-secondary"
          role="status"
          data-old-plan-banner
        >
          <span class="font-semibold text-warning" aria-hidden="true">⚠</span>
          <p class="min-w-0 flex-1">
            <b class="font-semibold text-ink">本任务基于旧确认版（规划第 {{ oldRevision }} 版）</b>，当前规划已更新到第 {{ currentRevision }} 版{{ addedChaptersNote }}。本任务仍按第 {{ oldRevision }} 版执行，不会自动切换。
          </p>
          <Button variant="outline" size="sm" data-old-plan-history @click="emit('history')">查看新版</Button>
        </div>

        <!-- 书级 RAG 警告：Embedding 鉴权失败等确定性故障常驻提示，不打断正文流程 -->
        <div
          v-if="run?.ragWarning"
          class="flex shrink-0 flex-wrap items-start gap-2.5 border-b border-warning/30 bg-warning-wash px-4 py-2.5 text-xs leading-5 text-ink-secondary"
          role="status"
          data-rag-warning
        >
          <span class="font-semibold text-warning" aria-hidden="true">⚠</span>
          <p class="min-w-0 flex-1">{{ run.ragWarning.message }}</p>
        </div>

        <!-- 选中章失效兜底提示 -->
        <p
          v-if="selectionNotice"
          class="shrink-0 border-b border-mist-line bg-paper-surface px-4 py-2 text-caption text-ink-secondary"
          role="status"
          data-selection-notice
        >
          {{ selectionNotice }}
        </p>

        <template v-if="isCockpit">
          <AttentionBar
            @open-dialogue="onOpenDialogue"
            @open-todo="onOpenTodo"
            @locate="onLocateOrdinal"
          />
          <WholeBookCockpit
            class="min-h-0 flex-1"
            :rail-collapsed="railCollapsed"
            :show-expand-table="isWide"
            @inspect-chapter="onCockpitInspect"
            @handle-conflict="onCockpitConflict"
            @toggle-rail="setRailCollapsed(!railCollapsed)"
            @history="emit('history')"
            @extend="emit('extend')"
            @derive="emit('derive')"
          />
        </template>
        <RunBoard
          v-else
          class="min-h-0 flex-1"
          :narrow="isNarrow && !focusMode"
          :highlight-query="highlightQuery"
          :highlight-seq="highlightSeq"
          @locate="onLocate"
          @open-dialogue="onOpenDialogue"
          @open-evidence="onOpenEvidence"
          @open-todo="onOpenTodo"
          @select-chapter="onLocateOrdinal"
        />
      </div>

      <!-- 右侧分隔线（≥1280px 副驾展开时可拖拽/键盘调节/双击重置） -->
      <div
        v-if="showRightSplitter"
        role="separator"
        aria-orientation="vertical"
        aria-label="调整右侧工作轨宽度"
        :aria-valuemin="320"
        :aria-valuemax="480"
        :aria-valuenow="rightWidth"
        tabindex="0"
        class="group relative z-10 flex cursor-col-resize items-center justify-center bg-transparent transition-colors hover:bg-ink-indigo/15 focus-visible:bg-ink-indigo/20 focus-visible:outline-none"
        data-splitter="right"
        @pointerdown="panes.startDragRight"
        @keydown="panes.onKeyResizeRight"
        @dblclick="panes.resetRight"
      >
        <span class="h-8 w-px rounded-full bg-mist-line transition-colors group-hover:bg-ink-indigo group-focus-visible:bg-ink-indigo" aria-hidden="true" />
      </div>

      <!-- 右栏：决策轨（无任务时整体收起；切换模式不卸载同一实例） -->
      <div v-if="run" v-show="railAsDrawer || showRightRail" :class="railPaneClass" data-work-rail-pane>
        <WorkRail
          ref="workRailRef"
          :drawer="railAsDrawer"
          :collapsible="isWide && !focusMode && !railAsDrawer"
          @close="closeDrawer"
          @collapse="setRailCollapsed(true)"
          @open-drawer="onRailOpenDrawer"
          @locate-evidence="onLocateEvidence"
          @jump-chapter="onLocateOrdinal"
        />
      </div>
    </div>

    <!-- 抽屉遮罩（中宽 / 专注态） -->
    <div
      v-if="railAsDrawer"
      class="fixed inset-0 z-[59] bg-ink/20"
      aria-hidden="true"
      data-rail-scrim
      @click="closeDrawer"
    />

    <!-- 右边缘把手：中宽屏抽屉收起 或 宽屏桌面副驾收起时显示 -->
    <button
      v-if="!!run && !focusMode && ((isMid && !drawerOpen) || (isWide && railCollapsed))"
      type="button"
      class="absolute right-0 top-1/2 z-30 inline-flex -translate-y-1/2 items-center gap-1.5 rounded-l-md border border-r-0 px-1.5 py-3 text-caption font-semibold shadow-overlay transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 [writing-mode:vertical-rl]"
      :class="pendingCount
        ? 'border-ink-indigo bg-ink-indigo text-paper-surface hover:bg-ink-indigo/90'
        : 'border-mist-line bg-paper-surface text-ink-secondary hover:border-ink-indigo/40 hover:text-ink'"
      :aria-label="pendingCount ? `有 ${pendingCount} 项待办，展开待办抽屉` : '展开对话与依据抽屉'"
      data-rail-handle
      @click="onRailHandleClick"
    >
      <span>{{ pendingCount ? `待办 ${pendingCount}` : '对话' }}</span>
    </button>

    <!-- 根级换版重写弹窗（统一承接章头、专注坞、待办冲突面板入口） -->
    <RewriteDialog />
  </section>
</template>