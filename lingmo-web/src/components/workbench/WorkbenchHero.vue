<script setup lang="ts">
/**
 * 创作工作台顶部双栏焦点卡：
 * 左栏「继续上次创作」直达最新草稿与整书工作室；右栏「AI 整书创作」突出整书规划能力入口。
 */
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { BookOpen, Layers, PenLine, ShieldCheck, Sparkles } from 'lucide-vue-next'
import BookCover from '@/components/base/BookCover.vue'
import { Button, buttonVariants } from '@/components/ui'
import { cn } from '@/utils/cn'
import type { BookWorkbenchSummaryItem } from '@/api/books'
import type { BookInfoVo } from '@/api/types'

const props = withDefaults(
  defineProps<{
    book: BookInfoVo
    summary?: BookWorkbenchSummaryItem | null
  }>(),
  {
    summary: null,
  },
)

const emit = defineEmits<{
  'open-whole-create': []
}>()

const latestChapter = computed(() => props.summary?.latestChapter ?? null)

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

/** 整书运行语义徽标：与 BookScrollCard 口径一致，符号 + 中文文本双编码 */
const runPill = computed(() => {
  const run = props.summary?.activeRun
  if (!run) return null
  if (run.blockedChapters > 0) {
    return {
      symbol: '!',
      label: `${run.blockedChapters} 处卡点`,
      cls: 'bg-warning-wash text-warning border-warning/25',
    }
  }
  if (run.status === 'READY' && run.completedChapters > run.adoptedChapters) {
    return {
      symbol: '✓',
      label: `待采用 ${run.completedChapters - run.adoptedChapters} 章`,
      cls: 'bg-success-wash text-success border-success/25',
    }
  }
  if (run.status === 'WAITING_CONFIRMATION') {
    return {
      symbol: '●',
      label: '待确认',
      cls: 'bg-warning-wash text-warning border-warning/25',
    }
  }
  if (run.status === 'PAUSED' || run.status === 'PAUSING') {
    return {
      symbol: '❚❚',
      label: `已暂停 ${run.completedChapters}/${run.totalChapters}`,
      cls: 'bg-paper text-ink-indigo border-mist-line',
    }
  }
  return {
    symbol: '●',
    label: `整书 ${run.completedChapters}/${run.totalChapters}`,
    cls: 'bg-ink-indigo/10 text-ink-indigo border-ink-indigo/20',
  }
})

const WHOLE_BOOK_BADGES = [
  { label: '分卷规划', icon: Layers },
  { label: '流式执笔', icon: Sparkles },
  { label: '冲突可控', icon: ShieldCheck },
]
</script>

<template>
  <section
    aria-label="创作焦点与整书入口"
    class="grid gap-4 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]"
  >
    <!-- 左栏：继续上次创作 -->
    <div
      data-workbench-continue
      class="flex min-w-0 flex-col justify-between gap-4 rounded-lg border border-mist-line bg-paper-surface p-5 shadow-card"
    >
      <div class="flex min-w-0 items-start gap-4">
        <BookCover
          :src="book.picUrl"
          :title="book.bookName"
          class="aspect-[4/5] w-16 shrink-0 overflow-hidden rounded-md border border-mist-line"
        />
        <div class="min-w-0 flex-1 space-y-1.5">
          <p class="text-caption font-medium text-ink-tertiary">继续上次创作</p>
          <h2 class="truncate font-book text-title font-semibold leading-snug text-ink" :title="book.bookName">
            {{ book.bookName }}
          </h2>
          <p class="text-body-sm tabular-nums text-ink-secondary">
            {{ chapterSummaryText }}
            <span v-if="latestChapter && summary" class="text-ink-tertiary">
              · 共 {{ summary.chapterCount }} 章
            </span>
          </p>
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
          <span>整书工作室</span>
        </RouterLink>
      </div>
    </div>

    <!-- 右栏：AI 整书创作 -->
    <div
      class="flex min-w-0 flex-col justify-between gap-4 rounded-lg border border-ink-indigo/20 bg-ink-indigo/5 p-5 shadow-card"
    >
      <div class="space-y-3">
        <div class="flex items-start gap-3">
          <span
            class="flex size-10 shrink-0 items-center justify-center rounded-md bg-ink-indigo/10 text-ink-indigo"
            data-whole-book-entry-icon
          >
            <BookOpen class="size-5" aria-hidden="true" />
          </span>
          <div class="min-w-0 flex-1">
            <p class="font-book text-body-lg font-semibold leading-snug text-ink" data-whole-book-entry-title>
              AI 整书创作
            </p>
            <p class="mt-1 text-caption leading-relaxed text-ink-secondary" data-whole-book-entry-desc>
              填书名与简介，AI 生成章节规划并连续写完整本书；默认 12 章中篇，可全程介入审阅。
            </p>
          </div>
        </div>

        <ul class="flex flex-wrap items-center gap-2" aria-label="整书创作核心能力">
          <li
            v-for="badge in WHOLE_BOOK_BADGES"
            :key="badge.label"
            class="inline-flex items-center gap-1 rounded-sm border border-ink-indigo/15 bg-paper-surface/80 px-2 py-0.5 text-caption font-medium text-ink-secondary"
          >
            <component :is="badge.icon" class="size-3 shrink-0 text-ink-indigo" aria-hidden="true" />
            <span>{{ badge.label }}</span>
          </li>
        </ul>
      </div>

      <div>
        <Button
          variant="outline"
          size="sm"
          data-whole-book-entry
          @click="emit('open-whole-create')"
        >
          用 AI 规划整书
        </Button>
      </div>
    </div>
  </section>
</template>
