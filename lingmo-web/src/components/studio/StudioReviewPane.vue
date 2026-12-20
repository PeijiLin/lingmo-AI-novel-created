<script setup lang="ts">
/**
 * 章节创作台右栏 · 审校面板（Phase 0）：
 * 六维评分卡 + 暂不可采用原因 + 审校问题列表（可定位稿纸）。
 * 决策卡/重新审校/采用与发布在 Phase 1 接入。
 */
import { computed } from 'vue'
import type { ChapterStudioVo, StudioIssue } from '@/api/chapterStudio'

const props = defineProps<{
  studio: ChapterStudioVo
}>()

const emit = defineEmits<{
  locate: [issue: StudioIssue]
}>()

const review = computed(() => props.studio.review)
const issues = computed(() => props.studio.issues)
const blockers = computed(() => props.studio.capabilities.blockedReasons)

const SEVERITY_CLASS: Record<string, string> = {
  HIGH: 'border-cinnabar-line bg-cinnabar-wash text-cinnabar',
  MEDIUM: 'border-warning/30 bg-warning-wash text-warning',
  LOW: 'border-mist-line bg-paper text-ink-tertiary',
}
const SOURCE_LABEL: Record<string, string> = {
  CRITIC: '审校',
  CONTINUITY: '连续性',
}

const statusText = computed(() => {
  if (review.value.status === 'NONE') return '未审校'
  if (review.value.status === 'STALE') return '审校已过期'
  return review.value.approved ? '已通过' : '待处理'
})
const statusClass = computed(() => {
  if (review.value.status === 'NONE') return 'border-mist-line bg-paper text-ink-tertiary'
  if (review.value.status === 'STALE') return 'border-warning/30 bg-warning-wash text-warning'
  return review.value.approved
    ? 'border-success/30 bg-success-wash text-success'
    : 'border-cinnabar-line bg-cinnabar-wash text-cinnabar'
})

function percent(score: number, max: number): number {
  if (!max || max <= 0) return 0
  return Math.max(0, Math.min(100, Math.round((score / max) * 100)))
}
</script>

<template>
  <div class="flex h-full min-h-0 flex-col" data-studio-review-pane>
    <header class="flex shrink-0 items-center gap-2 border-b border-mist-line px-4 py-3">
      <h2 class="font-book text-sm font-semibold text-ink">本章案头</h2>
      <span class="rounded-full bg-paper px-1.5 py-0.5 text-caption text-ink-tertiary">
        {{ issues.length }}
      </span>
      <span
        class="ml-auto rounded-full border px-2 py-0.5 text-caption font-medium"
        :class="statusClass"
        data-review-status
      >
        {{ statusText }}
      </span>
    </header>

    <div class="min-h-0 flex-1 space-y-3 overflow-y-auto p-4">
      <!-- 六维评分卡 -->
      <section class="rounded-lg border border-mist-line bg-paper-surface p-3" data-score-card>
        <div class="flex items-baseline gap-2">
          <span class="font-book text-2xl font-bold text-ink">
            {{ review.overallScore ?? '—' }}
          </span>
          <span class="text-caption text-ink-tertiary">总分 / 10</span>
          <span v-if="review.stale" class="ml-auto text-caption text-warning">审校已过期</span>
        </div>
        <p v-if="review.summary" class="mt-1.5 text-caption leading-5 text-ink-secondary">
          {{ review.summary }}
        </p>
        <ul class="mt-3 space-y-1.5">
          <li v-for="dim in review.dimensions" :key="dim.code" class="flex items-center gap-2 text-caption">
            <span class="w-16 shrink-0 text-ink-secondary">{{ dim.label }}</span>
            <span class="h-1.5 min-w-0 flex-1 overflow-hidden rounded-full bg-mist-line/60">
              <span
                class="block h-full rounded-full bg-ink-indigo/70"
                :style="{ width: `${percent(dim.score, dim.max)}%` }"
              />
            </span>
            <span class="w-8 shrink-0 text-right tabular-nums text-ink-tertiary">
              {{ dim.score }}/{{ dim.max }}
            </span>
          </li>
        </ul>
      </section>

      <!-- 暂不可采用原因 -->
      <section
        v-if="blockers.length"
        class="rounded-lg border border-mist-line bg-paper px-3 py-2.5"
        data-blockers
      >
        <p class="text-caption font-semibold text-ink-secondary">暂不可采用</p>
        <ul class="mt-1 space-y-1">
          <li v-for="blocker in blockers" :key="blocker.code" class="text-caption leading-5 text-ink-tertiary">
            · {{ blocker.message }}
          </li>
        </ul>
      </section>

      <!-- 审校问题列表 -->
      <section class="space-y-2" aria-label="审校问题">
        <h3 class="text-caption font-semibold tracking-wide text-ink-tertiary">审校问题</h3>
        <p v-if="!issues.length" class="rounded-md border border-dashed border-mist-line px-3 py-4 text-center text-caption text-ink-tertiary">
          暂无审校问题
        </p>
        <article
          v-for="issue in issues"
          :key="issue.id"
          class="rounded-md border border-mist-line bg-paper-surface p-3"
          :data-issue-id="issue.id"
        >
          <header class="flex flex-wrap items-center gap-1.5">
            <span
              class="rounded-full border px-1.5 py-0.5 text-[11px] font-bold"
              :class="SEVERITY_CLASS[issue.severity]"
            >
              {{ issue.severity }}
            </span>
            <span class="text-caption text-ink-tertiary">
              {{ SOURCE_LABEL[issue.source] || issue.source }}{{ issue.type ? ` · ${issue.type}` : '' }}
            </span>
            <button
              v-if="issue.anchor?.verified"
              type="button"
              class="ml-auto text-caption text-ink-indigo hover:underline"
              @click="emit('locate', issue)"
            >
              定位稿纸
            </button>
          </header>
          <p v-if="issue.problem" class="mt-1.5 text-xs leading-5 text-ink">{{ issue.problem }}</p>
          <p
            v-if="issue.evidence"
            class="mt-1.5 border-l-2 border-mist-line pl-2 text-caption leading-5 text-ink-secondary"
          >
            依据：{{ issue.evidence }}
          </p>
          <p v-if="issue.suggestion" class="mt-1.5 text-caption leading-5 text-ink-tertiary">
            建议：{{ issue.suggestion }}
          </p>
        </article>
      </section>
    </div>
  </div>
</template>
