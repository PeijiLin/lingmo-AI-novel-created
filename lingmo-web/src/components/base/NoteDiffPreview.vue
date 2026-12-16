<script setup lang="ts">
/**
 * 朱批对照（QA #02）：采纳前让用户看到「将改什么」。
 * 两栏并排：当前内容 vs AI 建议；长文可展开，纯展示不含采纳按钮（采纳仍在朱批卡）。
 */
import { computed, ref } from 'vue'
import { cn } from '@/utils/cn'

const props = withDefaults(
  defineProps<{
    currentLabel?: string
    currentText?: string
    newLabel?: string
    newText?: string
  }>(),
  { currentLabel: '当前内容', currentText: '', newLabel: 'AI 建议', newText: '' },
)

const expanded = ref(false)
const PREVIEW = 200

const clipped = computed(() => !expanded.value && props.currentText.length + props.newText.length > PREVIEW * 2)
const clip = (text: string) =>
  !expanded.value && text.length > PREVIEW ? `${text.slice(0, PREVIEW)}…` : text

function toggle() {
  expanded.value = !expanded.value
}
</script>

<template>
  <div data-note-diff class="mt-2 rounded-sm border border-dashed border-mist-line bg-paper/60 px-2.5 py-2">
    <div class="grid grid-cols-2 gap-2">
      <div class="min-w-0">
        <p class="text-caption font-medium text-ink-secondary">{{ currentLabel }}</p>
        <p class="mt-1 max-h-40 overflow-y-auto whitespace-pre-wrap font-kai text-caption leading-5 text-ink-secondary">
          {{ clip(currentText) || '（空）' }}
        </p>
      </div>
      <div class="min-w-0">
        <p class="text-caption font-medium text-cinnabar">{{ newLabel }}</p>
        <p
          class="mt-1 max-h-40 overflow-y-auto whitespace-pre-wrap font-kai text-caption leading-5 text-ink"
          :class="cn(expanded ? '' : 'max-h-24')"
        >
          {{ clip(newText) || '（空）' }}
        </p>
      </div>
    </div>
    <div class="mt-1.5 flex items-center justify-between">
      <span class="text-caption text-ink-tertiary">当前 {{ currentText.length }} 字 · 建议 {{ newText.length }} 字</span>
      <button
        v-if="clipped"
        type="button"
        class="text-caption text-ink-secondary underline-offset-2 hover:text-ink hover:underline"
        @click="toggle"
      >
        {{ expanded ? '收起' : '展开全文' }}
      </button>
    </div>
  </div>
</template>
