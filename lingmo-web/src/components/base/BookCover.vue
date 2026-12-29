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
      :class="cn('flex size-full flex-col items-center justify-center', compact ? 'px-1' : 'gap-3 px-4')"
    >
      <span
        :class="cn(
          'cinnabar-seal flex items-center justify-center rounded-sm bg-cinnabar/90 font-book font-bold text-paper-surface',
          compact ? 'size-7 text-caption' : 'size-8 text-sm',
        )"
        aria-hidden="true"
      >书</span>
      <span
        v-if="!compact"
        class="vertical-title max-h-[70%] overflow-hidden font-book text-base leading-6 font-semibold text-ink"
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
  letter-spacing: 0.15em;
}
</style>
