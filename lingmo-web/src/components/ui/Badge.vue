<script lang="ts">
import { cva, type VariantProps } from 'class-variance-authority'

export const badgeVariants = cva(
  'inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-xs font-medium leading-none whitespace-nowrap',
  {
    variants: {
      variant: {
        /** 品牌主色底 */
        default: 'bg-ink-indigo/10 text-ink-indigo',
        /** 朱砂：数据高亮 / 朱批语义 */
        cinnabar: 'bg-cinnabar/10 text-cinnabar',
        /** 成功：须配文字说明 */
        success: 'bg-success-wash text-success',
        /** 警告：须配文字说明 */
        warning: 'bg-warning-wash text-warning',
        /** 描边 */
        outline: 'border border-mist-line text-ink-secondary',
        /** 辅助灰 */
        mist: 'bg-paper text-ink-tertiary',
      },
      size: {
        default: 'px-1.5 py-0.5 text-xs',
        sm: 'px-1 py-px text-caption',
      },
    },
    defaultVariants: { variant: 'default', size: 'default' },
  },
)

export type BadgeVariant = VariantProps<typeof badgeVariants>['variant']
export type BadgeSize = VariantProps<typeof badgeVariants>['size']
</script>

<script setup lang="ts">
import type { HTMLAttributes } from 'vue'
import { cn } from '@/utils/cn'

const props = defineProps<{
  variant?: BadgeVariant
  size?: BadgeSize
  class?: HTMLAttributes['class']
}>()
</script>

<template>
  <span :class="cn(badgeVariants({ variant, size }), props.class)"><slot /></span>
</template>
