<script setup lang="ts">
/**
 * 通用错误态：与空态严格区分（role=alert + 重试动作）。
 * 加载失败时展示本组件，绝不以「暂无数据」冒充空态。
 */
import { AlertTriangle, RefreshCw } from 'lucide-vue-next'
import { Button } from '@/components/ui'

withDefaults(
  defineProps<{
    title?: string
    description?: string
    retryText?: string
    /** 是否显示重试按钮（无重试能力时可关闭） */
    retryable?: boolean
  }>(),
  { title: '加载失败', retryText: '重试', retryable: true },
)

const emit = defineEmits<{ retry: [] }>()
</script>

<template>
  <div
    data-ink-error
    role="alert"
    class="flex flex-col items-center justify-center gap-2.5 rounded-lg border border-cinnabar-line/50 bg-cinnabar-wash/50 px-4 py-10 text-center"
  >
    <AlertTriangle class="size-5 text-cinnabar" aria-hidden="true" />
    <p class="text-body-sm font-medium text-ink">{{ title }}</p>
    <p v-if="description" class="max-w-md text-caption leading-relaxed text-ink-tertiary">{{ description }}</p>
    <slot name="action">
      <Button v-if="retryable" variant="outline" size="sm" @click="emit('retry')">
        <RefreshCw class="size-3.5" />
        {{ retryText }}
      </Button>
    </slot>
  </div>
</template>
