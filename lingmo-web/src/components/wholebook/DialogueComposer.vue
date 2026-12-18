<script setup lang="ts">
/**
 * 对话输入框：Enter 发送 / Shift+Enter 换行；发送成功清空，失败保留文本。
 * 仅在存在待处理卡点时可输入（disabled=true 时提示等待导演）。
 */
import { ref } from 'vue'
import { Send } from 'lucide-vue-next'
import { Button } from '@/components/ui'

const props = withDefaults(
  defineProps<{
    disabled?: boolean
    sending?: boolean
    placeholder?: string
    maxlength?: number
    /** 发送回调；返回 false 或抛错时保留输入 */
    send?: (text: string) => Promise<boolean> | boolean
  }>(),
  { disabled: false, sending: false, placeholder: '补充决定或说明…', maxlength: 2000 },
)

const text = ref('')
const inputEl = ref<HTMLTextAreaElement | null>(null)

async function submit() {
  if (props.disabled || props.sending || !props.send) return
  const content = text.value.trim()
  if (!content) return
  try {
    const ok = await props.send(content)
    if (ok !== false) text.value = ''
  } catch {
    /* 保留输入，具体错误由父级提示 */
  }
}

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void submit()
  }
}
</script>

<template>
  <div class="space-y-1.5 border-t border-mist-line bg-paper-surface px-3 py-2.5">
    <label class="sr-only" for="dialogue-composer-input">对话输入</label>
    <div class="flex items-end gap-2">
      <textarea
        id="dialogue-composer-input"
        ref="inputEl"
        v-model="text"
        rows="2"
        :maxlength="maxlength"
        :disabled="disabled || sending"
        :placeholder="disabled ? '等待导演发出决策卡…' : placeholder"
        class="min-h-[2.75rem] w-full flex-1 resize-none rounded-md border border-mist-line bg-paper px-2.5 py-2 text-sm leading-5 text-ink placeholder:text-ink-tertiary transition-colors duration-150 ease-[var(--ease-paper)] hover:border-mist focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20 disabled:cursor-not-allowed disabled:opacity-60"
        data-dialogue-input
        @keydown="onKeydown"
      />
      <Button
        variant="default"
        size="sm"
        class="shrink-0"
        :disabled="disabled || sending || !text.trim()"
        :loading="sending"
        aria-label="发送消息"
        data-dialogue-send
        @click="submit"
      >
        <Send v-if="!sending" class="size-3.5" aria-hidden="true" />
        发送
      </Button>
    </div>
    <p class="text-caption leading-4 text-ink-tertiary" data-dialogue-hint>
      <template v-if="disabled">导演需要你决定时，这里会出现决策卡</template>
      <template v-else>Enter 发送 · Shift+Enter 换行；消息会随你的决定一并交给导演</template>
    </p>
  </div>
</template>
