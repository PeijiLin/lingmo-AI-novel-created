<script lang="ts">
import type { ReviewIssue } from '@/api/types'
import type { BookRunCandidate, BookRunChapter } from '@/api/wholeBook'
import type { PendingCheck } from '@/composables/useWholeBookStore'
import type { PlanSpineGroup } from '@/utils/planProgress'

export interface ContinuityCheckItem {
  checkId?: string
  kind?: string
  description?: string
  verdict?: string
  reason?: string
  adjudicated?: boolean
  adjudicationReason?: string | null
}

const REVIEW_TYPE_LABEL: Record<string, string> = {
  CHARACTER_OOC: '人物失真',
  TIMELINE: '时间线',
  PLOT_HOLE: '情节漏洞',
  WORLDVIEW_CONFLICT: '设定冲突',
  STYLE_DRIFT: '文风漂移',
  CONTINUITY: '连续性',
  PACING: '节奏',
}

export function reviewTypeLabel(type?: string): string {
  return type ? REVIEW_TYPE_LABEL[type] ?? type : '审校问题'
}

export function verdictLabel(verdict?: string): string {
  if (verdict === 'WARN') return '警告 · WARN'
  return `阻断 · ${verdict || 'BLOCKED'}`
}

export function isChapterAdoptedState(
  selectedOrdinal: number | null,
  planSpine: PlanSpineGroup[],
  currentChapter: BookRunChapter | null,
): boolean {
  if (selectedOrdinal != null) {
    for (const group of planSpine) {
      const hit = group.chapters.find((chapter) => chapter.ordinal === selectedOrdinal)
      if (hit) return (hit.operationalState ?? hit.state) === 'adopted'
    }
  }
  return currentChapter?.status === 'ADOPTED'
}

export function resolveCurrentCandidate(
  candidate: BookRunCandidate | null,
  openOrdinal: number | null,
  selectedOrdinal: number | null,
): BookRunCandidate | null {
  if (!candidate) return null
  if (openOrdinal != null && selectedOrdinal != null && openOrdinal !== selectedOrdinal) return null
  return candidate
}

/** Block B1：当前章未通过且未裁定的连续性检查 */
export function getB1Checks(candidate: BookRunCandidate | null): ContinuityCheckItem[] {
  const checks = candidate?.continuity?.report?.checks ?? []
  return checks.filter((check) => Boolean(check.verdict && check.verdict !== 'PASS' && !check.adjudicated))
}

/** Block B2：当前章 Critic HIGH 问题（已采用章隐藏） */
export function getB2HighIssues(candidate: BookRunCandidate | null, adopted: boolean): ReviewIssue[] {
  if (adopted || !candidate?.review || typeof candidate.review !== 'object') return []
  const raw = (candidate.review as { issues?: unknown }).issues
  if (!Array.isArray(raw)) return []
  return raw
    .filter((item): item is Record<string, unknown> => Boolean(item && typeof item === 'object'))
    .filter((item) => item.severity === 'HIGH')
    .map((item) => ({
      severity: 'HIGH',
      type: typeof item.type === 'string' ? item.type : undefined,
      evidence: typeof item.evidence === 'string' ? item.evidence : undefined,
      problem: typeof item.problem === 'string' ? item.problem : undefined,
      suggestion: typeof item.suggestion === 'string' ? item.suggestion : undefined,
    }))
}

/** Block C：跨章未裁定项（剔除已在 B1 展示或当前章已裁定为误报的检查） */
export function getOtherPendingChecks(
  pendingChecks: PendingCheck[],
  currentChapterKey: string | null,
  b1Checks: ContinuityCheckItem[],
  currentChecks: ContinuityCheckItem[] = [],
): PendingCheck[] {
  const excluded = new Set<string>()
  if (currentChapterKey) {
    for (const check of b1Checks) {
      if (check.checkId) excluded.add(`${currentChapterKey}::${check.checkId}`)
    }
    for (const check of currentChecks) {
      if (check.checkId && check.adjudicated) excluded.add(`${currentChapterKey}::${check.checkId}`)
    }
  }
  return pendingChecks.filter((item) => !excluded.has(`${item.chapterKey}::${item.checkId}`))
}
</script>

<script setup lang="ts">
/**
 * 零滚动冲突与重写行动区（承载于 WorkRail 待办页签）：
 * - Block B1：当前章连续性阻断（定位正文 / 裁定误报 / 换版重写）；
 * - Block B2：当前章审校高优提醒（定位正文 / 换版重写，不含裁定误报，不计入待办 N，已采用隐藏）；
 * - Block C：其他章节待裁定（可折叠，跳转目标章不改动当前章滚动，支持刷新与两步全部放行）。
 */
import { computed, ref } from 'vue'
import { AlertTriangle, ChevronDown, ChevronRight, CircleAlert, GitBranch, RefreshCw } from 'lucide-vue-next'
import { Badge, Button } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'

const emit = defineEmits<{
  (e: 'locate-evidence', query: string): void
  (e: 'jump-chapter', ordinal: number): void
}>()

const store = useWholeBook()
const {
  run,
  planSpine,
  selectedOrdinal,
  openOrdinal,
  candidate,
  adjudicating,
  pendingChecks,
  scanning,
  batchBusy,
  confirmBatch,
} = store

const otherExpanded = ref(true)

const currentChapter = computed(() => {
  const ordinal = selectedOrdinal.value
  if (ordinal == null) return null
  return (run.value?.chapters ?? []).find((chapter) => chapter.ordinal === ordinal) ?? null
})

const currentCandidate = computed(() =>
  resolveCurrentCandidate(candidate.value, openOrdinal.value, selectedOrdinal.value),
)

const isCurrentAdopted = computed(() =>
  isChapterAdoptedState(selectedOrdinal.value, planSpine.value, currentChapter.value),
)

const b1Checks = computed(() => getB1Checks(currentCandidate.value))
const b2Issues = computed(() => getB2HighIssues(currentCandidate.value, isCurrentAdopted.value))
const otherChecks = computed(() =>
  getOtherPendingChecks(
    pendingChecks.value,
    currentChapter.value?.chapterKey ?? null,
    b1Checks.value,
    currentCandidate.value?.continuity?.report?.checks ?? [],
  ),
)

function continuityRewriteReason(check: ContinuityCheckItem): string {
  const head = check.description || check.kind || '连续性冲突'
  return check.reason ? `修复连续性冲突：${head}（${check.reason}）` : `修复连续性冲突：${head}`
}

function reviewRewriteReason(issue: ReviewIssue): string {
  const detail = [issue.problem, issue.suggestion].filter((part): part is string => Boolean(part?.trim()))
  return detail.length ? `修正审校高优问题：${detail.join('；')}` : '修正审校高优问题'
}

function locateFromContinuity(check: ContinuityCheckItem) {
  const query = (check.reason || check.description || check.kind || '').trim()
  emit('locate-evidence', query)
}

function locateFromReview(issue: ReviewIssue) {
  const query = (issue.evidence || issue.problem || '').trim()
  emit('locate-evidence', query)
}

function rewriteForContinuity(check: ContinuityCheckItem) {
  if (!currentChapter.value) return
  void store.openRewrite(currentChapter.value, continuityRewriteReason(check))
}

function rewriteForReview(issue: ReviewIssue) {
  if (!currentChapter.value) return
  void store.openRewrite(currentChapter.value, reviewRewriteReason(issue))
}
</script>

<template>
  <div v-if="b1Checks.length || b2Issues.length || otherChecks.length" class="space-y-3" data-conflict-action-panel>
    <!-- Block B1：当前章连续性阻断 -->
    <section
      v-if="b1Checks.length"
      class="space-y-2 rounded-md border border-cinnabar-line bg-cinnabar-wash/40 p-2.5"
      aria-label="当前章连续性阻断"
      data-conflict-b1
    >
      <header class="flex items-center gap-1.5">
        <AlertTriangle class="size-3.5 shrink-0 text-cinnabar" aria-hidden="true" />
        <h4 class="text-xs font-semibold text-ink">当前章连续性阻断</h4>
        <Badge variant="outline" size="sm" class="ml-auto border-cinnabar-line text-cinnabar">
          阻断 {{ b1Checks.length }}
        </Badge>
      </header>
      <article
        v-for="check in b1Checks"
        :key="check.checkId ?? `${check.kind}-${check.description}`"
        class="space-y-1.5 rounded-md border border-mist-line bg-paper-surface p-2.5"
        :data-b1-check="check.checkId ?? undefined"
      >
        <div class="flex flex-wrap items-center gap-1.5">
          <span
            class="rounded-sm border px-1.5 py-0.5 text-caption font-semibold"
            :class="check.verdict === 'WARN'
              ? 'border-warning/30 bg-warning-wash text-warning'
              : 'border-cinnabar-line bg-cinnabar-wash text-cinnabar'"
          >
            {{ verdictLabel(check.verdict) }}
          </span>
          <span class="text-xs font-medium text-ink">
            {{ check.description || check.kind || '连续性检查' }}
          </span>
        </div>
        <p v-if="check.reason" class="text-caption leading-5 text-ink-secondary">
          {{ check.reason }}
        </p>
        <div class="flex flex-wrap items-center gap-1.5 pt-0.5">
          <Button
            variant="ghost"
            size="sm"
            class="h-7 px-2 text-caption"
            data-b1-locate
            @click="locateFromContinuity(check)"
          >
            定位正文
          </Button>
          <Button
            variant="outline"
            size="sm"
            class="h-7 px-2 text-caption"
            :disabled="!check.checkId || !currentChapter"
            :loading="adjudicating"
            data-b1-adjudicate
            @click="store.adjudicateCheck(check.checkId)"
          >
            裁定误报
          </Button>
          <Button
            variant="outline"
            size="sm"
            class="h-7 px-2 text-caption"
            :disabled="!currentChapter"
            data-b1-rewrite
            @click="rewriteForContinuity(check)"
          >
            换版重写
          </Button>
        </div>
      </article>
    </section>

    <!-- Block B2：当前章审校高优提醒（不计入待办 N；已采用章隐藏；无裁定误报） -->
    <section
      v-if="b2Issues.length"
      class="space-y-2 rounded-md border border-warning/30 bg-warning-wash/60 p-2.5"
      aria-label="当前章审校高优提醒"
      data-conflict-b2
    >
      <header class="flex items-center gap-1.5">
        <CircleAlert class="size-3.5 shrink-0 text-warning" aria-hidden="true" />
        <h4 class="text-xs font-semibold text-ink">当前章审校高优提醒</h4>
        <Badge variant="warning" size="sm" class="ml-auto">
          提醒 {{ b2Issues.length }}
        </Badge>
      </header>
      <article
        v-for="(issue, index) in b2Issues"
        :key="`${issue.type ?? 'high'}-${index}`"
        class="space-y-1.5 rounded-md border border-mist-line bg-paper-surface p-2.5"
        data-b2-issue
      >
        <div class="flex flex-wrap items-center gap-1.5">
          <span class="rounded-sm bg-warning-wash px-1.5 py-0.5 text-caption font-semibold text-warning">
            高优 · HIGH
          </span>
          <span class="text-xs font-medium text-ink">{{ reviewTypeLabel(issue.type) }}</span>
        </div>
        <p class="text-caption leading-5 text-ink">{{ issue.problem || '审校高优问题' }}</p>
        <p v-if="issue.evidence" class="text-caption leading-5 text-ink-secondary">
          依据：{{ issue.evidence }}
        </p>
        <p v-if="issue.suggestion" class="text-caption leading-5 text-ink-tertiary">
          建议：{{ issue.suggestion }}
        </p>
        <div class="flex flex-wrap items-center gap-1.5 pt-0.5">
          <Button
            variant="ghost"
            size="sm"
            class="h-7 px-2 text-caption"
            data-b2-locate
            @click="locateFromReview(issue)"
          >
            定位正文
          </Button>
          <Button
            variant="outline"
            size="sm"
            class="h-7 px-2 text-caption"
            :disabled="!currentChapter"
            data-b2-rewrite
            @click="rewriteForReview(issue)"
          >
            换版重写
          </Button>
        </div>
      </article>
    </section>

    <!-- Block C：其他章节待裁定（可折叠） -->
    <section
      v-if="otherChecks.length"
      class="rounded-md border border-mist-line bg-paper-surface p-2.5"
      aria-label="其他章节待裁定"
      data-conflict-c
    >
      <div class="flex items-center gap-1.5">
        <button
          type="button"
          class="flex min-w-0 flex-1 items-center gap-1.5 rounded-sm py-0.5 text-left text-xs font-semibold text-ink transition-colors hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :aria-expanded="otherExpanded ? 'true' : 'false'"
          data-conflict-c-toggle
          @click="otherExpanded = !otherExpanded"
        >
          <ChevronDown v-if="otherExpanded" class="size-3.5 shrink-0 text-ink-secondary" aria-hidden="true" />
          <ChevronRight v-else class="size-3.5 shrink-0 text-ink-secondary" aria-hidden="true" />
          <GitBranch class="size-3.5 shrink-0 text-ink-secondary" aria-hidden="true" />
          <span class="truncate">其他章节待裁定</span>
          <Badge variant="outline" size="sm">{{ otherChecks.length }}</Badge>
        </button>
        <Button
          variant="ghost"
          size="sm"
          class="h-7 shrink-0 px-2 text-caption"
          :loading="scanning"
          data-scan-issues
          @click="store.scanIssues()"
        >
          <RefreshCw v-if="!scanning" class="size-3" aria-hidden="true" />
          刷新
        </Button>
      </div>

      <div v-show="otherExpanded" class="mt-2 space-y-2">
        <article
          v-for="check in otherChecks"
          :key="`${check.chapterKey}-${check.checkId}`"
          class="space-y-1 rounded-md border border-mist-line bg-paper p-2"
          :data-c-check="check.checkId"
        >
          <p class="text-caption leading-5 text-ink">
            <span class="font-semibold">第 {{ check.chapterOrdinal }} 章</span>
            · {{ check.description || check.kind || '连续性检查' }}
            <span class="text-ink-tertiary">（{{ verdictLabel(check.verdict) }}）</span>
          </p>
          <p v-if="check.reason" class="text-caption leading-4 text-ink-secondary">{{ check.reason }}</p>
          <div class="pt-0.5">
            <Button
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-caption text-ink-indigo"
              :data-jump-chapter="check.chapterOrdinal"
              @click="emit('jump-chapter', check.chapterOrdinal)"
            >
              跳转第 {{ check.chapterOrdinal }} 章
            </Button>
          </div>
        </article>

        <Button
          :variant="confirmBatch ? 'default' : 'outline'"
          size="sm"
          class="w-full"
          :loading="batchBusy"
          data-batch-adjudicate
          @click="store.adjudicateAll()"
        >
          {{ confirmBatch
            ? `确认全部放行（${pendingChecks.length} 项）`
            : (b1Checks.length > 0 ? '全部按误报放行（含当前章）' : '全部按误报放行') }}
        </Button>
      </div>
    </section>
  </div>
</template>
