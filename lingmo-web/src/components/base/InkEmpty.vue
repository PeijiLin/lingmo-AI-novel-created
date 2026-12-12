<script setup lang="ts">
/** 通用空状态：一滴墨在纸上晕开，文案保持克制；动效由 motion.css 统一降级。 */
defineProps<{ text: string }>()
</script>

<template>
  <div data-ink-empty class="flex flex-col items-center justify-center gap-3 px-4 py-10 text-center">
    <span data-ink-blot class="motion-ink-blot size-6 rounded-full bg-ink-indigo/20" aria-hidden="true" />
    <p class="text-xs leading-relaxed text-mist">{{ text }}</p>
    <slot name="action" />
  </div>
</template>
