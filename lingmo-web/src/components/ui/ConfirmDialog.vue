<script setup lang="ts">
/**
 * 确认弹窗（纸墨 2.0 §6.2）：危险操作统一入口。
 * `danger` 时确认键为朱砂（危险确认白名单场景），否则为墨蓝主按钮。
 */
import Button from './Button.vue'
import Dialog from './Dialog.vue'

withDefaults(defineProps<{
  open: boolean
  title: string
  description?: string
  confirmText?: string
  cancelText?: string
  danger?: boolean
  loading?: boolean
  /** 透传到确认按钮的额外属性（如既有 data-* 测试钩子） */
  confirmAttrs?: Record<string, string>
}>(), {
  description: undefined,
  confirmText: '确认',
  cancelText: '取消',
  danger: false,
  loading: false,
  confirmAttrs: () => ({}),
})

const emit = defineEmits<{
  'update:open': [value: boolean]
  confirm: []
  cancel: []
}>()

function cancel() {
  emit('update:open', false)
  emit('cancel')
}
</script>

<template>
  <Dialog
    :open="open"
    :title="title"
    :description="description"
    width="sm"
    @update:open="(value) => !value && !loading && emit('update:open', false)"
  >
    <slot />
    <template #footer>
      <Button variant="ghost" data-confirm-cancel :disabled="loading" @click="cancel">{{ cancelText }}</Button>
      <Button
        v-if="danger"
        variant="cinnabar"
        data-confirm-ok
        v-bind="confirmAttrs"
        :loading="loading"
        @click="emit('confirm')"
      >
        {{ confirmText }}
      </Button>
      <Button v-else variant="default" data-confirm-ok v-bind="confirmAttrs" :loading="loading" @click="emit('confirm')">
        {{ confirmText }}
      </Button>
    </template>
  </Dialog>
</template>
