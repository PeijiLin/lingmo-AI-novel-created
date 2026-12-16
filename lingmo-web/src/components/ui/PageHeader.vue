<script setup lang="ts">
/**
 * 统一页头：标题 + 一句副标题 + 操作区（最多 1 主 1 次；刷新等工具用幽灵图标按钮）。
 */
defineProps<{
  title: string
  description?: string
}>()
</script>

<template>
  <header data-page-header class="flex flex-wrap items-start justify-between gap-3">
    <div class="min-w-0">
      <h1 class="font-book text-h1 font-semibold leading-tight text-ink">{{ title }}</h1>
      <p v-if="description || $slots.description" class="mt-1.5 text-body-sm text-ink-secondary">
        <slot name="description">{{ description }}</slot>
      </p>
    </div>
    <div v-if="$slots.actions" class="flex shrink-0 items-center gap-2">
      <slot name="actions" />
    </div>
  </header>
</template>
