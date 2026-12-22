<script setup lang="ts">
/**
 * 专注阅读浮动坞（仅专注模式渲染）：
 * 上一章 / 章目浮层 / 当前位置 / 下一章 ＋ 换版重写 / 采用 AI 稿。
 * 选章走 store.selectOrdinal，成功后 emit('locate') 由工作台滚回顶部并聚焦章标题。
 */
import { computed, ref } from 'vue'
import { Button } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { PlanSpineChapter, PlanChapterTone } from '@/utils/planProgress'

const props = withDefaults(defineProps<{ canAdopt?: boolean; adopting?: boolean }>(), {
  canAdopt: false,
  adopting: false,
})
const emit = defineEmits<{ locate: []; rewrite: []; adopt: [] }>()

const store = useWholeBook()
const { planSpine, selectedOrdinal } = store

const flat = computed(() => planSpine.value.flatMap((group) => group.chapters))
const currentIndex = computed(() => flat.value.findIndex((chapter) => chapter.ordinal === selectedOrdinal.value))
const prev = computed<PlanSpineChapter | null>(() => {
  for (let i = currentIndex.value - 1; i >= 0; i -= 1) {
    if (flat.value[i].selectable) return flat.value[i]
  }
  return null
})
const next = computed<PlanSpineChapter | null>(() => {
  for (let i = currentIndex.value + 1; i < flat.value.length; i += 1) {
    if (flat.value[i].selectable) return flat.value[i]
  }
  return null
})

const listOpen = ref(false)

const TONE_TEXT: Record<PlanChapterTone, string> = {
  cinnabar: 'text-cinnabar',
  success: 'text-success',
  indigo: 'text-ink-indigo',
  warning: 'text-warning',
  muted: 'text-ink-tertiary',
}

function goTo(chapter: PlanSpineChapter | null) {
  if (!chapter || !chapter.selectable) return
  if (!store.selectOrdinal(chapter.ordinal)) return
  listOpen.value = false
  emit('locate')
}
</script>

<template>
  <div class="pointer-events-none sticky bottom-4 z-20 mt-6 flex justify-center" data-focus-dock>
    <div class="pointer-events-auto relative">
      <!-- 章目浮层（复用左栏数据，不整页跳转） -->
      <div
        v-if="listOpen"
        class="absolute bottom-full left-1/2 z-30 mb-2 max-h-[52vh] w-[min(420px,88vw)] -translate-x-1/2 overflow-y-auto rounded-lg border border-mist-line bg-paper-surface p-2 shadow-overlay"
        role="menu"
        aria-label="章目"
        data-focus-chapter-list
      >
        <section v-for="group in planSpine" :key="group.key">
          <p class="truncate px-2 pb-1 pt-1.5 text-caption font-semibold text-ink-tertiary">
            <template v-if="group.volumeNo">卷{{ group.volumeNo }} · </template>{{ group.title }} · {{ group.rangeLabel }}
          </p>
          <button
            v-for="chapter in group.chapters"
            :key="chapter.ordinal"
            type="button"
            role="menuitem"
            :disabled="!chapter.selectable"
            class="flex w-full items-center gap-2 rounded px-2 py-1.5 text-left text-xs transition-colors hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed disabled:opacity-50"
            :class="chapter.ordinal === selectedOrdinal ? 'bg-paper font-semibold text-ink' : 'text-ink-secondary'"
            :data-focus-chapter="chapter.ordinal"
            @click="goTo(chapter)"
          >
            <span class="w-5 shrink-0 text-right font-mono text-caption tabular-nums text-ink-tertiary" aria-hidden="true">
              {{ String(chapter.ordinal).padStart(2, '0') }}
            </span>
            <span class="min-w-0 flex-1 truncate font-book">{{ chapter.title }}</span>
            <span class="shrink-0 text-caption font-semibold" :class="TONE_TEXT[chapter.tone]">
              {{ chapter.symbol }} {{ chapter.text }}
            </span>
          </button>
        </section>
      </div>

      <div
        class="flex items-center gap-1 rounded-full border border-mist-line bg-paper-surface px-2 py-1 shadow-overlay"
        role="toolbar"
        aria-label="专注阅读操作坞"
      >
        <Button variant="ghost" size="sm" :disabled="!prev" data-focus-prev @click="goTo(prev)">← 上一章</Button>
        <Button variant="ghost" size="sm" data-focus-list :aria-expanded="listOpen" @click="listOpen = !listOpen">
          章目 {{ listOpen ? '▾' : '▴' }}
        </Button>
        <span class="px-1 text-caption tabular-nums text-ink-tertiary" data-focus-position>
          {{ selectedOrdinal ?? '—' }} / {{ flat.length }}
        </span>
        <Button variant="ghost" size="sm" :disabled="!next" data-focus-next @click="goTo(next)">下一章 →</Button>
        <span class="mx-1 h-5 w-px bg-mist-line" aria-hidden="true" />
        <Button variant="ghost" size="sm" data-focus-rewrite @click="emit('rewrite')">换版重写</Button>
        <Button
          v-if="props.canAdopt"
          variant="cinnabar"
          size="sm"
          :loading="props.adopting"
          data-focus-adopt
          @click="emit('adopt')"
        >
          采用 AI 稿
        </Button>
      </div>
    </div>
  </div>
</template>