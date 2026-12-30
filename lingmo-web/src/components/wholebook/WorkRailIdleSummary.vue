<script setup lang="ts">
/**
 * 整书工作台右栏 · 空闲态势摘要（无待办决策卡且无 B1/B2/C 冲突时替代空占位）：
 * - 运行脉搏卡：任务状态、三态 SSE 连接胶囊（实时流已连接 / 重连中… / 轮询同步）、当前选中章标题与双通道状态；
 * - 2×2 快捷操作：扫描待裁定、重写本章、设定集、导演决策；
 * - 最新 3 条导演决策预览（第 N 拍 + 动作 + 原因，剥离 [wiki:...] 标记），附「查看全部」直达导演抽屉；
 * - 快捷重写指令条：仅在 READY / ADOPTED / NEEDS_ATTENTION 下可输入提交，统一走 store.openRewrite(chapter, reason)
 *   预填打开重写确认弹窗，绝不调用 postDialogueMessage（避免非 WAITING_CONFIRMATION 态触发 HTTP 409）。
 */
import { computed, ref } from 'vue'
import { BookOpen, Compass, PenLine, RefreshCw, ScanSearch, Wifi, WifiOff } from 'lucide-vue-next'
import { Badge, Button, Input } from '@/components/ui'
import { RUN_STATUS_LABEL, useWholeBook } from '@/composables/useWholeBookStore'
import {
  chapterStateFromStatus,
  chapterStateVisual,
  type PlanChapterTone,
} from '@/utils/planProgress'
import { injectStudioShell } from './studioShell'

const emit = defineEmits<{
  'open-bible': []
  'open-director': []
}>()

const WIKI_MARKER_RE = /\[wiki:[^\]\r\n]+\]/g
const REWRITABLE_STATUSES = new Set(['READY', 'ADOPTED', 'NEEDS_ATTENTION'])

const ACTION_LABEL: Record<string, string> = {
  REFINE_CHAPTER: '细化章卡',
  GENERATE_NEXT: '生成下一章',
  REWRITE_CHAPTER: '定向重写',
  REVIEW_RANGE: '范围检查',
  PROPOSE_PLAN_CHANGE: '规划变更',
  ASK_AUTHOR: '请求作者',
  FINISH: '完成',
  UNKNOWN: '未知动作',
}

const TONE_BADGE_CLASS: Record<PlanChapterTone, string> = {
  cinnabar: 'border border-cinnabar-line bg-cinnabar-wash text-cinnabar',
  success: 'border border-success/30 bg-success-wash text-success',
  indigo: 'border border-ink-indigo/25 bg-ink-indigo/10 text-ink-indigo',
  warning: 'border border-warning/30 bg-warning-wash text-warning',
  muted: 'border border-mist-line bg-paper-surface text-ink-tertiary',
}

function stripWiki(text: string): string {
  return text.replace(WIKI_MARKER_RE, '')
}

const store = useWholeBook()
const shell = injectStudioShell()
const { run, planSpine, selectedOrdinal, scanning, streamState, decisions } = store

const rewriteDraft = ref('')
const submittingRewrite = ref(false)

const runStatusLabel = computed(() => {
  const status = run.value?.run.status
  if (!status) return '未启动'
  return RUN_STATUS_LABEL[status] ?? status
})

const streamPill = computed(() => {
  if (streamState.value === 'connected') {
    return {
      key: 'connected',
      label: '实时流已连接',
      icon: Wifi,
      spinning: false,
      className: 'border-success/30 bg-success-wash text-success',
    }
  }
  if (streamState.value === 'reconnecting') {
    return {
      key: 'reconnecting',
      label: '重连中…',
      icon: RefreshCw,
      spinning: true,
      className: 'border-warning/35 bg-warning-wash text-warning',
    }
  }
  return {
    key: 'polling',
    label: '轮询同步',
    icon: WifiOff,
    spinning: false,
    className: 'border-mist-line bg-paper-surface text-ink-secondary',
  }
})

const currentChapter = computed(() => {
  const ordinal = selectedOrdinal.value
  if (ordinal == null) return null
  return (run.value?.chapters ?? []).find((chapter) => chapter.ordinal === ordinal) ?? null
})

const currentChapterMeta = computed(() => {
  const chapter = currentChapter.value
  if (!chapter) return null
  let rawTitle = `第 ${chapter.ordinal} 章`
  for (const group of planSpine.value) {
    const hit = group.chapters.find((item) => item.ordinal === chapter.ordinal)
    if (hit?.title) {
      rawTitle = hit.title
      break
    }
  }
  const visual = chapterStateVisual(chapterStateFromStatus(chapter.status))
  return {
    ordinal: chapter.ordinal,
    title: stripWiki(rawTitle).trim() || `第 ${chapter.ordinal} 章`,
    symbol: visual.symbol,
    statusText: visual.text,
    pillClass: TONE_BADGE_CLASS[visual.tone],
  }
})

const canRewrite = computed(() =>
  Boolean(currentChapter.value && REWRITABLE_STATUSES.has(currentChapter.value.status)),
)

const canSubmitRewrite = computed(() => canRewrite.value && rewriteDraft.value.trim().length > 0)

const recentDecisions = computed(() =>
  Array.isArray(decisions.value) ? decisions.value.slice(0, 3) : [],
)

function openQuickRewrite() {
  if (!canRewrite.value || !currentChapter.value) return
  void store.openRewrite(currentChapter.value)
}

async function submitQuickRewrite() {
  if (submittingRewrite.value || !canSubmitRewrite.value || !currentChapter.value) return
  const targetChapter = currentChapter.value
  const reason = rewriteDraft.value.trim()
  submittingRewrite.value = true
  try {
    await store.openRewrite(targetChapter, reason)
    if (store.rewrite.chapterKey === targetChapter.chapterKey) {
      rewriteDraft.value = ''
    }
  } finally {
    submittingRewrite.value = false
  }
}

function handleOpenBible() {
  shell?.openBible()
  emit('open-bible')
}

function handleOpenDirector() {
  shell?.openDirector()
  emit('open-director')
}
</script>

<template>
  <div class="space-y-3" data-todo-empty>
    <!-- 1. 运行脉搏卡 -->
    <section
      class="space-y-2.5 rounded-lg border border-mist-line bg-paper p-3"
      aria-label="运行脉搏"
      data-idle-pulse
    >
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div class="flex items-center gap-1.5">
          <span class="text-caption font-medium text-ink-secondary">运行态势</span>
          <Badge variant="outline" size="sm" data-idle-run-status>{{ runStatusLabel }}</Badge>
        </div>
        <span
          class="inline-flex shrink-0 items-center gap-1 rounded-full border px-2 py-0.5 text-caption font-medium whitespace-nowrap"
          :class="streamPill.className"
          :data-idle-stream="streamPill.key"
        >
          <component
            :is="streamPill.icon"
            class="size-3 shrink-0"
            :class="streamPill.spinning ? 'motion-safe:animate-spin' : ''"
            aria-hidden="true"
          />
          {{ streamPill.label }}
        </span>
      </div>

      <div
        v-if="currentChapterMeta"
        class="flex items-center justify-between gap-2 rounded-md border border-mist-line/80 bg-paper-surface px-2.5 py-2"
        data-idle-chapter
      >
        <div class="min-w-0">
          <p class="text-caption tabular-nums text-ink-tertiary">第 {{ currentChapterMeta.ordinal }} 章</p>
          <p class="truncate text-xs font-medium text-ink">{{ currentChapterMeta.title }}</p>
        </div>
        <span
          class="inline-flex shrink-0 items-center gap-1 rounded-full px-2 py-0.5 text-caption font-medium whitespace-nowrap"
          :class="currentChapterMeta.pillClass"
        >
          <span aria-hidden="true">{{ currentChapterMeta.symbol }}</span>{{ ' ' }}<span>{{ currentChapterMeta.statusText }}</span>
        </span>
      </div>
      <p v-else class="text-caption text-ink-tertiary">暂未选中章节</p>
    </section>

    <!-- 2. 2×2 快捷操作 -->
    <section aria-label="快捷操作" class="grid grid-cols-2 gap-2" data-idle-actions>
      <Button
        variant="outline"
        size="sm"
        class="w-full justify-start"
        :loading="scanning"
        data-scan-issues
        @click="store.scanIssues()"
      >
        <ScanSearch v-if="!scanning" class="size-3.5 shrink-0" aria-hidden="true" />
        扫描待裁定
      </Button>
      <Button
        variant="outline"
        size="sm"
        class="w-full justify-start"
        :disabled="!canRewrite"
        data-idle-rewrite
        @click="openQuickRewrite"
      >
        <PenLine class="size-3.5 shrink-0" aria-hidden="true" />
        重写本章
      </Button>
      <Button
        variant="outline"
        size="sm"
        class="w-full justify-start"
        data-idle-bible
        @click="handleOpenBible"
      >
        <BookOpen class="size-3.5 shrink-0" aria-hidden="true" />
        设定集
      </Button>
      <Button
        variant="outline"
        size="sm"
        class="w-full justify-start"
        data-idle-director
        @click="handleOpenDirector"
      >
        <Compass class="size-3.5 shrink-0" aria-hidden="true" />
        导演决策
      </Button>
    </section>

    <!-- 3. 最新 3 条导演决策 -->
    <section
      class="space-y-2 rounded-lg border border-mist-line bg-paper p-3"
      aria-label="最新导演决策"
      data-idle-decisions
    >
      <header class="flex items-center justify-between gap-2">
        <h4 class="text-xs font-semibold text-ink">最新导演决策</h4>
        <button
          type="button"
          class="rounded-sm px-1 py-0.5 text-caption font-medium text-ink-indigo transition-colors hover:bg-paper-surface hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          data-idle-all-decisions
          @click="handleOpenDirector"
        >
          查看全部
        </button>
      </header>

      <ol v-if="recentDecisions.length" class="space-y-1.5">
        <li
          v-for="decision in recentDecisions"
          :key="decision.id"
          class="space-y-1 rounded-md border border-mist-line/80 bg-paper-surface px-2.5 py-2"
        >
          <div class="flex flex-wrap items-center gap-1.5">
            <span class="font-book text-caption font-semibold tabular-nums text-cinnabar">
              第 {{ decision.round }} 拍
            </span>
            <Badge variant="outline" size="sm">{{ ACTION_LABEL[decision.action] ?? decision.action }}</Badge>
          </div>
          <p class="line-clamp-2 text-caption leading-5 text-ink-secondary">
            {{ stripWiki(decision.reason) }}
          </p>
        </li>
      </ol>
      <p v-else class="text-caption leading-5 text-ink-tertiary">暂无导演决策记录</p>
    </section>

    <!-- 4. 快捷重写指令条（仅可重写章启用；零 409，不走 postDialogueMessage） -->
    <section
      class="space-y-2 rounded-lg border border-mist-line bg-paper p-3"
      aria-label="快捷重写指令"
      data-idle-rewrite-bar
    >
      <template v-if="canRewrite">
        <div class="flex items-center justify-between gap-2">
          <h4 class="text-xs font-semibold text-ink">
            {{ currentChapterMeta ? `第 ${currentChapterMeta.ordinal} 章 · 快捷重写意见` : '快捷重写意见' }}
          </h4>
          <span class="text-caption text-ink-tertiary">打开确认弹窗</span>
        </div>
        <form class="flex items-center gap-2" @submit.prevent="submitQuickRewrite">
          <Input
            v-model="rewriteDraft"
            :placeholder="currentChapterMeta ? `输入第 ${currentChapterMeta.ordinal} 章重写意见，如：节奏放慢一些` : '输入意见，如：节奏放慢一些'"
            :aria-label="currentChapterMeta ? `第 ${currentChapterMeta.ordinal} 章快捷重写意见` : '快捷重写意见'"
            data-idle-rewrite-input
          />
          <Button
            type="submit"
            variant="default"
            size="sm"
            class="shrink-0"
            :loading="submittingRewrite"
            :disabled="!canSubmitRewrite || submittingRewrite"
            data-idle-rewrite-submit
          >
            重写
          </Button>
        </form>
      </template>
      <p v-else class="text-caption leading-5 text-ink-tertiary" data-idle-readonly-hint>
        导演需要裁定时此处会自动弹出决策卡与对话输入
      </p>
    </section>
  </div>
</template>
