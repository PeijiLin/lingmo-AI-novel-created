<script setup lang="ts">
/**
 * 右栏审校理由卡：候选稿审校问题（HIGH/MEDIUM 默认展开，LOW 折叠）+ 连续性检查与误报裁定。
 * 只消费当前候选数据；裁定动作走页面级 store（绑定候选版本）。
 */
import { computed } from 'vue'
import { Button } from '@/components/ui'
import type { ReviewIssue } from '@/api/types'
import type { BookRunCandidate } from '@/api/wholeBook'
import { useWholeBook } from '@/composables/useWholeBookStore'

const props = defineProps<{
  review?: unknown
  continuity?: BookRunCandidate['continuity'] | null
}>()

const store = useWholeBook()
const { adjudicating } = store

interface ParsedReview {
  approved?: boolean
  overallScore?: number
  issues: ReviewIssue[]
}

const SEVERITY_RANK: Record<string, number> = { HIGH: 0, MEDIUM: 1, LOW: 2 }

const TYPE_LABEL: Record<string, string> = {
  CHARACTER_OOC: '人物失真',
  TIMELINE: '时间线',
  PLOT_HOLE: '情节漏洞',
  WORLDVIEW_CONFLICT: '设定冲突',
  STYLE_DRIFT: '文风漂移',
  CONTINUITY: '连续性',
  PACING: '节奏',
}

function parseReview(raw: unknown): ParsedReview | null {
  if (!raw || typeof raw !== 'object') return null
  const obj = raw as Record<string, unknown>
  const issues = Array.isArray(obj.issues)
    ? obj.issues
      .filter((item): item is Record<string, unknown> => !!item && typeof item === 'object')
      .map((item) => ({
        severity: typeof item.severity === 'string' ? item.severity : undefined,
        type: typeof item.type === 'string' ? item.type : undefined,
        evidence: typeof item.evidence === 'string' ? item.evidence : undefined,
        problem: typeof item.problem === 'string' ? item.problem : undefined,
        suggestion: typeof item.suggestion === 'string' ? item.suggestion : undefined,
      }))
    : []
  return {
    approved: typeof obj.approved === 'boolean' ? obj.approved : undefined,
    overallScore: typeof obj.overallScore === 'number' ? obj.overallScore : undefined,
    issues,
  }
}

const parsed = computed(() => parseReview(props.review))
const issues = computed<ReviewIssue[]>(() => {
  const list = parsed.value?.issues ?? []
  return list
    .map((issue, index) => ({ issue, index }))
    .sort((a, b) => (SEVERITY_RANK[a.issue.severity ?? ''] ?? 3) - (SEVERITY_RANK[b.issue.severity ?? ''] ?? 3) || a.index - b.index)
    .map((item) => item.issue)
})
const highCount = computed(() => issues.value.filter((issue) => issue.severity === 'HIGH').length)
const upperIssues = computed(() => issues.value.filter((issue) => issue.severity !== 'LOW'))
const lowIssues = computed(() => issues.value.filter((issue) => issue.severity === 'LOW'))

const report = computed(() => props.continuity?.report ?? null)
const warnings = computed(() => report.value?.warnings ?? [])
const checks = computed(() => (report.value?.checks ?? []).filter((check) => check.verdict && check.verdict !== 'PASS'))
const hasContinuity = computed(() => !!report.value && (
  !!report.value.summary || warnings.value.length > 0 || checks.value.length > 0
))
const visible = computed(() => issues.value.length > 0 || hasContinuity.value)

function typeLabel(type?: string): string {
  return type ? TYPE_LABEL[type] ?? type : '审校问题'
}

function severityText(severity?: string): string {
  return severity || 'NOTE'
}

function severityClass(severity?: string): string {
  if (severity === 'HIGH') return 'border border-cinnabar-line bg-cinnabar-wash text-cinnabar'
  if (severity === 'MEDIUM') return 'bg-warning-wash text-warning'
  return 'border border-mist-line bg-paper text-ink-secondary'
}
</script>

<template>
  <section
    v-if="visible"
    class="overflow-hidden rounded-md border border-mist-line bg-paper-surface"
    aria-label="审校理由"
    data-review-card
  >
    <header class="flex flex-wrap items-center gap-2 border-b border-mist-line px-3.5 py-2.5">
      <h3 class="text-xs font-semibold text-ink">审校理由</h3>
      <span class="text-caption text-ink-tertiary">
        <template v-if="issues.length">{{ issues.length }} 条 · 按严重度排序</template>
        <template v-else>连续性检查</template>
      </span>
      <span v-if="highCount" class="ml-auto text-caption font-medium text-cinnabar">{{ highCount }} 条 HIGH</span>
    </header>

    <div v-if="upperIssues.length" class="px-3.5">
      <article
        v-for="(issue, index) in upperIssues"
        :key="`${issue.severity}-${index}`"
        class="border-b border-dashed border-mist-line py-2.5 last:border-b-0"
        data-review-issue
      >
        <div class="flex flex-wrap items-center gap-2">
          <span
            class="rounded-sm px-1.5 py-0.5 text-caption font-semibold"
            :class="severityClass(issue.severity)"
            data-review-severity
          >
            {{ severityText(issue.severity) }}
          </span>
          <span class="text-caption font-medium text-ink">{{ typeLabel(issue.type) }}</span>
        </div>
        <dl class="mt-1.5 grid grid-cols-[40px_minmax(0,1fr)] gap-x-2 gap-y-0.5 text-caption leading-5">
          <dt class="text-ink-tertiary">结论</dt>
          <dd class="text-ink-secondary">{{ issue.problem || '—' }}</dd>
          <dt class="text-ink-tertiary">依据</dt>
          <dd class="text-ink-secondary">{{ issue.evidence || '—' }}</dd>
          <dt class="text-ink-tertiary">建议</dt>
          <dd class="text-ink-secondary">{{ issue.suggestion || '—' }}</dd>
        </dl>
      </article>
    </div>

    <details
      v-if="lowIssues.length"
      class="border-t border-dashed border-mist-line px-3.5 py-2.5 text-caption text-ink-tertiary"
      data-review-low
    >
      <summary class="flex cursor-pointer items-center gap-1.5 font-medium">
        <span class="rounded-sm border border-mist-line bg-paper px-1 text-caption font-semibold text-ink-secondary">LOW</span>
        另有 {{ lowIssues.length }} 条低优先建议，默认折叠
      </summary>
      <ul class="mt-2 space-y-1.5">
        <li
          v-for="(issue, index) in lowIssues"
          :key="`low-${index}`"
          class="rounded border border-mist-line bg-paper px-2 py-1.5 leading-4"
        >
          <p class="text-ink-secondary">{{ issue.problem || '低优先建议' }}</p>
          <p v-if="issue.suggestion" class="mt-0.5 text-ink-tertiary">建议：{{ issue.suggestion }}</p>
          <p v-if="issue.evidence" class="mt-0.5 text-ink-tertiary">依据：{{ issue.evidence }}</p>
        </li>
      </ul>
    </details>

    <div
      v-if="hasContinuity"
      class="space-y-1.5 border-t border-dashed border-mist-line px-3.5 py-2.5"
      data-continuity-section
    >
      <p v-if="report?.summary" class="text-caption leading-5 text-ink-secondary" data-continuity-summary>
        {{ report.summary }}
      </p>
      <p
        v-for="warning in warnings"
        :key="warning"
        class="rounded bg-warning-wash px-2 py-1 text-caption leading-4 text-warning"
        data-continuity-warning
      >
        {{ warning }}
      </p>
      <div
        v-for="check in checks"
        :key="check.checkId ?? check.description ?? 'check'"
        class="flex flex-wrap items-center gap-1.5"
        :data-continuity-check="check.checkId ?? undefined"
      >
        <span class="text-caption font-medium text-cinnabar">
          {{ check.description || check.kind || '连续性检查' }}（{{ check.verdict }}）
        </span>
        <span v-if="check.reason" class="text-caption text-ink-secondary">{{ check.reason }}</span>
        <span v-if="check.adjudicated" class="text-caption text-ink-tertiary">已裁定误报</span>
        <Button
          v-else
          variant="ghost"
          size="sm"
          class="h-6 px-1.5 text-caption"
          :disabled="!check.checkId"
          :loading="adjudicating"
          :data-adjudicate="check.checkId ?? undefined"
          @click="store.adjudicateCheck(check.checkId)"
        >
          裁定误报
        </Button>
      </div>
    </div>
  </section>
</template>
