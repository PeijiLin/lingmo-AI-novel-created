<script setup lang="ts">
/**
 * 章节创作台右栏 · 审校面板（Phase 1）：
 * 六维评分卡 + 连续性裁定卡 A/B/C + 暂不可采用原因 + 可折叠审校问题列表。
 */
import { computed, ref, watch } from 'vue'
import type { ChapterStudioVo, StudioAnnotation, StudioIssue } from '@/api/chapterStudio'

const props = defineProps<{
  studio: ChapterStudioVo
  deciding?: boolean
  reReviewing?: boolean
  annotating?: boolean
  annotations?: StudioAnnotation[]
  selectedText?: string
  actionError?: string | null
  /** 手动稿件模式：无整书审校报告与作者标注，引导去 AI 流水线 */
  manual?: boolean
}>()

const emit = defineEmits<{
  locate: [issue: StudioIssue]
  decide: [plan: 'A' | 'B' | 'C']
  're-review': []
  annotate: [note: string]
  'delete-annotation': [id: number]
  'locate-annotation': [annotation: StudioAnnotation]
  'open-pipeline': []
}>()

const review = computed(() => props.studio.review)
const issues = computed(() => props.studio.issues)
const blockers = computed(() => props.studio.capabilities.blockedReasons)
const decision = computed(() => props.studio.decision ?? null)
const annotations = computed(() => props.annotations ?? props.studio.annotations ?? [])
const noteText = ref('')
const canSaveNote = computed(() => noteText.value.trim().length > 0 && !props.annotating)

function saveNote() {
  const note = noteText.value.trim()
  if (!note || props.annotating) return
  emit('annotate', note)
  noteText.value = ''
}

const selectedPlan = ref<'A' | 'B' | 'C' | null>(null)
const expandedId = ref<string | null>(issues.value[0]?.id ?? null)
const decisionCard = ref<HTMLElement | null>(null)

watch(
  () => [decision.value?.issueId, decision.value?.resolved] as const,
  () => {
    selectedPlan.value = null
  },
)

watch(
  () => issues.value.map((issue) => issue.id).join(','),
  () => {
    if (!issues.value.some((issue) => issue.id === expandedId.value)) {
      expandedId.value = issues.value[0]?.id ?? null
    }
  },
)

const selectedOption = computed(() =>
  decision.value?.options.find((option) => option.plan === selectedPlan.value) ?? null,
)

const resolvedOption = computed(() =>
  decision.value?.options.find((option) => option.plan === decision.value?.resolvedPlan) ?? null,
)

const SEVERITY_CLASS: Record<string, string> = {
  HIGH: 'border-cinnabar-line bg-cinnabar-wash text-cinnabar',
  MEDIUM: 'border-warning/30 bg-warning-wash text-warning',
  LOW: 'border-mist-line bg-paper text-ink-tertiary',
}
const SOURCE_LABEL: Record<string, string> = {
  CRITIC: '审校',
  CONTINUITY: '连续性',
}
const RISK_LABEL: Record<string, string> = {
  low: '低风险',
  medium: '中风险',
  high: '高风险',
}
const RISK_CLASS: Record<string, string> = {
  low: 'text-success',
  medium: 'text-warning',
  high: 'text-cinnabar',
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

const decisionHint = computed(() => {
  const current = decision.value
  if (!current) return ''
  if (current.resolved) {
    return current.resolvedPlan === 'C'
      ? '已记录裁定 · 可以继续处理其他问题，或直接采用候选。'
      : '已改稿 · 可以继续处理其他问题，或直接采用候选。'
  }
  if (selectedPlan.value) return `已选 ${selectedPlan.value} 案 · 确认后才改动稿纸`
  return '先选一个处理方案；处理完才能采用候选。'
})

const confirmLabel = computed(() => {
  if (decision.value?.resolved) return '已裁定'
  if (!selectedPlan.value) return '采用方案并改稿'
  return selectedPlan.value === 'C' ? '采用 C 案（不改正文）' : `采用 ${selectedPlan.value} 案并改稿`
})

function percent(score: number, max: number): number {
  if (!max || max <= 0) return 0
  return Math.max(0, Math.min(100, Math.round((score / max) * 100)))
}

function choosePlan(plan: 'A' | 'B' | 'C') {
  if (decision.value?.resolved || props.deciding) return
  selectedPlan.value = plan
}

function confirmDecision() {
  if (!selectedPlan.value || decision.value?.resolved || props.deciding) return
  emit('decide', selectedPlan.value)
}

function toggleIssue(issue: StudioIssue) {
  expandedId.value = expandedId.value === issue.id ? null : issue.id
}

function focusDecision() {
  const card = decisionCard.value
  if (!card) return
  card.scrollIntoView?.({ block: 'center', behavior: 'smooth' })
  card.classList.remove('studio-decision-flash')
  // 触发一次重排以重新播放高亮动画
  void card.offsetWidth
  card.classList.add('studio-decision-flash')
  setTimeout(() => card.classList.remove('studio-decision-flash'), 1200)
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
      <section
        v-if="manual"
        class="rounded-lg border border-mist-line bg-paper px-3 py-2.5 text-caption leading-5 text-ink-secondary"
        data-manual-review-hint
      >
        <p>当前为手动稿件，尚未生成整书审校报告。</p>
        <button
          type="button"
          class="mt-1.5 rounded-md border border-mist-line px-2 py-0.5 text-caption font-medium text-ink-indigo transition-colors hover:bg-paper-surface focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          data-open-pipeline
          @click="emit('open-pipeline')"
        >
          去 AI 流水线审校
        </button>
      </section>

      <!-- 六维评分卡 -->
      <section class="rounded-lg border border-mist-line bg-paper-surface p-3" data-score-card>
        <div class="flex items-baseline gap-2">
          <span class="font-book text-2xl font-bold text-ink">
            {{ review.overallScore ?? '—' }}
          </span>
          <span class="text-caption text-ink-tertiary">总分 / 10</span>
          <button
            v-if="review.stale"
            type="button"
            class="ml-auto rounded-md border border-warning/40 px-2 py-0.5 text-caption font-medium text-warning transition-colors hover:bg-warning-wash focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed disabled:opacity-50"
            data-re-review
            :disabled="reReviewing"
            @click="emit('re-review')"
          >
            {{ reReviewing ? '审校中…' : '重新审校' }}
          </button>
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

      <!-- 连续性裁定卡 A/B/C -->
      <section
        v-if="decision"
        ref="decisionCard"
        class="rounded-lg border p-3"
        :class="decision.resolved
          ? 'border-success/30 bg-success-wash/40'
          : 'border-cinnabar-line/60 bg-paper-surface'"
        data-decision-card
        :data-decision-resolved="decision.resolved ? 'true' : 'false'"
        aria-labelledby="studioDecisionTitle"
      >
        <div class="flex items-start gap-2">
          <span
            class="mt-0.5 inline-flex size-6 shrink-0 items-center justify-center rounded-full font-book text-xs font-bold"
            :class="decision.resolved
              ? 'bg-success/15 text-success'
              : 'bg-cinnabar-wash text-cinnabar'"
            aria-hidden="true"
          >
            {{ decision.resolved ? '定' : '裁' }}
          </span>
          <div class="min-w-0 flex-1">
            <p class="text-caption font-semibold" :class="decision.resolved ? 'text-success' : 'text-cinnabar'" data-decision-kicker>
              {{ decision.kicker }}
            </p>
            <h3 id="studioDecisionTitle" class="mt-0.5 text-xs font-semibold leading-5 text-ink" data-decision-title>
              {{ decision.title }}
            </h3>
          </div>
        </div>

        <p class="mt-2 text-caption leading-5 text-ink-secondary" data-decision-desc>
          {{ decision.description }}
        </p>
        <p
          v-if="decision.evidence"
          class="mt-1.5 border-l-2 border-mist-line pl-2 text-caption leading-5 text-ink-tertiary"
        >
          正文：「{{ decision.evidence }}」
        </p>

        <div class="mt-2.5 grid grid-cols-3 gap-1.5" role="group" aria-label="处理方案">
          <button
            v-for="option in decision.options"
            :key="option.plan"
            type="button"
            class="rounded-md border px-2 py-1.5 text-left transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed"
            :class="(decision.resolved ? decision.resolvedPlan : selectedPlan) === option.plan
              ? 'border-cinnabar bg-cinnabar-wash text-cinnabar'
              : 'border-mist-line bg-paper-surface text-ink-secondary hover:border-ink-indigo/40'"
            :data-decision-plan="option.plan"
            :aria-pressed="selectedPlan === option.plan"
            :disabled="decision.resolved || deciding"
            @click="choosePlan(option.plan)"
          >
            <span class="flex items-center gap-1">
              <span class="inline-flex size-4 items-center justify-center rounded-full border border-current text-caption font-bold">
                {{ option.plan }}
              </span>
              <span class="truncate text-caption font-semibold">{{ option.name }}</span>
            </span>
            <span class="mt-0.5 block truncate text-caption text-ink-tertiary">{{ option.sub }}</span>
          </button>
        </div>

        <div class="mt-2 rounded-md border border-mist-line bg-paper px-2.5 py-2 text-caption leading-5">
          <template v-if="decision.resolved">
            <p class="text-ink-secondary" data-decision-resolved-note>
              已按 {{ decision.resolvedPlan }} 案处理{{ decision.resolvedNote ? `：${decision.resolvedNote}` : '' }}。
            </p>
            <p v-if="resolvedOption" class="mt-1 text-ink-tertiary">{{ resolvedOption.description }}</p>
          </template>
          <template v-else-if="selectedOption">
            <p class="text-ink-secondary" data-decision-detail-desc>{{ selectedOption.description }}</p>
            <p class="mt-1 flex items-center gap-2 text-ink-tertiary">
              <span>{{ selectedOption.meta }}</span>
              <span class="font-medium" :class="RISK_CLASS[selectedOption.risk] || 'text-ink-tertiary'">
                {{ RISK_LABEL[selectedOption.risk] || selectedOption.risk }}
              </span>
            </p>
          </template>
          <p v-else class="text-ink-tertiary" data-decision-detail-empty>
            点选一个方案，这里会展开具体改法与代价；稿纸不会立即变化。
          </p>
        </div>

        <p v-if="actionError" role="alert" class="mt-2 text-caption text-cinnabar" data-decision-error>
          {{ actionError }}
        </p>

        <div class="mt-2.5 flex flex-wrap items-center gap-2">
          <span class="min-w-0 flex-1 text-caption leading-4 text-ink-tertiary" data-decision-hint>
            {{ decisionHint }}
          </span>
          <button
            type="button"
            class="shrink-0 rounded-md px-2.5 py-1 text-caption font-semibold transition-opacity focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed disabled:opacity-50"
            :class="decision.resolved
              ? 'border border-mist-line bg-paper text-ink-tertiary'
              : 'bg-cinnabar text-white hover:opacity-90'"
            data-confirm-decision
            :disabled="!selectedPlan || decision.resolved || deciding"
            @click="confirmDecision"
          >
            {{ deciding ? '裁定中…' : confirmLabel }}
          </button>
        </div>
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

      <!-- 作者标注（手动稿件无工作副本标注存储，隐藏） -->
      <section v-if="!manual" class="rounded-lg border border-mist-line bg-paper-surface p-3" data-annotation-section>
        <div class="flex items-center gap-2">
          <h3 class="text-caption font-semibold tracking-wide text-ink-tertiary">作者标注</h3>
          <span class="rounded-full bg-paper px-1.5 py-0.5 text-caption text-ink-tertiary" data-annotation-count>
            {{ annotations.length }}
          </span>
        </div>
        <p v-if="selectedText" class="mt-1.5 truncate text-caption text-ink-secondary" data-annotation-selection>
          已选：「{{ selectedText }}」
        </p>
        <form class="mt-2 flex flex-col gap-1.5" @submit.prevent="saveNote">
          <textarea
            v-model="noteText"
            rows="2"
            class="w-full resize-none rounded-md border border-mist-line bg-paper px-2 py-1.5 text-caption leading-5 text-ink outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            placeholder="记下你的判断、待改点或想保留的句子…"
            data-annotation-input
          />
          <button
            type="submit"
            class="self-end rounded-md border border-mist-line px-2.5 py-1 text-caption font-medium text-ink-secondary transition-colors hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed disabled:opacity-40"
            data-annotation-save
            :disabled="!canSaveNote"
          >
            {{ annotating ? '保存中…' : '记到稿纸旁注' }}
          </button>
        </form>
        <ul v-if="annotations.length" class="mt-2 space-y-1.5">
          <li
            v-for="annotation in annotations"
            :key="annotation.id"
            class="rounded-md border border-mist-line bg-paper px-2.5 py-2"
            :data-annotation-id="annotation.id"
          >
            <p class="text-caption text-ink-tertiary">
              第 {{ annotation.paragraph + 1 }} 段<template v-if="annotation.quote"> · 「{{ annotation.quote }}」</template>
            </p>
            <p class="mt-0.5 text-caption leading-5 text-ink-secondary">{{ annotation.note }}</p>
            <div class="mt-1 flex gap-1.5">
              <button
                type="button"
                class="rounded border border-mist-line px-1.5 py-0.5 text-caption text-ink-indigo transition-colors hover:bg-paper-surface focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                :data-locate-annotation="annotation.id"
                @click="emit('locate-annotation', annotation)"
              >
                定位
              </button>
              <button
                type="button"
                class="rounded border border-mist-line px-1.5 py-0.5 text-caption text-ink-tertiary transition-colors hover:bg-paper-surface focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                :data-delete-annotation="annotation.id"
                @click="emit('delete-annotation', annotation.id)"
              >
                删除
              </button>
            </div>
          </li>
        </ul>
      </section>

      <!-- 审校问题列表 -->
      <section class="space-y-2" aria-label="审校问题">
        <h3 class="text-caption font-semibold tracking-wide text-ink-tertiary">审校问题</h3>
        <p
          v-if="!issues.length"
          class="rounded-md border border-dashed border-mist-line px-3 py-4 text-center text-caption text-ink-tertiary"
        >
          暂无审校问题
        </p>
        <article
          v-for="issue in issues"
          :key="issue.id"
          class="rounded-md border bg-paper-surface"
          :class="issue.resolved ? 'border-success/30' : 'border-mist-line'"
          :data-issue-id="issue.id"
          :data-issue-resolved="issue.resolved ? 'true' : 'false'"
        >
          <button
            type="button"
            class="flex w-full items-center gap-1.5 px-3 py-2 text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            :data-issue-head="issue.id"
            :aria-expanded="expandedId === issue.id"
            @click="toggleIssue(issue)"
          >
            <span
              class="shrink-0 rounded-full border px-1.5 py-0.5 text-[11px] font-bold"
              :class="issue.resolved ? 'border-success/30 bg-success-wash text-success' : (SEVERITY_CLASS[issue.severity] || '')"
            >
              {{ issue.resolved ? '已处理' : issue.severity }}
            </span>
            <span class="min-w-0 flex-1 truncate text-caption font-medium text-ink">
              {{ issue.problem || issue.type || issue.id }}
            </span>
            <span class="shrink-0 text-caption text-ink-tertiary" aria-hidden="true">
              {{ expandedId === issue.id ? '收起' : '展开' }}
            </span>
          </button>

          <div v-show="expandedId === issue.id" class="border-t border-mist-line px-3 py-2.5" :data-issue-body="issue.id">
            <p class="text-caption text-ink-tertiary">
              {{ SOURCE_LABEL[issue.source] || issue.source }}{{ issue.type ? ` · ${issue.type}` : '' }}
            </p>
            <p v-if="issue.problem" class="mt-1 text-xs leading-5 text-ink">{{ issue.problem }}</p>
            <p
              v-if="issue.evidence"
              class="mt-1.5 border-l-2 border-mist-line pl-2 text-caption leading-5 text-ink-secondary"
            >
              依据：{{ issue.evidence }}
            </p>
            <p v-if="issue.suggestion" class="mt-1.5 text-caption leading-5 text-ink-tertiary">
              建议：{{ issue.suggestion }}
            </p>
            <p
              v-if="issue.resolved && issue.resolution"
              class="mt-1.5 flex items-center gap-1 text-caption text-success"
              :data-issue-resolution="issue.id"
            >
              ✓ {{ issue.resolution }}
            </p>
            <div class="mt-2 flex flex-wrap gap-1.5">
              <button
                v-if="issue.anchor?.verified"
                type="button"
                class="rounded border border-mist-line px-2 py-0.5 text-caption text-ink-indigo transition-colors hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                :data-locate="issue.id"
                @click="emit('locate', issue)"
              >
                定位到稿纸
              </button>
              <button
                v-if="!issue.resolved && issue.source === 'CONTINUITY' && issue.severity === 'HIGH'"
                type="button"
                class="rounded border border-cinnabar-line px-2 py-0.5 text-caption text-cinnabar transition-colors hover:bg-cinnabar-wash focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                data-focus-decision
                @click="focusDecision"
              >
                去裁定
              </button>
            </div>
          </div>
        </article>
      </section>
    </div>
  </div>
</template>

<style>
.studio-decision-flash {
  box-shadow: 0 0 0 4px rgba(180, 68, 59, 0.16);
  transition: box-shadow 0.4s ease;
}
</style>
