<script setup lang="ts">
/**
 * 表单字段（纸墨 2.0 §6.2）：标签 + 说明 + 错误信息自动串联 id，
 * 并通过作用域插槽把 id / aria-describedby / aria-invalid 交给控件。
 */
import { computed, useId } from 'vue'

const props = defineProps<{
  label: string
  /** 已有控件 id（可选）；缺省自动生成 */
  for?: string
  description?: string
  error?: string
  required?: boolean
}>()

const autoId = useId()
const fieldId = computed(() => props.for ?? `field-${autoId}`)
const describedBy = computed(() => {
  if (props.error) return `${fieldId.value}-error`
  if (props.description) return `${fieldId.value}-description`
  return undefined
})
</script>

<template>
  <div class="block">
    <label :for="fieldId" class="mb-1.5 block text-xs font-medium text-ink">
      {{ label }}
      <span v-if="required" class="text-cinnabar" aria-hidden="true">*</span>
    </label>
    <slot :id="fieldId" :described-by="describedBy" :invalid="!!error" />
    <p v-if="description && !error" :id="`${fieldId}-description`" class="mt-1 text-caption leading-4 text-ink-tertiary">
      {{ description }}
    </p>
    <p v-if="error" :id="`${fieldId}-error`" role="alert" class="mt-1 text-caption leading-4 text-cinnabar">
      {{ error }}
    </p>
  </div>
</template>
