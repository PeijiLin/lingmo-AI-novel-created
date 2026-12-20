<script setup lang="ts">
/**
 * 工作台壳（CreationShell）：沉浸式创作布局
 * 顶栏（返回 / 书名 / 保存状态 / 专注 / 发布）+ 左章节树 + 中稿纸 + 右流水线面板。
 * 顶栏可经 `header` 插槽整体替换（CreatorTopBar）；右栏 ≥lg 常驻，可折叠为窄图标条。
 *
 * 移动端（<md）：默认仍只显示中栏；传 mobilePanel 后三栏变为单选面板，
 * 由页面通过 `#mobile-nav` 插槽提供底部切换条（v-model:mobile-panel）。
 */
import { computed } from 'vue'

export type MobilePanel = 'left' | 'main' | 'right'

const props = defineProps<{
  /** 书名（顶栏展示） */
  bookTitle?: string
  /** 章节题（顶栏展示） */
  chapterTitle?: string
  /** 专注模式：隐藏左右侧栏，让稿纸独占宽度 */
  focusMode?: boolean
  /** 右侧流水线栏折叠为窄图标条（1024–1279px 默认折叠） */
  rightCollapsed?: boolean
  /** 移动端当前面板（不传则保持旧的仅中栏行为） */
  mobilePanel?: MobilePanel
}>()

const emit = defineEmits<{
  save: []
  publish: []
  back: []
  'update:mobilePanel': [panel: MobilePanel]
}>()

const panel = computed<MobilePanel>(() => props.mobilePanel ?? 'main')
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

    <!-- 三栏主体（移动端按 mobilePanel 单选） -->
    <div class="flex min-h-0 flex-1">
      <aside
        v-if="!focusMode"
        class="w-60 shrink-0 border-r border-mist-line bg-paper-surface md:flex md:flex-col"
        :class="mobilePanel && panel === 'left' ? 'flex flex-col' : 'hidden'"
        data-shell-left
      >
        <slot name="left" />
      </aside>
      <main
        class="flex min-w-0 flex-1 flex-col"
        :class="mobilePanel && panel !== 'main' ? 'hidden md:flex' : ''"
        data-shell-main
      >
        <slot />
      </main>
      <aside
        v-if="!focusMode"
        class="shrink-0 border-l border-mist-line bg-paper-surface md:hidden lg:flex lg:flex-col"
        :class="[
          rightCollapsed ? 'w-11' : 'w-[21rem]',
          mobilePanel && panel === 'right' ? 'flex flex-col' : 'hidden',
        ]"
        data-creation-right-rail
      >
        <slot name="right" />
      </aside>
    </div>

    <!-- 移动端底部面板切换 -->
    <nav
      v-if="$slots['mobile-nav']"
      class="shrink-0 border-t border-mist-line bg-paper-surface pb-[env(safe-area-inset-bottom)] md:hidden"
      aria-label="创作台面板"
    >
      <slot name="mobile-nav" />
    </nav>
  </div>
</template>
