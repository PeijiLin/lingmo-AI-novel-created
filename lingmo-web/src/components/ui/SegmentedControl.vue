<script setup lang="ts">
/**
 * 分段筛选控件（基于 reka-ui ToggleGroup）：
 * 切换「筛选条件 / 视图分组」用 SegmentedControl；切换「视图内容」用 Tabs。
 * 选项形状沿用 { label, value }。
 */
import { ToggleGroupRoot, ToggleGroupItem } from 'reka-ui'
import { cn } from '@/utils/cn'

export interface SegmentedOption {
  label: string
  value: string
  /** 透传到单个选项按钮的额外属性（用于保留既有 data-* 测试钩子） */
  attrs?: Record<string, string>
}

const props = withDefaults(
  defineProps<{
    options: SegmentedOption[]
    modelValue: string
    ariaLabel?: string
    /** 紧凑尺寸用于筛选条 */
    size?: 'sm' | 'md'
  }>(),
  { size: 'md' },
)

const emit = defineEmits<{ 'update:modelValue': [value: string] }>()

function onValueChange(value: unknown) {
  if (typeof value === 'string' && value) emit('update:modelValue', value)
}
</script>

<template>
  <ToggleGroupRoot
    type="single"
    :model-value="props.modelValue"
    :aria-label="ariaLabel"
    data-segmented-control
    :class="cn(
      'inline-flex items-center gap-0.5 rounded-md border border-mist-line bg-paper p-0.5',
    )"
    @update:model-value="onValueChange"
  >
    <ToggleGroupItem
      v-for="option in options"
      :key="option.value"
      :value="option.value"
      v-bind="option.attrs"
      :class="cn(
        'inline-flex items-center justify-center whitespace-nowrap rounded-sm px-3 font-medium text-ink-secondary',
        'transition-colors duration-150 ease-[var(--ease-paper)]',
        'hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
        'data-[state=on]:bg-paper-surface data-[state=on]:text-ink-indigo data-[state=on]:shadow-card',
        size === 'sm' ? 'h-7 text-caption' : 'h-8 text-body-sm',
      )"
    >
      {{ option.label }}
    </ToggleGroupItem>
  </ToggleGroupRoot>
</template>
