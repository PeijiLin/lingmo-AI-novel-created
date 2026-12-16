<script setup lang="ts">
/**
 * 卷末审查（L5）：展示审查状态 / 报告问题，并允许发起审查或跳转到对应章节。
 */
import { computed } from 'vue'
import { ClipboardCheck } from 'lucide-vue-next'
import { Badge, Button } from '@/components/ui'
import type { BookReviewIssue, BookVolumeReview } from '@/api/wholeBook'

const props = defineProps<{
  volumeReview: BookVolumeReview | null
  reviewBusy: boolean
  canReview: boolean
}>()

const emit = defineEmits<{
  'create-review': []
  'jump-chapter': [ordinal: number]
}>()

const reviewStatusLabel: Record<string, string> = { GENERATING: '审查中', DONE: '已完成', FAILED: '失败' }
const reviewKindLabel: Record<string, string> = {
  CONFLICT: '跨章冲突',
  FORESHADOW: '伏笔',
  CHARACTER_ARC: '人物弧光',
  TIMELINE: '时间线',
  PLAN_DEVIATION: '计划偏差',
  CONTINUITY_MISSING: '连续性缺失',
  OTHER: '其他',
}

const reviewIssues = computed<BookReviewIssue[]>(() => {
  const report = props.volumeReview?.report
  if (!report) return []
  return [...(report.deterministicIssues ?? []), ...(report.modelIssues ?? [])]
})
</script>

<template>
  <section
    v-if="canReview || volumeReview"
    class="rounded border border-mist-line bg-paper/60 p-3"
    aria-label="卷末审查"
    data-volume-review
  >
    <div class="flex flex-wrap items-center gap-2">
      <h4 class="text-xs font-semibold text-ink">卷末审查</h4>
      <Badge v-if="volumeReview" variant="outline" data-review-status>
        第 {{ volumeReview.version }} 版 · {{ reviewStatusLabel[volumeReview.status] ?? volumeReview.status }}
      </Badge>
      <span v-if="volumeReview && !volumeReview.scopeComplete" class="text-caption text-ink-tertiary">
        仅覆盖本卷一部分（第 {{ volumeReview.startOrdinal }}–{{ volumeReview.endOrdinal }} 章）
      </span>
      <Button
        v-if="canReview && volumeReview?.status !== 'GENERATING'"
        class="ml-auto"
        variant="outline"
        size="sm"
        :loading="reviewBusy"
        data-review-create
        @click="emit('create-review')"
      >
        <ClipboardCheck class="size-3.5" />
        发起卷末审查
      </Button>
    </div>
    <p v-if="volumeReview?.status === 'GENERATING'" class="mt-2 text-xs text-ink-secondary">审查进行中，完成后自动刷新…</p>
    <p v-else-if="volumeReview?.status === 'FAILED'" class="mt-2 text-xs text-cinnabar" data-review-failed>
      审查失败：{{ volumeReview.failureReason }}
    </p>
    <template v-else-if="volumeReview?.report">
      <p v-if="volumeReview.report.summary" class="mt-2 text-xs leading-5 text-ink-secondary" data-review-summary>
        {{ volumeReview.report.summary }}
      </p>
      <p class="mt-1 text-caption text-ink-tertiary">
        阻断 {{ volumeReview.report.blockingCount }} · 警告 {{ volumeReview.report.warningCount }} · 提示 {{ volumeReview.report.infoCount }}
      </p>
      <ul v-if="reviewIssues.length" class="mt-2 space-y-1.5" data-review-issues>
        <li
          v-for="(issue, index) in reviewIssues"
          :key="index"
          class="rounded border border-mist-line bg-paper px-2 py-1.5"
        >
          <div class="flex flex-wrap items-center gap-1.5">
            <Badge variant="outline" :class="issue.severity === 'BLOCKING' ? 'text-cinnabar' : ''">
              {{ issue.severity === 'BLOCKING' ? '阻断' : issue.severity === 'WARNING' ? '警告' : '提示' }}
            </Badge>
            <button
              type="button"
              class="text-xs font-semibold text-cinnabar underline-offset-2 hover:underline"
              :data-review-jump="issue.chapterOrdinal"
              @click="emit('jump-chapter', issue.chapterOrdinal)"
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
