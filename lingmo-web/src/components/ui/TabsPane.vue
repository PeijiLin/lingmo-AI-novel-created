<script setup lang="ts">
import type { HTMLAttributes } from 'vue'
import { TabsContent } from 'reka-ui'
import { cn } from '@/utils/cn'

const props = defineProps<{
  value: string
  class?: HTMLAttributes['class']
}>()
</script>

<template>
  <TabsContent :value="value" :class="cn('motion-tab-panel mt-3 focus-visible:outline-none', props.class)">
    <slot />
  </TabsContent>
</template>
