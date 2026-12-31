<script setup lang="ts">
/**
 * 创作工作台顶部微点阵案头舞台：
 * 全宽展示最近编辑手稿（封面、简介、最新章节、双编码运行徽标与双段进度条），
 * 并在其他书稿存在卡点/待处理/待确认/待采用章节时于底部给出跨书提示条。
 */
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { AlertCircle, BookOpen, CheckCircle2, PenLine } from 'lucide-vue-next'
import BookCover from '@/components/base/BookCover.vue'
import { buttonVariants } from '@/components/ui'
import { cn } from '@/utils/cn'
import { formatDateTime } from '@/utils/datetime'
import { resolveWorkbenchRunPill } from '@/utils/workbenchRunPill'
import { computeWorkbenchRunProgress } from '@/utils/workbenchRunProgress'
import type { BookWorkbenchSummaryItem } from '@/api/books'
import type { BookInfoVo } from '@/api/types'

export interface WorkbenchPendingBook {
  book: BookInfoVo
  summary: BookWorkbenchSummaryItem
}

const props = withDefaults(
  defineProps<{
    book: BookInfoVo
    summary?: BookWorkbenchSummaryItem | null
    pendingBooks?: ReadonlyArray<WorkbenchPendingBook>
  }>(),
  {
    summary: null,
    pendingBooks: () => [],
  },
)

const latestChapter = computed(() => props.summary?.latestChapter ?? null)

const latestUpdatedText = computed(() =>
  formatDateTime(latestChapter.value?.updatedTime ?? props.book.lastChapterUpdateTime),
)

const bookDescText = computed(() => props.book.bookDesc?.trim() ?? '')

const chapterSummaryText = computed(() => {
  const count = props.summary?.chapterCount ?? 0
  if (!latestChapter.value) {
    return `尚未落笔 · 共 ${count} 章`
  }
  const title = latestChapter.value.title || '未命名章节'
  const words = latestChapter.value.wordCount.toLocaleString('en-US')
  return `第 ${latestChapter.value.number} 章 · ${title} · ${words} 字`
})

const continueWriteLink = computed(() => {
  const chapterId = latestChapter.value?.chapterId
  return chapterId ? `/creator/${props.book.id}?chapter=${chapterId}` : `/creator/${props.book.id}`
})

/** 整书运行语义徽标：统一由 resolveWorkbenchRunPill 解析（符号 + 中文文本双编码） */
const runPill = computed(() => resolveWorkbenchRunPill(props.summary?.activeRun))

/** 双段进度条（已生成 / 已采用）：统一由 computeWorkbenchRunProgress 钳位计算 */
const runProgress = computed(() => computeWorkbenchRunProgress(props.summary?.activeRun))

function isWarningPendingRun(run: BookWorkbenchSummaryItem['activeRun']): boolean {
  if (!run) return false
  return (
    run.blockedChapters > 0 ||
    run.status === 'NEEDS_ATTENTION' ||
    run.status === 'WAITING_CONFIRMATION'
  )
}

/** 跨书待处理项：附带解析后的双编码徽标与警告级别，避免与单卡/焦点卡语义色错位 */
const pendingItems = computed(() =>
  props.pendingBooks.flatMap((entry) => {
    const pill = resolveWorkbenchRunPill(entry.summary.activeRun)
    if (!pill || entry.book.id == null) return []
    return [{ book: entry.book, pill, isWarning: isWarningPendingRun(entry.summary.activeRun) }]
  }),
)

const hasWarningPending = computed(() => pendingItems.value.some((item) => item.isWarning))
</script>

<template>
  <section
    aria-label="继续上次创作"
    class="stage-dotted-grid rounded-xl border border-mist-line p-4 shadow-card sm:p-5"
  >
    <div
      data-workbench-continue
      class="flex min-w-0 flex-col gap-4 rounded-lg border border-mist-line bg-paper-surface p-5 shadow-card"
    >
      <div class="flex min-w-0 items-start gap-4 sm:gap-5">
        <BookCover
          :src="book.picUrl"
          :title="book.bookName"
          class="aspect-[4/5] w-24 shrink-0 overflow-hidden rounded-md border border-mist-line sm:w-28"
        />

        <div class="min-w-0 flex-1 space-y-2">
          <div class="flex flex-wrap items-center gap-x-2.5 gap-y-1">
            <p class="text-caption font-medium text-ink-tertiary">继续上次创作</p>
            <span
              v-if="latestUpdatedText"
              class="text-caption tabular-nums text-ink-tertiary"
            >
              更新于 {{ latestUpdatedText }}
            </span>
          </div>

          <h2
            class="truncate font-book text-h2 font-semibold leading-snug text-ink"
            :title="book.bookName"
          >
            {{ book.bookName }}
          </h2>

          <p
            v-if="bookDescText"
            class="line-clamp-2 text-body-sm leading-relaxed text-ink-secondary"
          >
            {{ bookDescText }}
          </p>

          <p class="text-body-sm tabular-nums text-ink-secondary">
            {{ chapterSummaryText }}
            <span v-if="latestChapter && summary" class="text-ink-tertiary">
              · 共 {{ summary.chapterCount }} 章
            </span>
          </p>

          <div v-if="runPill || runProgress" class="flex flex-col items-start gap-2 pt-0.5">
            <RouterLink
              v-if="runPill"
              :to="`/creation/${book.id}`"
              data-workbench-run-pill
              :class="cn(
                'inline-flex max-w-full items-center gap-1 rounded-sm border px-1.5 py-0.5 text-caption font-medium leading-tight tabular-nums transition-opacity hover:opacity-85 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
                runPill.cls,
              )"
            >
              <span aria-hidden="true">{{ runPill.symbol }}</span>{{ ' ' }}<span class="truncate">{{ runPill.label }}</span>
            </RouterLink>

            <div v-if="runProgress" data-hero-run-progress class="w-full max-w-sm space-y-1">
              <div
                class="relative h-1.5 w-full overflow-hidden rounded-full bg-mist-line/60"
                role="progressbar"
                :aria-valuenow="runProgress.adoptedPercent"
                aria-valuemin="0"
                aria-valuemax="100"
                :aria-label="runProgress.label"
              >
                <span
                  data-progress-completed
                  class="absolute inset-y-0 left-0 rounded-full bg-ink-indigo/30 transition-[width] duration-300"
                  :style="{ width: `${runProgress.completedPercent}%` }"
                />
                <span
                  data-progress-adopted
                  class="absolute inset-y-0 left-0 rounded-full bg-success transition-[width] duration-300"
                  :style="{ width: `${runProgress.adoptedPercent}%` }"
                />
              </div>
              <p class="text-caption tabular-nums text-ink-tertiary">
                {{ runProgress.label }}
              </p>
            </div>
          </div>
        </div>
      </div>

      <div class="flex flex-wrap items-center gap-2 border-t border-mist-line pt-3.5">
        <RouterLink
          :to="continueWriteLink"
          data-continue-write
          :class="cn(buttonVariants({ variant: 'default', size: 'sm' }))"
        >
          <PenLine class="size-3.5" aria-hidden="true" />
          <span>继续执笔</span>
        </RouterLink>
        <RouterLink
          :to="`/creation/${book.id}`"
          data-continue-wholebook
          :class="cn(buttonVariants({ variant: 'outline', size: 'sm' }))"
        >
          <BookOpen class="size-3.5" aria-hidden="true" />
          <span>进入整书驾驶舱</span>
        </RouterLink>
        <span
          v-if="summary"
          class="ml-auto text-caption tabular-nums text-ink-tertiary"
        >
          累计 {{ summary.totalWordCount.toLocaleString('en-US') }} 字
        </span>
      </div>
    </div>

    <!-- 跨书待处理提示条：严格复用 resolveWorkbenchRunPill 语义色，仅存在阻塞/待确认时呈警告色 -->
    <div
      v-if="pendingItems.length > 0"
      data-workbench-pending-strip
      :class="cn(
        'mt-3 flex flex-wrap items-center gap-2 rounded-lg border px-3.5 py-2.5 text-caption',
        hasWarningPending
          ? 'border-warning/25 bg-warning-wash/80'
          : 'border-success/25 bg-success-wash/75',
      )"
    >
      <span
        :class="cn(
          'inline-flex items-center gap-1.5 font-medium',
          hasWarningPending ? 'text-warning' : 'text-success',
        )"
      >
        <AlertCircle v-if="hasWarningPending" class="size-3.5 shrink-0" aria-hidden="true" />
        <CheckCircle2 v-else class="size-3.5 shrink-0" aria-hidden="true" />
        <span>其他书稿待处理</span>
      </span>
      <RouterLink
        v-for="item in pendingItems"
        :key="item.book.id"
        :to="`/creation/${item.book.id}`"
        class="inline-flex max-w-full items-center gap-1.5 rounded-sm border border-mist-line bg-paper-surface/95 px-2 py-0.5 font-medium text-ink transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
      >
        <span class="max-w-[10rem] truncate">{{ item.book.bookName }}</span>
        <span
          data-pending-pill
          :class="cn(
            'inline-flex shrink-0 items-center gap-1 rounded-sm border px-1.5 py-0.5 text-caption font-medium leading-tight tabular-nums',
            item.pill.cls,
          )"
        >
          <span aria-hidden="true">{{ item.pill.symbol }}</span>{{ ' ' }}{{ item.pill.label }}
        </span>
      </RouterLink>
    </div>
  </section>
</template>
