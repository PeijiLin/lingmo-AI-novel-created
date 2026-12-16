<script setup lang="ts">
/**
 * 书脊墨线（阅读侧签名元素）
 * 右侧竖线按章刻度、当前章墨滴、已读淡痕呈现全书位置；窄屏隐藏，由顶部细线兜底。
 * 纯鼠标快捷入口：键盘 / 读屏请用目录抽屉，避免大量刻度进入 Tab 顺序。
 */
import { computed, ref } from 'vue'
import type { BookChapterVo } from '@/api/types'
import { spinePosition, spineTicks } from '@/utils/readingSpine'
import { chapterLabel } from '@/utils/readerChapters'

const props = withDefaults(
  defineProps<{
    chapters: BookChapterVo[]
    currentIndex: number
    progress: number
    readIds?: number[]
  }>(),
  { readIds: () => [] },
)

const emit = defineEmits<{ select: [index: number] }>()

const ticks = computed(() => spineTicks(props.chapters.length, props.currentIndex))
const hovered = ref<number | null>(null)

function tickTop(index: number): string {
  return `${spinePosition(index, props.chapters.length, 0) * 100}%`
}

const dropFraction = computed(() =>
  spinePosition(props.currentIndex, props.chapters.length, props.progress),
)
const dropTop = computed(() => `${dropFraction.value * 100}%`)

function isRead(index: number): boolean {
  if (index === props.currentIndex) return false
  const id = props.chapters[index]?.id
  return id != null && props.readIds.includes(id)
}

function labelFor(index: number): string {
  const chapter = props.chapters[index]
  // 章号只出现一次：章名自带编号时去重，且优先用真实 chapterNum 而不是 index+1
  return chapterLabel(chapter?.chapterName, chapter?.chapterNum ?? index + 1)
}
</script>

<template>
  <div
    v-if="chapters.length > 0"
    data-spine-rail
    class="pointer-events-none fixed top-1/2 right-3 z-20 hidden h-[min(58vh,30rem)] -translate-y-1/2 lg:flex"
    aria-hidden="true"
  >
    <div class="relative h-full w-px bg-mist-line">
      <!-- 已读：从书脊顶端到墨滴的墨色填充（只动 transform） -->
      <span
        data-spine-read
        class="absolute inset-x-0 top-0 h-full origin-top bg-ink-indigo/60 transition-transform duration-150 ease-[var(--ease-paper)]"
        :style="{ transform: `scaleY(${dropFraction})` }"
      />

      <!-- 章节刻度 -->
      <button
        v-for="index in ticks"
        :key="index"
        type="button"
        tabindex="-1"
        data-spine-tick
        :data-current="index === currentIndex ? 'true' : undefined"
        :data-read="isRead(index) ? 'true' : undefined"
        class="pointer-events-auto absolute left-1/2 block h-px w-2.5 -translate-x-1/2 border-0 p-0 transition-colors duration-150 focus:outline-none"
        :class="
          index === currentIndex
            ? 'w-3.5 bg-cinnabar'
            : isRead(index)
              ? 'bg-ink-indigo/50'
              : 'bg-mist'
        "
        :style="{ top: tickTop(index) }"
        :title="labelFor(index)"
        @click="emit('select', index)"
        @mouseenter="hovered = index"
        @mouseleave="hovered = null"
      />

      <!-- 当前章墨滴：换章时轻轻落下一滴，动效关闭由 motion.css 统一降级 -->
      <span
        :key="currentIndex"
        data-spine-drop
        class="motion-ink-land pointer-events-none absolute left-1/2 size-2 -translate-x-1/2 -translate-y-1/2 rounded-full bg-cinnabar shadow-[0_0_0_3px_rgba(180,68,59,0.16)]"
        :style="{ top: dropTop }"
      />

      <!-- hover 章名：纸面小签 -->
      <span
        v-if="hovered !== null"
        data-spine-label
        class="pointer-events-none absolute top-0 right-full mr-3 -translate-y-1/2 rounded-sm border border-mist-line bg-paper-surface px-2 py-1 text-caption whitespace-nowrap text-ink-secondary shadow-card"
        :style="{ top: tickTop(hovered) }"
      >
        {{ labelFor(hovered) }}
      </span>
    </div>
  </div>
</template>
