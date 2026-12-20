<script setup lang="ts">
/**
 * 章节创作台 · 读者视角预览：只呈现读者将看到的正文，隐藏朱批、引用角标与差异标记。
 * 弹窗语义（role=dialog + aria-modal），Esc 或点击遮罩关闭。
 */
import { computed, onBeforeUnmount, watch } from 'vue'

const props = defineProps<{
  open: boolean
  title: string
  ordinal: number
  content: string
}>()

const emit = defineEmits<{ close: [] }>()

const paragraphs = computed(() =>
  (props.content ?? '')
    .split(/\n+/)
    .map((line) => line.trim())
    .filter((line) => line.length > 0),
)

function onKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape') {
    event.stopPropagation()
    emit('close')
  }
}

function bind(open: boolean) {
  if (typeof document === 'undefined') return
  if (open) document.addEventListener('keydown', onKeydown)
  else document.removeEventListener('keydown', onKeydown)
}

watch(() => props.open, bind, { immediate: true })
onBeforeUnmount(() => bind(false))
</script>

<template>
  <div
    v-if="open"
    class="fixed inset-0 z-50 flex items-center justify-center bg-ink/30 p-4"
    data-reader-preview
    @click.self="emit('close')"
  >
    <section
      role="dialog"
      aria-modal="true"
      aria-labelledby="studioReaderTitle"
      class="flex max-h-[85vh] w-full max-w-2xl flex-col overflow-hidden rounded-lg border border-mist-line bg-paper-surface shadow-xl"
    >
      <header class="flex shrink-0 items-center gap-2 border-b border-mist-line px-5 py-3">
        <h2 id="studioReaderTitle" class="font-book text-sm font-semibold text-ink">读者视角</h2>
        <span class="text-caption text-ink-tertiary">第 {{ ordinal }} 章 · {{ title }}</span>
        <button
          type="button"
          class="ml-auto rounded px-2 py-0.5 text-caption text-ink-secondary transition-colors hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          data-reader-preview-close
          @click="emit('close')"
        >
          关闭
        </button>
      </header>
      <div class="min-h-0 flex-1 overflow-y-auto px-6 py-5" data-reader-preview-body>
        <h1 class="mb-4 font-book text-lg font-bold text-ink">第 {{ ordinal }} 章 {{ title }}</h1>
        <p
          v-for="(paragraph, index) in paragraphs"
          :key="index"
          class="reader-paragraph font-book text-[15px] leading-8 text-ink"
        >
          {{ paragraph }}
        </p>
        <p v-if="!paragraphs.length" class="text-caption text-ink-tertiary">本章暂无正文。</p>
      </div>
    </section>
  </div>
</template>

<style scoped>
.reader-paragraph {
  text-indent: 2em;
  margin-bottom: 0.5rem;
}
</style>
