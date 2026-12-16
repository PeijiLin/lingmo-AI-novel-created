<script setup lang="ts">
/**
 * 沉浸阅读壳（ReaderShell）
 * - 独立于门户 AppShell：无门户顶栏/底栏/页脚，主题作用于整个视口。
 * - 顶部细栏下滑自动隐藏，上滑或回到顶部唤出；尊重 data-motion 与 reduced-motion。
 * - ≥lg 目录常驻左侧可折叠，<lg 由页面通过 Sheet 打开。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { RouterLink } from 'vue-router'
import { ArrowLeft } from 'lucide-vue-next'
import { cn } from '@/utils/cn'

const props = withDefaults(
  defineProps<{
    /** 阅读主题：paper / sepia / night */
    theme?: string
    /** 返回目标 */
    backTo: string
    backLabel?: string
    /** 顶栏是否常显（如设置面板打开时） */
    forceShowBar?: boolean
    /** ≥lg 左侧目录是否展开 */
    catalogOpen?: boolean
  }>(),
  { theme: 'paper', backLabel: '返回', forceShowBar: false, catalogOpen: true },
)

const hidden = ref(false)
let lastY = 0
let ticking = false

function updateBar() {
  ticking = false
  if (props.forceShowBar) {
    hidden.value = false
    lastY = window.scrollY
    return
  }
  const y = window.scrollY
  if (y < 72) {
    hidden.value = false
  } else if (y > lastY + 8) {
    hidden.value = true
  } else if (y < lastY - 8) {
    hidden.value = false
  }
  lastY = y
}

function onScroll() {
  if (ticking) return
  ticking = true
  requestAnimationFrame(updateBar)
}

onMounted(() => {
  lastY = window.scrollY
  window.addEventListener('scroll', onScroll, { passive: true })
})

onBeforeUnmount(() => {
  window.removeEventListener('scroll', onScroll)
})
</script>

<template>
  <div
    class="reader-surface flex min-h-screen flex-col bg-paper text-ink transition-colors duration-[var(--dur-base)]"
    :data-theme="theme"
  >
    <header
      data-reader-bar
      :data-hidden="hidden ? 'true' : 'false'"
      :class="cn(
        'reader-bar sticky top-0 z-[var(--z-sticky)] border-b border-mist-line bg-paper-surface/92 backdrop-blur-sm',
        hidden && 'reader-bar-hidden',
      )"
    >
      <div class="mx-auto flex h-12 w-full max-w-6xl items-center gap-2 px-4 sm:px-6">
        <RouterLink
          :to="backTo"
          class="inline-flex shrink-0 items-center gap-1.5 rounded-md px-2 py-1.5 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        >
          <ArrowLeft class="size-3.5" aria-hidden="true" />
          <span class="hidden sm:inline">{{ backLabel }}</span>
        </RouterLink>
        <div class="flex min-w-0 flex-1 items-center justify-center">
          <slot name="title" />
        </div>
        <div class="flex shrink-0 items-center gap-1">
          <slot name="actions" />
        </div>
      </div>
    </header>

    <div class="flex min-h-0 flex-1">
      <aside
        v-if="$slots.catalog && catalogOpen"
        class="hidden w-56 shrink-0 border-r border-mist-line bg-paper-surface/50 lg:flex lg:flex-col"
      >
        <slot name="catalog" />
      </aside>
      <main class="min-w-0 flex-1">
        <slot />
      </main>
    </div>
  </div>
</template>

<style scoped>
.reader-bar {
  transition:
    transform var(--dur-page) var(--ease-paper),
    opacity var(--dur-quick) var(--ease-paper);
}

.reader-bar-hidden {
  transform: translateY(-100%);
  opacity: 0;
  pointer-events: none;
}

html[data-motion='off'] .reader-bar {
  transition: none;
}

@media (prefers-reduced-motion: reduce) {
  .reader-bar {
    transition: none;
  }
  .reader-bar-hidden {
    transform: none;
    visibility: hidden;
  }
}
</style>
