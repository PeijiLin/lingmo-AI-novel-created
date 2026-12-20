<script setup lang="ts">
/**
 * 章节创作台 · 版本对照：候选 vs 定稿按段落 LCS 对照。
 * 只读视图；新增段标 diff-add，删去段标 diff-del，未变化段保持正文样式。
 */
import { computed } from 'vue'
import { diffParagraphs, diffStats } from '@/utils/studioDiff'

const props = defineProps<{
  candidateText?: string | null
  finalText?: string | null
  candidateLabel?: string
  finalLabel?: string
}>()

const lines = computed(() => diffParagraphs(props.candidateText, props.finalText))
const stats = computed(() => diffStats(lines.value))
const candidateLabel = computed(() => props.candidateLabel || '候选')
const finalLabel = computed(() => props.finalLabel || '定稿')
</script>

<template>
  <div class="h-full overflow-y-auto px-6 py-5" data-studio-compare>
    <div
      class="mb-4 flex flex-wrap items-center gap-2 rounded-md border border-mist-line bg-paper px-3 py-2 text-caption text-ink-secondary"
      data-compare-banner
    >
      <span>对照</span>
      <span class="text-ink-tertiary">{{ candidateLabel }}</span>
      <span aria-hidden="true">→</span>
      <span class="text-ink-tertiary">{{ finalLabel }}</span>
      <span class="ml-auto tabular-nums" data-compare-stats>
        新增 {{ stats.added }} 字 · 删减 {{ stats.removed }} 字
      </span>
    </div>

    <div class="space-y-1 font-book text-[15px] leading-8">
      <p
        v-for="(line, index) in lines"
        :key="index"
        class="rounded px-1"
        :class="{
          'diff-add bg-success-wash/60 text-ink': line.kind === 'add',
          'diff-del bg-cinnabar-wash/60 text-ink-tertiary line-through': line.kind === 'remove',
          'text-ink': line.kind === 'same',
        }"
        :data-diff-kind="line.kind"
      >
        {{ line.text }}
      </p>
      <p v-if="!lines.length" class="text-caption text-ink-tertiary">暂无可对照的正文。</p>
    </div>
  </div>
</template>
