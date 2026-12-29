<script setup lang="ts">
/**
 * 工作台壳（CreationShell）：沉浸式创作布局
 * 顶栏（返回 / 书名 / 保存状态 / 专注 / 发布）+ 左章节树 + 中稿纸 + 右流水线面板。
 * 顶栏可经 `header` 插槽整体替换（CreatorTopBar）；右栏 ≥lg 常驻，可折叠为窄图标条。
 */
import { useResizablePanes } from '@/composables/useResizablePanes'

defineProps<{
  /** 书名（顶栏展示） */
  bookTitle?: string
  /** 章节题（顶栏展示） */
  chapterTitle?: string
  /** 专注模式：隐藏左右侧栏，让稿纸独占宽度 */
  focusMode?: boolean
  /** 右侧流水线栏折叠为窄图标条（1024–1279px 默认折叠） */
  rightCollapsed?: boolean
}>()

const emit = defineEmits<{
  save: []
  publish: []
  back: []
}>()

const panes = useResizablePanes({
  storageKey: 'lingmo:creator-panes',
  left: { defaultWidth: 208, min: 192, max: 300 },
  right: { defaultWidth: 372, min: 320, max: 460 },
})
const { leftWidth, rightWidth } = panes
</script>

<template>
  <div class="flex h-screen flex-col overflow-hidden bg-paper">
    <!-- 顶栏 -->
    <header class="flex h-12 shrink-0 items-center gap-3 border-b border-mist-line bg-paper-surface px-3 sm:px-4">
      <slot name="header">
        <button
          type="button"
          class="inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          aria-label="返回工作台"
          @click="emit('back')"
        >
          <span aria-hidden="true">←</span>
          <span class="hidden sm:inline">工作台</span>
        </button>
        <div class="flex min-w-0 flex-1 items-center">
          <span class="max-w-40 shrink-0 truncate font-book text-sm font-semibold text-ink">{{ bookTitle || '未命名作品' }}</span>
          <span v-if="chapterTitle" class="ml-2 hidden text-xs text-ink-secondary sm:inline">{{ chapterTitle }}</span>
        </div>
        <slot name="actions" />
      </slot>
    </header>

    <!-- 三栏主体 -->
    <div class="flex min-h-0 flex-1">
      <aside
        v-if="!focusMode"
        class="hidden shrink-0 border-r border-mist-line bg-paper-surface md:flex md:flex-col"
        :style="{ width: `${leftWidth}px` }"
        data-creation-left-rail
      >
        <slot name="left" />
      </aside>
      <div
        v-if="!focusMode"
        role="separator"
        aria-orientation="vertical"
        aria-label="调整左侧章节目录宽度"
        :aria-valuemin="192"
        :aria-valuemax="300"
        :aria-valuenow="leftWidth"
        tabindex="0"
        data-splitter="left"
        class="group relative z-10 hidden w-1.5 shrink-0 cursor-col-resize items-center justify-center bg-transparent transition-colors hover:bg-ink-indigo/15 focus-visible:bg-ink-indigo/20 focus-visible:outline-none md:flex"
        @pointerdown="panes.startDragLeft"
        @keydown="panes.onKeyResizeLeft"
        @dblclick="panes.resetLeft"
      >
        <span class="h-8 w-px rounded-full bg-mist-line transition-colors group-hover:bg-ink-indigo group-focus-visible:bg-ink-indigo" aria-hidden="true" />
      </div>
      <main class="flex min-w-0 flex-1 flex-col">
        <slot />
      </main>
      <div
        v-if="!focusMode && !rightCollapsed"
        role="separator"
        aria-orientation="vertical"
        aria-label="调整右侧 AI 流水线宽度"
        :aria-valuemin="320"
        :aria-valuemax="460"
        :aria-valuenow="rightWidth"
        tabindex="0"
        data-splitter="right"
        class="group relative z-10 hidden w-1.5 shrink-0 cursor-col-resize items-center justify-center bg-transparent transition-colors hover:bg-ink-indigo/15 focus-visible:bg-ink-indigo/20 focus-visible:outline-none lg:flex"
        @pointerdown="panes.startDragRight"
        @keydown="panes.onKeyResizeRight"
        @dblclick="panes.resetRight"
      >
        <span class="h-8 w-px rounded-full bg-mist-line transition-colors group-hover:bg-ink-indigo group-focus-visible:bg-ink-indigo" aria-hidden="true" />
      </div>
      <aside
        v-if="!focusMode"
        class="hidden shrink-0 border-l border-mist-line bg-paper-surface lg:flex lg:flex-col"
        :class="rightCollapsed ? 'w-11' : undefined"
        :style="rightCollapsed ? undefined : { width: `${rightWidth}px` }"
        data-creation-right-rail
      >
        <slot name="right" />
      </aside>
    </div>
  </div>
</template>
