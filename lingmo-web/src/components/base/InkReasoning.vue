<script setup lang="ts">
/**
 * 单条审校问题（三段式）：严重级 + 问题摘要默认折叠，
 * 展开按「依据 → 问题 → 建议」阅读；缺字段时只渲染已有段落。
 */
import { computed, ref } from 'vue'
import { ChevronDown } from 'lucide-vue-next'
import type { ReviewIssue } from '@/api/types'

const props = withDefaults(defineProps<{ issue: ReviewIssue; index?: number }>(), { index: 0 })

const open = ref(false)
const bodyId = computed(() => `ink-issue-${props.index}`)
const problemText = computed(() => props.issue.problem ?? props.issue.type ?? '待复核')
const detailId = computed(() => (
  props.issue.severity === 'HIGH'
    ? 'border-cinnabar-line bg-cinnabar-wash/50'
    : 'border-mist-line bg-paper/60'
))
</script>

<template>
  <li data-review-issue :data-issue-severity="issue.severity" class="text-caption leading-4 text-ink-secondary">
    <button
      type="button"
      data-issue-toggle
      :aria-expanded="open ? 'true' : 'false'"
      :aria-controls="bodyId"
      aria-label="展开或折叠审校问题详情"
      class="flex w-full items-start gap-1.5 rounded-sm text-left transition-colors duration-150 ease-[var(--ease-paper)] hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
      @click="open = !open"
    >
      <span class="mt-px shrink-0 font-medium text-cinnabar">{{ issue.severity ?? '注意' }}</span>
      <span class="min-w-0 flex-1" :class="open ? '' : 'line-clamp-2'">{{ problemText }}</span>
      <ChevronDown
        class="mt-px size-3 shrink-0 text-ink-tertiary transition-transform duration-150 ease-[var(--ease-paper)]"
        :class="open ? 'rotate-180' : ''"
        aria-hidden="true"
      />
    </button>

    <div
      v-if="open"
      :id="bodyId"
      data-issue-body
      class="mt-1.5 space-y-1.5 rounded-sm border px-2 py-1.5"
      :class="detailId"
    >
      <div v-if="issue.evidence" data-issue-evidence>
        <p class="font-medium text-ink-tertiary">依据</p>
        <blockquote class="mt-0.5 border-l-2 border-cinnabar-line/60 pl-2 text-ink-secondary">
          {{ issue.evidence }}
        </blockquote>
      </div>
      <div v-if="issue.problem" data-issue-problem>
        <p class="font-medium text-ink-tertiary">问题</p>
        <p class="mt-0.5 text-ink">{{ issue.problem }}</p>
      </div>
      <div v-if="issue.suggestion" data-issue-suggestion>
        <p class="font-medium text-ink-tertiary">建议</p>
        <p class="mt-0.5 text-ink">{{ issue.suggestion }}</p>
      </div>
    </div>
  </li>
</template>
