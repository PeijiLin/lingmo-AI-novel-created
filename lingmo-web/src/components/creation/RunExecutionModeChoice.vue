<script setup lang="ts">
/**
 * 执行模式选择（工作流 / 自主导演）：启动表单、取消重启与切换模式三处共用，
 * dataPrefix 保留既有 data-{prefix}-workflow / data-{prefix}-autonomous 测试钩子。
 */
import type { BookExecutionMode } from '@/api/wholeBook'

const props = withDefaults(
  defineProps<{
    modelValue: BookExecutionMode
    /** 测试钩子前缀，如 execution-mode / restart-mode / switch-mode */
    dataPrefix: string
    /** 单选组 name（同页多组互斥） */
    name: string
    variant?: 'fieldset' | 'stacked' | 'inline'
    legend?: string
    workflowLabel?: string
    autonomousLabel?: string
    workflowHint?: string
    autonomousHint?: string
  }>(),
  {
    variant: 'inline',
    legend: '执行模式',
    workflowLabel: '工作流',
    autonomousLabel: '自主导演',
  },
)

const emit = defineEmits<{ 'update:modelValue': [value: BookExecutionMode] }>()

const options: BookExecutionMode[] = ['WORKFLOW', 'AUTONOMOUS']

function labelOf(value: BookExecutionMode): string {
  return value === 'WORKFLOW' ? props.workflowLabel : props.autonomousLabel
}

function hintOf(value: BookExecutionMode): string | undefined {
  return value === 'WORKFLOW' ? props.workflowHint : props.autonomousHint
}

function dataAttr(value: BookExecutionMode): Record<string, string> {
  return { [`data-${props.dataPrefix}-${value.toLowerCase()}`]: '' }
}

function onChange(value: BookExecutionMode) {
  emit('update:modelValue', value)
}
</script>

<template>
  <fieldset v-if="variant === 'fieldset'" class="mt-4">
    <legend class="text-xs font-semibold text-ink">{{ legend }}</legend>
    <label
      v-for="option in options"
      :key="option"
      class="flex items-start gap-2 rounded border border-mist-line bg-paper-surface/60 px-3 py-2"
      :class="option === 'WORKFLOW' ? 'mt-2' : 'mt-1.5'"
    >
      <input
        type="radio"
        :name="name"
        :value="option"
        :checked="modelValue === option"
        class="mt-0.5"
        v-bind="dataAttr(option)"
        @change="onChange(option)"
      />
      <span class="text-xs leading-5 text-ink-secondary">
        {{ labelOf(option) }}
        <span v-if="hintOf(option)" class="block text-caption text-ink-tertiary">{{ hintOf(option) }}</span>
      </span>
    </label>
  </fieldset>
  <div v-else-if="variant === 'stacked'" class="mt-2 flex flex-wrap items-center gap-3">
    <span v-if="legend" class="text-caption text-ink-tertiary">{{ legend }}</span>
    <label v-for="option in options" :key="option" class="flex items-center gap-1.5 text-xs text-ink-secondary">
      <input
        type="radio"
        :name="name"
        :value="option"
        :checked="modelValue === option"
        v-bind="dataAttr(option)"
        @change="onChange(option)"
      />
      {{ labelOf(option) }}
    </label>
  </div>
  <div v-else class="flex flex-wrap gap-3">
    <label v-for="option in options" :key="option" class="flex items-center gap-1.5 text-xs text-ink-secondary">
      <input
        type="radio"
        :name="name"
        :value="option"
        :checked="modelValue === option"
        v-bind="dataAttr(option)"
        @change="onChange(option)"
      />
      {{ labelOf(option) }}
    </label>
  </div>
</template>
