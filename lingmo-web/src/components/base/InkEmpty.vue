<script setup lang="ts">
/** 通用空状态：一滴墨在纸上晕开，文案保持克制；动效由 motion.css 统一降级。 */
withDefaults(
  defineProps<{
    /** 兼容旧调用：主文案 */
    text?: string
    /** 主标题（为空时回落到 text） */
    title?: string
    /** 次级说明 */
    description?: string
  }>(),
  {},
)
</script>

<template>
  <div data-ink-empty class="flex flex-col items-center justify-center gap-2.5 px-4 py-10 text-center">
    <span data-ink-blot class="motion-ink-blot size-6 rounded-full bg-ink-indigo/20" aria-hidden="true" />
    <p v-if="title || text" class="text-body-sm font-medium text-ink-secondary">{{ title || text }}</p>
    <p v-if="description" class="max-w-md text-caption leading-relaxed text-ink-tertiary">{{ description }}</p>
    <slot name="action" />
  </div>
</template>
