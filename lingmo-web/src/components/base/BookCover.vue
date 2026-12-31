<script setup lang="ts">
/**
 * 统一书封：有封面图时显示图片，加载失败自动回退为纸面书名封（竖排书名 + 朱印）。
 * 比例默认 4/5，供发现、详情、书架、工作台复用。
 */
import { computed, ref, watch } from 'vue'
import { cn } from '@/utils/cn'

const props = withDefaults(
  defineProps<{
    src?: string | null
    title: string
    /** 紧凑缩略模式（如工作台焦点卡 w-16）：仅居中展示朱印，避免竖排长标题溢出挤叠 */
    compact?: boolean
    /** 附加类（控制比例、圆角等） */
    class?: string
  }>(),
  { compact: false },
)

const failed = ref(false)
watch(
  () => props.src,
  () => {
    failed.value = false
  },
)

const showImage = computed(() => !!props.src && !failed.value)
</script>

<template>
  <div data-book-cover :class="cn('relative overflow-hidden bg-paper', props.class)">
    <img
      v-if="showImage"
      :src="props.src ?? undefined"
      :alt="title"
      class="size-full object-cover"
      loading="lazy"
      @error="failed = true"
    />
    <div
      v-else
      data-book-cover-fallback
      :class="cn(
        'relative flex size-full flex-col items-center justify-center bg-paper-surface/70',
        compact ? 'px-1' : 'gap-2 py-3 pl-6 pr-4',
      )"
    >
      <!-- 线装书脊装订线：仅常规尺寸渲染，保持小缩略图清爽 -->
      <span
        v-if="!compact"
        data-book-cover-stitch
        aria-hidden="true"
        class="pointer-events-none absolute inset-y-3 left-3.5 flex w-1 flex-col items-end justify-between border-r border-dashed border-mist-line/90"
      >
        <span class="-mr-[2.5px] size-1 rounded-full bg-mist-line" />
        <span class="-mr-[2.5px] size-1 rounded-full bg-mist-line" />
        <span class="-mr-[2.5px] size-1 rounded-full bg-mist-line" />
        <span class="-mr-[2.5px] size-1 rounded-full bg-mist-line" />
      </span>
      <!-- 纸面细线内框 -->
      <span
        aria-hidden="true"
        :class="cn(
          'pointer-events-none absolute rounded-[3px] border border-mist-line/60',
          compact ? 'inset-1' : 'inset-2',
        )"
      />
      <span
        :class="cn(
          'cinnabar-seal relative flex shrink-0 items-center justify-center rounded-sm bg-cinnabar/90 font-book font-bold text-paper-surface',
          compact ? 'size-7 text-caption' : 'size-8 text-sm',
        )"
        aria-hidden="true"
      >书</span>
      <span
        v-if="!compact"
        class="vertical-title relative min-h-0 max-h-[58%] max-w-full overflow-hidden font-book text-sm leading-5 font-semibold text-ink"
        :title="title"
      >
        {{ title }}
      </span>
    </div>
    <slot />
  </div>
</template>

<style scoped>
.vertical-title {
  writing-mode: vertical-rl;
  letter-spacing: 0.1em;
}
</style>
