<script setup lang="ts">
/**
 * 章节创作台右栏 · 过程页签：本次运行当前阶段 + 本章相关过程事件时间线。
 * 活动流按章过滤（无章节归属的全局事件保留），只读。
 */
import { computed } from 'vue'
import type { RunActivity, RunActivityEvent } from '@/api/wholeBook'

const props = defineProps<{
  activity?: RunActivity | null
  loading?: boolean
  error?: string | null
  chapterKey?: string
  chapterOrdinal?: number
}>()

const emit = defineEmits<{ refresh: [] }>()

const events = computed<RunActivityEvent[]>(() => {
  const all = props.activity?.events ?? []
  return all.filter((event) => {
    if (event.chapterKey) return event.chapterKey === props.chapterKey
    if (event.chapterOrdinal != null) return event.chapterOrdinal === props.chapterOrdinal
    return true
  })
})

const current = computed(() => props.activity?.current ?? null)

const KIND_LABEL: Record<string, string> = {
  STAGE: '阶段',
  TOOL: '工具',
  DECISION: '决策',
  SETTLEMENT: '结算',
  CANON: '正典',
}
const KIND_CLASS: Record<string, string> = {
  STAGE: 'border-ink-indigo/30 bg-ink-indigo/5 text-ink-indigo',
  TOOL: 'border-mist-line bg-paper text-ink-secondary',
  DECISION: 'border-cinnabar-line bg-cinnabar-wash text-cinnabar',
  SETTLEMENT: 'border-success/30 bg-success-wash text-success',
  CANON: 'border-warning/30 bg-warning-wash text-warning',
}

function timeLabel(at?: string | null): string {
  if (!at) return ''
  const date = new Date(at)
  if (Number.isNaN(date.getTime())) return ''
  return date.toLocaleTimeString('zh-CN', { hour: '2-digit', minute: '2-digit' })
}
</script>

<template>
  <div class="flex h-full min-h-0 flex-col" data-studio-process-pane>
    <header class="flex shrink-0 items-center gap-2 border-b border-mist-line px-4 py-3">
      <h2 class="font-book text-sm font-semibold text-ink">本章过程</h2>
      <button
        type="button"
        class="ml-auto rounded border border-mist-line px-2 py-0.5 text-caption text-ink-secondary transition-colors hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:opacity-50"
        :disabled="loading"
        data-process-refresh
        @click="emit('refresh')"
      >
        {{ loading ? '刷新中…' : '刷新' }}
      </button>
    </header>

    <div class="min-h-0 flex-1 overflow-y-auto p-4">
      <p v-if="error" role="alert" class="mb-3 rounded border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-caption text-cinnabar">
        {{ error }}
      </p>

      <section v-if="current" class="rounded-lg border border-mist-line bg-paper-surface p-3" data-process-current>
        <p class="text-caption font-semibold text-ink">
          {{ current.chapterOrdinal ? `第 ${current.chapterOrdinal} 章 · ` : '' }}{{ current.stage || current.runStatus }}
        </p>
        <p class="mt-1 text-caption leading-5 text-ink-tertiary">
          {{ current.node || current.waitingReason || '等待下一步' }}
          <template v-if="current.round"> · 第 {{ current.round }} 轮</template>
        </p>
      </section>

      <ol v-if="events.length" class="relative mt-3 space-y-2 border-l border-mist-line pl-3" aria-label="过程时间线">
        <li v-for="event in events" :key="event.id" class="relative" :data-process-event="event.id">
          <span class="absolute -left-[17px] top-1.5 size-2 rounded-full bg-mist" aria-hidden="true" />
          <div class="flex flex-wrap items-center gap-1.5">
            <span class="text-caption tabular-nums text-ink-tertiary">{{ timeLabel(event.at) }}</span>
            <span
              class="rounded-full border px-1.5 py-0.5 text-caption"
              :class="KIND_CLASS[event.kind] || 'border-mist-line bg-paper text-ink-secondary'"
            >
              {{ KIND_LABEL[event.kind] || event.kind }}
            </span>
          </div>
          <p class="mt-0.5 text-xs leading-5 text-ink">{{ event.label }}</p>
          <p v-if="event.detail" class="text-caption leading-5 text-ink-tertiary">{{ event.detail }}</p>
        </li>
      </ol>
      <p v-else class="mt-3 rounded-md border border-dashed border-mist-line px-3 py-4 text-center text-caption text-ink-tertiary" data-process-empty>
        {{ loading ? '正在加载过程…' : '本章暂无过程记录' }}
      </p>
    </div>
  </div>
</template>
