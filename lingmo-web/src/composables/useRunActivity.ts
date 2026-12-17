/**
 * 整书任务活动流（从 WholeBookRunPanel 抽出）：
 * 活动轮询、进度汇总、当前进度说明与事件筛选。
 */
import { computed, onBeforeUnmount, ref, watch, type ComputedRef } from 'vue'
import {
  getRunActivity,
  type BookRunChapter,
  type BookRunDetail,
  type RunActivity,
  type RunActivityEvent,
} from '@/api/wholeBook'
import { RUN_STATUS_LABEL, RUN_WAITING_LABEL, stageLabel } from '@/components/creation/runShared'

const ACTIVITY_STATUSES = new Set(['QUEUED', 'RUNNING', 'WAITING_CONFIRMATION', 'PAUSING', 'NEEDS_ATTENTION'])

export function useRunActivity(bookId: number, detail: ComputedRef<BookRunDetail | null>) {
  const activity = ref<RunActivity | null>(null)
  const activityLoading = ref(false)
  const activityError = ref(false)
  const activityTab = ref<'all' | 'chapter' | 'tools' | 'canon'>('all')
  const activityChapter = ref<number | null>(null)
  let activityTimer: ReturnType<typeof setInterval> | null = null

  async function loadActivity() {
    const runId = detail.value?.run.id
    if (!runId) {
      activity.value = null
      return
    }
    activityLoading.value = true
    try {
      activity.value = await getRunActivity(bookId, runId, { limit: 80 })
      activityError.value = false
    } catch {
      // 过程信息失败不影响任务主面板：保留上次成功结果，页面给一行提示
      activityError.value = true
    } finally {
      activityLoading.value = false
    }
  }

  function syncActivityPolling() {
    const active = !!detail.value && ACTIVITY_STATUSES.has(detail.value.run.status)
    if (active && activityTimer === null) {
      activityTimer = setInterval(() => {
        void loadActivity()
      }, 3000)
    } else if (!active && activityTimer !== null) {
      clearInterval(activityTimer)
      activityTimer = null
    }
  }

  watch(
    () => detail.value?.run.id,
    async (id) => {
      activity.value = null
      activityChapter.value = null
      activityTab.value = 'all'
      if (id) await loadActivity()
      syncActivityPolling()
    },
    { immediate: true },
  )

  watch(
    () => detail.value?.run.status,
    () => {
      void loadActivity()
      syncActivityPolling()
    },
  )

  onBeforeUnmount(() => {
    if (activityTimer !== null) {
      clearInterval(activityTimer)
      activityTimer = null
    }
  })

  const progress = computed(() => {
    const fromActivity = activity.value?.progress
    if (fromActivity) return fromActivity
    const chapters = detail.value?.chapters ?? []
    return {
      adopted: chapters.filter((c) => c.status === 'ADOPTED').length,
      ready: chapters.filter((c) => c.status === 'READY').length,
      running: chapters.filter((c) => c.status === 'RUNNING').length,
      pending: chapters.filter((c) => c.status === 'PENDING').length,
      total: chapters.length,
    }
  })

  const progressPercent = computed(() => {
    const total = progress.value.total || 0
    return total ? Math.round((progress.value.adopted / total) * 100) : 0
  })

  const currentLine = computed(() => {
    const current = activity.value?.current
    if (current?.waitingReason) return RUN_WAITING_LABEL[current.waitingReason] ?? current.waitingReason
    if (current?.chapterOrdinal) {
      const round = current.round ? ` · 第 ${current.round} 轮` : ''
      return `第 ${current.chapterOrdinal} 章 · ${stageLabel(current.stage)}${round}`
    }
    if (current?.runStatus) return RUN_STATUS_LABEL[current.runStatus] ?? current.runStatus
    if (detail.value) return RUN_STATUS_LABEL[detail.value.run.status] ?? detail.value.run.status
    return '—'
  })

  const recentEvent = computed<RunActivityEvent | null>(() => activity.value?.events?.[0] ?? null)

  const activityEvents = computed(() => {
    const events = activity.value?.events ?? []
    if (activityTab.value === 'tools') {
      return events.filter((event) => event.kind === 'TOOL' || event.kind === 'DECISION')
    }
    if (activityTab.value === 'canon') {
      return events.filter((event) => event.kind === 'CANON' || event.kind === 'SETTLEMENT')
    }
    if (activityTab.value === 'chapter') {
      const ordinal = activityChapter.value ?? activity.value?.current?.chapterOrdinal ?? null
      return ordinal == null ? [] : events.filter((event) => event.chapterOrdinal === ordinal)
    }
    return events
  })

  function focusChapterActivity(chapter: BookRunChapter) {
    activityChapter.value = chapter.ordinal
    activityTab.value = 'chapter'
    document.querySelector('[data-run-activity]')?.scrollIntoView?.({ behavior: 'smooth', block: 'start' })
  }

  return {
    activity,
    activityLoading,
    activityError,
    activityTab,
    activityChapter,
    progress,
    progressPercent,
    currentLine,
    recentEvent,
    activityEvents,
    focusChapterActivity,
    loadActivity,
  }
}
