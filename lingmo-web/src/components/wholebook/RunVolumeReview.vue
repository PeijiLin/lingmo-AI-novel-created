<script setup lang="ts">
/**
 * 卷末审查（L5）：发起审查 / 展示报告摘要与问题列表。
 * 数据与操作全部来自页面级 useWholeBook store。
 */
import { computed } from 'vue'
import { ClipboardCheck } from 'lucide-vue-next'
import { Badge, Button } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import { injectStudioShell } from './studioShell'

const store = useWholeBook()
const shell = injectStudioShell()
const { runActions, review, reviewBusy, reviewIssues } = store

function jumpToIssueChapter(ordinal: number) {
  if (!store.selectOrdinal(ordinal)) return
  shell?.openReader()
}

const canReview = computed(() => runActions.value.includes('review'))
const showReviewBox = computed(() => canReview.value || !!review.value)

const reviewStatusLabel: Record<string, string> = { GENERATING: '审查中', DONE: '已完成', FAILED: '失败' }
const reviewKindLabel: Record<string, string> = {
  CONFLICT: '跨章冲突', FORESHADOW: '伏笔', CHARACTER_ARC: '人物弧光', TIMELINE: '时间线',
  PLAN_DEVIATION: '计划偏差', CONTINUITY_MISSING: '连续性缺失', OTHER: '其他',
}
</script>

<template>
  <section
    v-if="showReviewBox"
    class="rounded-lg border border-mist-line bg-paper-surface p-3"
    aria-label="卷末审查"
    data-volume-review
  >
    <div class="flex flex-wrap items-center gap-2">
      <h4 class="text-xs font-semibold text-ink">卷末审查</h4>
      <Badge v-if="review" variant="outline" data-review-status>
        第 {{ review.version }} 版 · {{ reviewStatusLabel[review.status] ?? review.status }}
      </Badge>
      <Button
        v-if="canReview && review?.status !== 'GENERATING'"
        class="ml-auto"
        variant="outline"
        size="sm"
        :loading="reviewBusy"
        data-review-create
        @click="store.createReview()"
      >
        <ClipboardCheck class="size-3.5" />
        发起卷末审查
      </Button>
    </div>
    <p v-if="review?.status === 'GENERATING'" class="mt-2 text-xs text-ink-secondary">审查进行中，完成后自动刷新…</p>
    <p v-else-if="review?.status === 'FAILED'" class="mt-2 text-xs text-cinnabar" data-review-failed>
      审查失败：{{ review.failureReason }}
    </p>
    <template v-else-if="review?.report">
      <p v-if="review.report.summary" class="mt-2 text-xs leading-5 text-ink-secondary" data-review-summary>
        {{ review.report.summary }}
      </p>
      <p class="mt-1 text-caption text-ink-tertiary">
        阻断 {{ review.report.blockingCount }} · 警告 {{ review.report.warningCount }} · 提示 {{ review.report.infoCount }}
      </p>
      <ul v-if="reviewIssues.length" class="mt-2 space-y-1.5" data-review-issues>
        <li v-for="(issue, index) in reviewIssues" :key="index" class="rounded border border-mist-line bg-paper px-2 py-1.5">
          <div class="flex flex-wrap items-center gap-1.5">
            <Badge variant="outline" :class="issue.severity === 'BLOCKING' ? 'text-cinnabar' : ''">
              {{ issue.severity === 'BLOCKING' ? '阻断' : issue.severity === 'WARNING' ? '警告' : '提示' }}
            </Badge>
            <button
              type="button"
              class="rounded-sm text-xs font-semibold text-cinnabar underline-offset-2 transition-colors hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              :data-review-jump="issue.chapterOrdinal"
              @click="jumpToIssueChapter(issue.chapterOrdinal)"
            >
              第 {{ issue.chapterOrdinal }} 章
            </button>
            <span class="text-caption text-ink-secondary">
              {{ reviewKindLabel[issue.kind] ?? issue.kind }}
              <template v-if="issue.relatedOrdinals?.length"> · 关联第 {{ issue.relatedOrdinals.join('、') }} 章</template>
            </span>
            <span class="text-caption text-ink-tertiary">{{ issue.source === 'DETERMINISTIC' ? '确定性预检' : '模型审查' }}</span>
          </div>
          <p class="mt-0.5 text-xs leading-5 text-ink-secondary">{{ issue.description }}</p>
          <blockquote v-if="issue.quote" class="mt-1 border-l-2 border-mist-line pl-2 text-xs leading-5 text-ink-secondary">
            「{{ issue.quote }}」<span v-if="!issue.quoteVerified" class="text-ink-tertiary">（引文未核实）</span>
          </blockquote>
        </li>
      </ul>
      <p v-else class="mt-2 text-xs text-ink-secondary">未发现问题。</p>
    </template>
    <p v-else class="mt-2 text-xs text-ink-secondary">
      章节就绪后可发起卷末审查：检查跨章冲突、伏笔回收、时间线与计划偏差。
    </p>
  </section>
</template>
