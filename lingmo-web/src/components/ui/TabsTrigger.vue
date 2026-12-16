<script setup lang="ts">
import { TabsTrigger } from 'reka-ui'
import { cn } from '@/utils/cn'

defineProps<{ value: string; disabled?: boolean }>()
</script>

<template>
  <TabsTrigger
    :value="value"
    :disabled="disabled"
    :class="cn(
      'relative inline-flex h-7 items-center justify-center rounded-sm px-3 text-xs font-medium text-ink-secondary',
      'transition-colors duration-150 ease-[var(--ease-paper)]',
      'hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
      'data-[state=active]:bg-paper-surface data-[state=active]:text-ink-indigo data-[state=active]:shadow-card',
      'after:absolute after:inset-x-3 after:bottom-0.5 after:h-px after:origin-left after:scale-x-0 after:bg-ink-indigo after:transition-transform after:duration-200 after:ease-[var(--ease-brush)] data-[state=active]:after:scale-x-100',
      'disabled:pointer-events-none disabled:opacity-50',
    )"
  >
    <slot />
  </TabsTrigger>
</template>
