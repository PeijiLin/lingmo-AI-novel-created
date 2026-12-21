<script setup lang="ts">
/**
 * 整书创作 · 三栏工作台（方案 A）：
 * - ≥1120px：左栏卷脊导航 + 中栏任务与当前章工作区 + 右栏卡点/对话/依据，三栏各自滚动；
 * - 1024–1119px：左右两栏（右栏对话改走底部 Sheet）；窄屏（<1024px）：章目 ↔ 详情切换，返回先回章目；
 * - 旧版规划横幅只在中栏顶部出现，不自动切换当前查看规划；
 * - 选中提示（role=status）与左→右焦点联动（中栏滚回顶部 + 焦点移到章标题）。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { Button } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { PlanSpineChapter } from '@/utils/planProgress'
import PlanSpine from './PlanSpine.vue'
import RunBoard from './RunBoard.vue'
import WorkRail from './WorkRail.vue'

const props = defineProps<{ bookName?: string }>()

const emit = defineEmits<{
  history: []
  extend: []
  derive: []
}>()

const store = useWholeBook()
const {
  plan, run, runPlan, selectionNotice, selectedOrdinal, planSpine,
} = store

const isNarrow = ref(typeof window !== 'undefined' && window.innerWidth < 1024)
const mobileView = ref<'list' | 'detail'>('list')
const rightPane = ref<HTMLElement | null>(null)

function updateNarrow() {
  isNarrow.value = typeof window !== 'undefined' && window.innerWidth < 1024
}

/* ---------------- 旧版规划横幅（只在右栏顶部） ---------------- */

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

/* ---------------- 左 → 右联动与窄屏分屏 ---------------- */

function focusHeading() {
  const heading = rightPane.value?.querySelector<HTMLElement>('[data-chapter-title]')
  heading?.focus?.({ preventScroll: true })
}

async function scrollToTopAndFocus() {
  await nextTick()
  if (rightPane.value) rightPane.value.scrollTop = 0
  focusHeading()
}

async function onSelect(_chapter: PlanSpineChapter) {
  if (isNarrow.value && mobileView.value !== 'detail') {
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

/* ---------------- 右栏对话入口（宽屏页签 / 窄屏 Sheet 由 WorkRail 自行判断） ---------------- */

const workRailRef = ref<InstanceType<typeof WorkRail> | null>(null)

function onOpenDialogue() {
  workRailRef.value?.openDialogue()
}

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

onMounted(() => {
  updateNarrow()
  window.addEventListener('resize', updateNarrow)
  window.addEventListener('popstate', onPopState)
  if (isOldPlan.value && !runPlan.value) void store.syncRunPlan()
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', updateNarrow)
  window.removeEventListener('popstate', onPopState)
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
    class="grid h-full min-h-0 w-full grid-cols-1 overflow-hidden lg:grid-cols-[280px_minmax(0,1fr)] min-[1120px]:grid-cols-[280px_minmax(0,1fr)_360px] xl:grid-cols-[318px_minmax(0,1fr)_360px] 2xl:grid-cols-[340px_minmax(0,1fr)_380px]"
    :data-narrow="isNarrow ? 'true' : undefined"
    :data-mobile-view="mobileView"
    data-studio-workspace
  >
    <!-- 左栏：卷脊导航（独立滚动） -->
    <div
      v-show="!isNarrow || mobileView === 'list'"
      class="min-h-0 min-w-0 overflow-y-auto bg-paper"
      data-spine-pane
    >
      <PlanSpine
        :book-name="props.bookName"
        @select="onSelect"
        @history="emit('history')"
        @extend="emit('extend')"
        @derive="emit('derive')"
      />
    </div>

    <!-- 右栏：任务与当前章工作区（独立滚动） -->
    <div
      v-show="!isNarrow || mobileView === 'detail'"
      ref="rightPane"
      class="min-h-0 min-w-0 overflow-y-auto bg-paper"
      data-run-pane
    >
      <!-- 窄屏详情：返回章目（文案「卷章」） -->
      <div
        v-if="isNarrow"
        class="flex h-11 items-center gap-2 border-b border-mist-line bg-paper-surface px-3"
        data-mobile-detail-bar
      >
        <button
          type="button"
          class="inline-flex items-center gap-1 rounded-sm px-1.5 py-1 text-xs font-medium text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          aria-label="返回章目"
          data-mobile-back
          @click="backToList"
        >
          <span aria-hidden="true">←</span>
          卷章
        </button>
        <span v-if="selectedChapter" class="ml-auto truncate text-caption text-ink-tertiary">
          第 {{ selectedChapter.ordinal }} 章 · {{ selectedChapter.text }}
        </span>
      </div>

      <!-- 旧版规划提示：只出现在右栏顶部，查看新版打开版本历史且不自动切换 -->
      <div
        v-if="isOldPlan"
        class="flex flex-wrap items-start gap-2.5 border-b border-warning/30 bg-warning-wash px-4 py-2.5 text-xs leading-5 text-ink-secondary"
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
        class="flex flex-wrap items-start gap-2.5 border-b border-warning/30 bg-warning-wash px-4 py-2.5 text-xs leading-5 text-ink-secondary"
        role="status"
        data-rag-warning
      >
        <span class="font-semibold text-warning" aria-hidden="true">⚠</span>
        <p class="min-w-0 flex-1">{{ run.ragWarning.message }}</p>
      </div>

      <!-- 选中章失效兜底提示 -->
      <p
        v-if="selectionNotice"
        class="border-b border-mist-line bg-paper-surface px-4 py-2 text-caption text-ink-secondary"
        role="status"
        data-selection-notice
      >
        {{ selectionNotice }}
      </p>

      <RunBoard @locate="onLocate" @open-dialogue="onOpenDialogue" />
    </div>

    <!-- 右栏：卡点 / 对话 / 依据（≥1120px 常驻；窄屏由 WorkRail 底部 Sheet 承接对话） -->
    <div
      class="hidden min-h-0 min-w-0 overflow-hidden bg-paper-surface min-[1120px]:block"
      data-work-rail-pane
    >
      <WorkRail ref="workRailRef" />
    </div>
  </section>
</template>
