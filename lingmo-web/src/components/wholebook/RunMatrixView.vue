<script setup lang="ts">
/**
 * 整书创作 · 全景进度表（Mira 风格只读总览 + 行内快捷操作）：
 * - 吸顶表头 9 列：序号 | 章节 | 规划 | 执笔 | 审校 | 连续性 | 字数 | 状态 | 快捷操作；
 * - 所有状态与阶段徽章均采用「符号/图标 + 中文文字」双通道，严禁仅靠颜色区分；
 * - 阻断/冲突行使用低饱和暖底高亮（bg-cinnabar-wash/40）并提供行内快捷操作；
 * - 采用按钮统一使用 outline 语义（不使用朱砂实心主按钮）。
 */
import { computed } from 'vue'
import { Button } from '@/components/ui'
import type { BookChapterCard, BookRunChapter } from '@/api/wholeBook'
import { adoptable, useWholeBook } from '@/composables/useWholeBookStore'
import type { LiveChapterDraft } from '@/composables/useWholeBookStream'
import { chapterStateVisual, type PlanChapterState, type PlanChapterTone, type PlanSpineChapter } from '@/utils/planProgress'

type MatrixFilter = 'all' | 'running' | 'ready' | 'blocked'

interface MatrixCellBadge {
  symbol: string
  text: string
  tone: PlanChapterTone
}

interface MatrixRow {
  rowKey: string
  index: number
  ordinal: number
  title: string
  volumeTag: string
  selectable: boolean
  spineChapter: PlanSpineChapter
  runChapter: BookRunChapter | null
  planCard: BookChapterCard | null
  liveDraft: LiveChapterDraft | null
  conflict: boolean
}

const props = withDefaults(defineProps<{
  filter?: MatrixFilter
}>(), {
  filter: 'all',
})

const emit = defineEmits<{
  (e: 'inspect-chapter', ordinal: number): void
  (e: 'handle-conflict', ordinal: number): void
  (e: 'rewrite-chapter', chapter: BookRunChapter): void
  (e: 'adopt-chapter', chapter: BookRunChapter): void
  (e: 'reset-filter'): void
}>()

const store = useWholeBook()
const { planSpine, liveDrafts, runBusy, selectedOrdinal } = store

const CN_NUM = ['一', '二', '三', '四', '五', '六', '七', '八', '九', '十']

function cnNumber(value: number): string {
  if (value <= 10) return CN_NUM[value - 1] ?? String(value)
  if (value < 20) return `十${CN_NUM[value - 11] ?? ''}`
  const tens = Math.floor(value / 10)
  const ones = value % 10
  return `${CN_NUM[tens - 1] ?? tens}十${ones ? CN_NUM[ones - 1] : ''}`
}

function formatNumber(value: number | null | undefined): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '0'
  return value.toLocaleString('en-US')
}

const TONE_BADGE_CLASS: Record<PlanChapterTone, string> = {
  cinnabar: 'border border-cinnabar-line bg-cinnabar-wash text-cinnabar',
  success: 'bg-success-wash text-success',
  indigo: 'bg-ink-indigo/10 text-ink-indigo',
  warning: 'bg-warning-wash text-warning',
  muted: 'bg-paper text-ink-tertiary',
}

const rows = computed<MatrixRow[]>(() => {
  const result: MatrixRow[] = []
  let idx = 0
  for (const group of planSpine.value) {
    const volumeTag = group.volumeNo != null
      ? `卷${cnNumber(group.volumeNo)}`
      : (group.synthetic && group.title !== '未分卷' ? group.title : '')
    for (const spineChapter of group.chapters) {
      const runChapter = spineChapter.runChapter
      const chapterKey = runChapter?.chapterKey ?? spineChapter.planCard?.chapterKey ?? null
      const liveDraft = chapterKey ? (liveDrafts.value[chapterKey] ?? null) : null
      const conflict = Boolean(
        runChapter && (runChapter.status === 'NEEDS_ATTENTION' || (runChapter.pendingContinuityCount ?? 0) > 0),
      )
      result.push({
        rowKey: `${group.key}-${spineChapter.ordinal}-${chapterKey ?? 'plan'}`,
        index: idx,
        ordinal: spineChapter.ordinal,
        title: spineChapter.title,
        volumeTag,
        selectable: spineChapter.selectable,
        spineChapter,
        runChapter,
        planCard: spineChapter.planCard,
        liveDraft,
        conflict,
      })
      idx += 1
    }
  }
  return result
})

function effectiveState(chapter: PlanSpineChapter): PlanChapterState {
  return chapter.operationalState ?? chapter.state
}

function matchesFilter(row: MatrixRow, target: MatrixFilter): boolean {
  if (target === 'all') return true
  const state = effectiveState(row.spineChapter)
  if (target === 'blocked') {
    if (!row.selectable) return false
    return state === 'blocked' || (row.runChapter?.pendingContinuityCount ?? 0) > 0
  }
  return state === target
}

const filteredRows = computed<MatrixRow[]>(() =>
  rows.value.filter((row) => matchesFilter(row, props.filter)),
)

function effectiveStage(row: MatrixRow): string | null {
  return row.liveDraft?.stage ?? row.runChapter?.currentStage ?? null
}

function planBadge(row: MatrixRow): MatrixCellBadge {
  const qualityMode = row.runChapter?.qualityMode ?? row.planCard?.qualityMode ?? null
  const upgraded = qualityMode === 'REFINED' || qualityMode === 'PRECISE'
  if (!upgraded) return { symbol: '✓', text: '章卡已定', tone: 'muted' }
  const chapter = row.runChapter
  if (!chapter || chapter.status === 'PENDING') {
    return { symbol: '○', text: '待规划', tone: 'muted' }
  }
  const stage = effectiveStage(row)
  if (chapter.status === 'RUNNING' && stage === 'PLANNING') {
    return { symbol: '●', text: '精修规划中', tone: 'indigo' }
  }
  if (chapter.status === 'NEEDS_ATTENTION' && (stage === 'PLANNING' || !stage)) {
    return { symbol: '!', text: stage === 'PLANNING' ? '规划中断' : '待处理', tone: 'warning' }
  }
  if (chapter.status === 'CANCELLED' && (stage === 'PLANNING' || !stage)) {
    return { symbol: '×', text: '已取消', tone: 'muted' }
  }
  return { symbol: '✓', text: '精修规划', tone: 'success' }
}

function writingBadge(row: MatrixRow): MatrixCellBadge {
  const chapter = row.runChapter
  if (!chapter) return { symbol: '○', text: '待写', tone: 'muted' }
  if (chapter.status === 'NEEDS_ATTENTION') return { symbol: '!', text: '异常', tone: 'warning' }
  if (chapter.status === 'CANCELLED') return { symbol: '×', text: '已取消', tone: 'muted' }
  if (chapter.status === 'READY' || chapter.status === 'ADOPTED') {
    return { symbol: '✓', text: '完成', tone: 'success' }
  }
  if (chapter.status === 'RUNNING') {
    const stage = effectiveStage(row)
    if (stage === 'PLANNING') return { symbol: '○', text: '待写', tone: 'muted' }
    if (stage === 'CRITIC' || stage === 'POLISHING' || stage === 'CONTINUITY') {
      return { symbol: '✓', text: '完成', tone: 'success' }
    }
    const liveWords = row.liveDraft?.words ?? 0
    return {
      symbol: '●',
      text: liveWords > 0 ? `执笔中 · ${formatNumber(liveWords)} 字` : '执笔中',
      tone: 'indigo',
    }
  }
  return { symbol: '○', text: '待写', tone: 'muted' }
}

function reviewBadge(row: MatrixRow): MatrixCellBadge {
  const chapter = row.runChapter
  if (!chapter) return { symbol: '○', text: '待检', tone: 'muted' }
  if (chapter.status === 'RUNNING' && effectiveStage(row) === 'CRITIC') {
    return { symbol: '●', text: '审校中', tone: 'indigo' }
  }
  if (typeof chapter.highReviewIssueCount === 'number' && chapter.highReviewIssueCount > 0) {
    return { symbol: '!', text: `${chapter.highReviewIssueCount} 条高优`, tone: 'warning' }
  }
  if (chapter.highReviewIssueCount === 0) return { symbol: '✓', text: '通过', tone: 'success' }
  return { symbol: '○', text: '待检', tone: 'muted' }
}

function continuityBadge(row: MatrixRow): MatrixCellBadge {
  const chapter = row.runChapter
  if (!chapter) return { symbol: '○', text: '待检', tone: 'muted' }
  const pendingCount = chapter.pendingContinuityCount ?? 0
  if (pendingCount > 0) return { symbol: '!', text: `${pendingCount} 项阻断`, tone: 'cinnabar' }
  if (chapter.status === 'RUNNING' && effectiveStage(row) === 'CONTINUITY') {
    return { symbol: '●', text: '检查中', tone: 'indigo' }
  }
  if (chapter.status === 'NEEDS_ATTENTION' && !chapter.continuityReady) {
    return { symbol: '!', text: '待处理', tone: 'cinnabar' }
  }
  if (chapter.continuityReady) return { symbol: '✓', text: '通过', tone: 'success' }
  return { symbol: '○', text: '待检', tone: 'muted' }
}

function statusBadge(row: MatrixRow): MatrixCellBadge {
  const state = row.spineChapter.operationalState ?? row.spineChapter.state
  return chapterStateVisual(state)
}

function wordsText(row: MatrixRow): string {
  const target = row.runChapter?.targetWords ?? row.planCard?.targetWords ?? 0
  const liveWords = row.runChapter?.status === 'RUNNING' ? (row.liveDraft?.words ?? 0) : 0
  const actual = liveWords > 0 ? liveWords : (row.runChapter?.actualWords ?? 0)
  return `${formatNumber(actual)} / ${formatNumber(target)}`
}

function canRewrite(row: MatrixRow): boolean {
  const chapter = row.runChapter
  return Boolean(chapter && ['READY', 'ADOPTED', 'NEEDS_ATTENTION'].includes(chapter.status))
}

function canAdopt(row: MatrixRow): boolean {
  return Boolean(row.runChapter && adoptable(row.runChapter))
}

function onRowClick(row: MatrixRow) {
  if (!row.selectable) return
  emit('inspect-chapter', row.ordinal)
}
</script>

<template>
  <section
    class="flex h-full min-h-0 flex-col overflow-hidden rounded-lg border border-mist-line bg-paper-surface"
    aria-label="全景进度表"
    data-run-matrix
  >
    <div v-if="!rows.length" class="flex flex-1 items-center justify-center p-8 text-xs text-ink-tertiary">
      暂无章节进度数据。
    </div>
    <div
      v-else-if="!filteredRows.length"
      class="flex flex-1 flex-col items-center justify-center gap-3 p-8 text-center"
      data-matrix-empty-filter
    >
      <p class="text-body-sm text-ink-secondary">当前筛选下暂无章节。</p>
      <Button
        variant="outline"
        size="sm"
        data-matrix-filter-reset
        @click="emit('reset-filter')"
      >
        重置筛选
      </Button>
    </div>
    <div v-else class="min-h-0 flex-1 overflow-auto">
      <table class="w-full min-w-[680px] border-collapse text-left text-xs">
        <thead class="sticky top-0 z-10 border-b border-mist-line bg-paper-surface text-caption font-semibold text-ink-secondary">
          <tr>
            <th scope="col" class="w-11 px-1.5 py-2 text-center whitespace-nowrap">序号</th>
            <th scope="col" class="min-w-[120px] max-w-[176px] px-2 py-2 whitespace-nowrap">章节</th>
            <th scope="col" class="px-1.5 py-2 whitespace-nowrap">规划</th>
            <th scope="col" class="px-1.5 py-2 whitespace-nowrap">执笔</th>
            <th scope="col" class="px-1.5 py-2 whitespace-nowrap">审校</th>
            <th scope="col" class="px-1.5 py-2 whitespace-nowrap">连续性</th>
            <th scope="col" class="px-1.5 py-2 text-right whitespace-nowrap">字数</th>
            <th scope="col" class="px-1.5 py-2 whitespace-nowrap">状态</th>
            <th scope="col" class="px-2 py-2 text-right whitespace-nowrap">快捷操作</th>
          </tr>
        </thead>
        <tbody class="divide-y divide-mist-line/70">
          <tr
            v-for="(row, idx) in filteredRows"
            :key="row.rowKey"
            class="transition-colors"
            :class="[
              row.conflict ? 'bg-cinnabar-wash/40 hover:bg-cinnabar-wash/60' : 'hover:bg-paper/80',
              row.ordinal === selectedOrdinal && !row.conflict ? 'bg-ink-indigo/[0.03]' : '',
              row.selectable ? 'cursor-pointer' : 'cursor-not-allowed opacity-60',
            ]"
            :tabindex="row.selectable ? 0 : undefined"
            :data-matrix-row="row.ordinal"
            :data-conflict="row.conflict ? 'true' : undefined"
            @click="onRowClick(row)"
            @keydown.enter.self="onRowClick(row)"
          >
            <td class="w-11 px-1.5 py-2 text-center font-mono text-caption tabular-nums text-ink-tertiary">
              {{ idx + 1 }}
            </td>
            <td class="max-w-[176px] px-2 py-2">
              <div class="flex min-w-0 items-center gap-1.5">
                <span class="truncate font-book text-body-sm font-medium text-ink">{{ row.title }}</span>
                <span
                  v-if="row.volumeTag"
                  class="shrink-0 rounded-sm border border-mist-line bg-paper px-1 py-0.5 text-caption text-ink-secondary"
                >
                  {{ row.volumeTag }}
                </span>
              </div>
            </td>
            <td class="px-1.5 py-2" data-cell="plan">
              <span
                class="inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-caption font-medium whitespace-nowrap"
                :class="TONE_BADGE_CLASS[planBadge(row).tone]"
              >
                {{ planBadge(row).symbol }} {{ planBadge(row).text }}
              </span>
            </td>
            <td class="px-1.5 py-2" data-cell="writing">
              <span
                class="inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-caption font-medium whitespace-nowrap"
                :class="TONE_BADGE_CLASS[writingBadge(row).tone]"
              >
                {{ writingBadge(row).symbol }} {{ writingBadge(row).text }}
              </span>
            </td>
            <td class="px-1.5 py-2" data-cell="review">
              <span
                class="inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-caption font-medium whitespace-nowrap"
                :class="TONE_BADGE_CLASS[reviewBadge(row).tone]"
              >
                {{ reviewBadge(row).symbol }} {{ reviewBadge(row).text }}
              </span>
            </td>
            <td class="px-1.5 py-2" data-cell="continuity">
              <span
                class="inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-caption font-medium whitespace-nowrap"
                :class="TONE_BADGE_CLASS[continuityBadge(row).tone]"
              >
                {{ continuityBadge(row).symbol }} {{ continuityBadge(row).text }}
              </span>
            </td>
            <td class="px-1.5 py-2 text-right font-mono text-caption tabular-nums text-ink-secondary whitespace-nowrap" data-cell="words">
              {{ wordsText(row) }}
            </td>
            <td class="px-1.5 py-2" data-cell="status">
              <span
                class="inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-caption font-medium whitespace-nowrap"
                :class="TONE_BADGE_CLASS[statusBadge(row).tone]"
              >
                {{ statusBadge(row).symbol }} {{ statusBadge(row).text }}
              </span>
            </td>
            <td class="px-2 py-2 text-right whitespace-nowrap" data-cell="actions">
              <div
                v-if="row.selectable && (row.conflict || canAdopt(row) || canRewrite(row))"
                class="inline-flex items-center justify-end gap-1.5"
              >
                <Button
                  v-if="row.conflict"
                  variant="outline"
                  size="sm"
                  class="h-7 px-2 text-caption"
                  :data-matrix-conflict="row.ordinal"
                  @click.stop="emit('handle-conflict', row.ordinal)"
                >
                  处理冲突
                </Button>
                <Button
                  v-if="canAdopt(row) && row.runChapter"
                  variant="outline"
                  size="sm"
                  class="h-7 px-2 text-caption"
                  :disabled="runBusy === 'adopting'"
                  :data-matrix-adopt="row.ordinal"
                  @click.stop="emit('adopt-chapter', row.runChapter)"
                >
                  采用
                </Button>
                <Button
                  v-if="canRewrite(row) && row.runChapter"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-caption"
                  :disabled="runBusy === 'retrying'"
                  :data-matrix-rewrite="row.ordinal"
                  @click.stop="emit('rewrite-chapter', row.runChapter)"
                >
                  重写
                </Button>
              </div>
              <span v-else class="text-caption text-ink-tertiary">—</span>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
  </section>
</template>
