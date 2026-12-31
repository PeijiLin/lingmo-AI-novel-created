<script setup lang="ts">
/**
 * 创作工作台横版书稿卡：
 * 双栏排版承载封面、简介、章节/字数统计、整书双编码状态与双段进度条，
 * 并保持 ⋯ 更多操作与直达链接同级（绝不嵌套 <a> 与 <button>）。
 */
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { BookOpen, Download, MoreHorizontal, Pencil, PenLine, ShieldCheck, Trash2 } from 'lucide-vue-next'
import BookCover from '@/components/base/BookCover.vue'
import { DropdownItem, DropdownMenu, Separator } from '@/components/ui'
import { cn } from '@/utils/cn'
import { resolveWorkbenchRunPill } from '@/utils/workbenchRunPill'
import { computeWorkbenchRunProgress } from '@/utils/workbenchRunProgress'
import type { BookWorkbenchSummaryItem } from '@/api/books'
import type { BookInfoVo } from '@/api/types'

const props = withDefaults(
  defineProps<{
    book: BookInfoVo
    workbenchSummary?: BookWorkbenchSummaryItem | null
  }>(),
  {
    workbenchSummary: null,
  },
)

const emit = defineEmits<{
  edit: [book: BookInfoVo]
  delete: [book: BookInfoVo]
  export: [book: BookInfoVo]
  govern: [book: BookInfoVo]
}>()

const metaTags = computed(() => {
  const parts: string[] = []
  if (props.book.workDirection?.trim()) parts.push(props.book.workDirection.trim())
  if (props.book.categoryName?.trim()) parts.push(props.book.categoryName.trim())
  return parts
})

const bookDescText = computed(() => props.book.bookDesc?.trim() ?? '')

const quickWriteLink = computed(() => {
  const chapterId = props.workbenchSummary?.latestChapter?.chapterId
  return chapterId ? `/creator/${props.book.id}?chapter=${chapterId}` : `/creator/${props.book.id}`
})

/** 整书运行语义徽标：统一由 resolveWorkbenchRunPill 解析（符号 + 中文文本双编码） */
const runPill = computed(() => resolveWorkbenchRunPill(props.workbenchSummary?.activeRun))

/** 双段进度条（已生成 / 已采用）：统一由 computeWorkbenchRunProgress 钳位计算 */
const runProgress = computed(() => computeWorkbenchRunProgress(props.workbenchSummary?.activeRun))
</script>

<template>
  <article
    class="group relative flex h-full min-w-0 flex-col justify-between gap-3 rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card transition-shadow duration-200 ease-[var(--ease-paper)] hover:shadow-card-hover"
  >
    <div class="flex min-w-0 items-start gap-3.5">
      <RouterLink
        :to="`/creator/${book.id}`"
        tabindex="-1"
        aria-hidden="true"
        class="shrink-0 overflow-hidden rounded-md border border-mist-line bg-paper"
      >
        <BookCover
          :src="book.picUrl"
          :title="book.bookName"
          compact
          class="aspect-[4/5] w-20 transition-transform duration-300 ease-[var(--ease-paper)] group-hover:scale-[1.02]"
        />
      </RouterLink>

      <div class="flex min-w-0 flex-1 flex-col gap-1.5">
        <div class="flex items-start justify-between gap-2">
          <RouterLink
            :to="`/creator/${book.id}`"
            class="min-w-0 flex-1 rounded-sm focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          >
            <h3
              class="truncate font-book text-body-lg font-semibold leading-snug text-ink transition-colors group-hover:text-ink-indigo"
              :title="book.bookName"
            >
              {{ book.bookName }}
            </h3>
          </RouterLink>

          <DropdownMenu align="end">
            <template #trigger>
              <button
                type="button"
                data-book-card-menu
                class="inline-flex size-7 shrink-0 items-center justify-center rounded-full border border-mist-line bg-paper-surface text-ink-secondary transition-colors duration-150 ease-[var(--ease-paper)] hover:border-ink-indigo/40 hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 data-[state=open]:border-ink-indigo/40 data-[state=open]:text-ink"
                :aria-label="`更多操作 ${book.bookName}`"
                @click.stop
              >
                <MoreHorizontal class="size-4" aria-hidden="true" />
              </button>
            </template>
            <DropdownItem @select="emit('edit', book)">
              <Pencil class="size-3.5 text-ink-secondary" aria-hidden="true" />
              <span>编辑作品</span>
            </DropdownItem>
            <DropdownItem @select="emit('export', book)">
              <Download class="size-3.5 text-ink-secondary" aria-hidden="true" />
              <span>导出全书</span>
            </DropdownItem>
            <DropdownItem @select="emit('govern', book)">
              <ShieldCheck class="size-3.5 text-ink-secondary" aria-hidden="true" />
              <span>成本与治理</span>
            </DropdownItem>
            <Separator class="my-1" />
            <DropdownItem danger @select="emit('delete', book)">
              <Trash2 class="size-3.5" aria-hidden="true" />
              <span>删除作品</span>
            </DropdownItem>
          </DropdownMenu>
        </div>

        <div class="flex flex-wrap items-center gap-1.5 text-caption text-ink-tertiary">
          <span
            v-if="metaTags.length > 0"
            class="truncate"
          >
            {{ metaTags.join(' · ') }}
          </span>
          <span
            v-if="book.bookStatus === 1"
            class="inline-flex shrink-0 items-center rounded-sm border border-success/25 bg-success-wash px-1.5 py-0.5 text-caption font-medium leading-none text-success"
          >
            已完结
          </span>
          <span v-else-if="metaTags.length === 0" class="text-ink-tertiary">
            {{ book.authorName || '个人手稿' }}
          </span>
        </div>

        <p
          v-if="bookDescText"
          class="line-clamp-2 text-caption leading-relaxed text-ink-secondary"
        >
          {{ bookDescText }}
        </p>
      </div>
    </div>

    <!-- 有工作台摘要时渲染完整统计、状态徽标、双段进度与直达链接 -->
    <div
      v-if="workbenchSummary"
      data-book-workbench-footer
      class="mt-auto space-y-2.5 border-t border-mist-line pt-3"
    >
      <div class="flex flex-wrap items-center justify-between gap-2">
        <p class="text-caption tabular-nums text-ink-secondary">
          共 {{ workbenchSummary.chapterCount }} 章 · {{ workbenchSummary.totalWordCount.toLocaleString('en-US') }} 字
        </p>
        <RouterLink
          v-if="runPill"
          :to="`/creation/${book.id}`"
          data-book-run-pill
          :class="cn(
            'inline-flex max-w-full items-center gap-1 rounded-sm border px-1.5 py-0.5 text-caption font-medium leading-tight tabular-nums transition-opacity hover:opacity-85 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
            runPill.cls,
          )"
        >
          <span aria-hidden="true">{{ runPill.symbol }}</span>{{ ' ' }}<span class="truncate">{{ runPill.label }}</span>
        </RouterLink>
      </div>

      <div v-if="runProgress" data-book-run-progress class="space-y-1">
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

      <div class="flex items-center gap-2">
        <RouterLink
          :to="quickWriteLink"
          data-book-quick-write
          class="inline-flex flex-1 items-center justify-center gap-1.5 rounded-sm border border-mist-line bg-paper-surface px-2.5 py-1.5 text-caption font-medium text-ink transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        >
          <PenLine class="size-3.5 shrink-0" aria-hidden="true" />
          <span>写作</span>
        </RouterLink>
        <RouterLink
          :to="`/creation/${book.id}`"
          data-book-quick-wholebook
          class="inline-flex flex-1 items-center justify-center gap-1.5 rounded-sm border border-mist-line bg-paper-surface px-2.5 py-1.5 text-caption font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        >
          <BookOpen class="size-3.5 shrink-0" aria-hidden="true" />
          <span>整书驾驶舱</span>
        </RouterLink>
      </div>
    </div>

    <!-- 摘要服务降级时仍保留直达写作与整书驾驶舱，不伪造章节/字数统计 -->
    <div v-else class="mt-auto flex items-center gap-2 border-t border-mist-line pt-3">
      <RouterLink
        :to="quickWriteLink"
        data-book-quick-write
        class="inline-flex flex-1 items-center justify-center gap-1.5 rounded-sm border border-mist-line bg-paper-surface px-2.5 py-1.5 text-caption font-medium text-ink transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
      >
        <PenLine class="size-3.5 shrink-0" aria-hidden="true" />
        <span>写作</span>
      </RouterLink>
      <RouterLink
        :to="`/creation/${book.id}`"
        data-book-quick-wholebook
        class="inline-flex flex-1 items-center justify-center gap-1.5 rounded-sm border border-mist-line bg-paper-surface px-2.5 py-1.5 text-caption font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
      >
        <BookOpen class="size-3.5 shrink-0" aria-hidden="true" />
        <span>整书驾驶舱</span>
      </RouterLink>
    </div>
  </article>
</template>
