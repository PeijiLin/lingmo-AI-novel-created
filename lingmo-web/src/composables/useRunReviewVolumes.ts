/**
 * 整书任务卷末审查与分卷导航（从 WholeBookRunPanel 抽出）。
 */
import { computed, ref, watch, type ComputedRef } from 'vue'
import {
  createBookReview,
  getBookPlan,
  getBookReview,
  getCreationCapabilities,
  type BookExecutionMode,
  type BookRunDetail,
  type BookVolumeReview,
  type BookVolumeSummary,
  type CreationMode,
} from '@/api/wholeBook'
import type { useBookRun } from './useBookRun'

type BookRunStore = ReturnType<typeof useBookRun>

interface UseRunReviewVolumesOptions {
  bookId: number
  detail: ComputedRef<BookRunDetail | null>
  getConfirmedPlanId: () => number | null | undefined
  getConfirmedPlanVersion: () => number | null | undefined
  create: BookRunStore['create']
  onError: (err: unknown) => void
}

export function useRunReviewVolumes(options: UseRunReviewVolumesOptions) {
  const { bookId, detail, getConfirmedPlanId, getConfirmedPlanVersion, create, onError } = options

  /* ---------------- 卷末审查（L5） ---------------- */

  const volumeReview = ref<BookVolumeReview | null>(null)
  const reviewBusy = ref(false)

  async function loadReview() {
    if (!detail.value) return
    try {
      volumeReview.value = await getBookReview(bookId, detail.value.run.id)
    } catch {
      // 审查拉取失败不打断主面板（报告仍可经创建响应或下次刷新获得）
    }
  }

  /** 任务恢复/状态推进时同步最新审查（导演发起的审查在状态离开等待后可见） */
  watch(
    () => [detail.value?.run.id, detail.value?.run.status, detail.value?.run.version] as const,
    () => {
      if (detail.value?.run.id) void loadReview()
    },
  )

  async function handleCreateReview() {
    if (!detail.value) return
    reviewBusy.value = true
    try {
      volumeReview.value = await createBookReview(bookId, detail.value.run.id)
    } catch (err) {
      onError(err)
    } finally {
      reviewBusy.value = false
    }
  }

  /* ---------------- 分卷导航与下一卷入口（L7） ---------------- */

  const planVolumes = ref<BookVolumeSummary[]>([])
  const planRangeEnd = ref<number | null>(null)
  const maxChaptersPerRun = ref(12)

  async function loadCapabilities() {
    try {
      const capabilities = await getCreationCapabilities(bookId)
      if (capabilities?.maxChaptersPerRun) maxChaptersPerRun.value = capabilities.maxChaptersPerRun
    } catch {
      maxChaptersPerRun.value = 12
    }
  }

  async function loadVolumes() {
    if (!detail.value) return
    try {
      const planId = getConfirmedPlanId() ?? detail.value.run.planId
      const plan = await getBookPlan(bookId, planId)
      planVolumes.value = plan.content?.volumes ?? []
      const start = plan.continuation?.startOrdinal
      const count = plan.intent?.chapterCount
      const lastVolumeEnd = planVolumes.value
        .map((volume) => volume.endOrdinal ?? 0)
        .reduce((max, value) => Math.max(max, value), 0)
      planRangeEnd.value = start && count ? start + count - 1 : lastVolumeEnd || null
    } catch {
      planVolumes.value = []
      planRangeEnd.value = null
    }
  }

  /** 换任务或切换确认版时清掉上一任务的审查与卷信息，重新装载 */
  watch(
    [() => detail.value?.run.id, () => getConfirmedPlanId()],
    ([id]) => {
      volumeReview.value = null
      planVolumes.value = []
      if (id) void loadVolumes()
    },
  )

  /** 本段全部采用且规划还有后续章时，给出“继续生成第 x–y 章” */
  const nextSegment = computed(() => {
    const current = detail.value
    if (!current || current.run.status !== 'READY') return null
    if (!current.chapters.length || !current.chapters.every((c) => c.status === 'ADOPTED')) return null
    const planEnd = planRangeEnd.value
    if (!planEnd || planEnd <= current.run.endOrdinal) return null
    const start = current.run.endOrdinal + 1
    return { start, end: Math.min(planEnd, start + maxChaptersPerRun.value - 1) }
  })

  /** 任务已覆盖到规划末尾：显示“继续规划后续章节”出口 */
  const planExhausted = computed(() => {
    const current = detail.value
    if (!current || current.run.status !== 'READY') return false
    if (!current.chapters.length || !current.chapters.every((c) => c.status === 'ADOPTED')) return false
    return !!planRangeEnd.value && current.run.endOrdinal >= planRangeEnd.value
  })

  async function handleStartNextSegment() {
    const segment = nextSegment.value
    if (!segment || !detail.value) return
    const run = detail.value.run
    try {
      await create(getConfirmedPlanId() ?? run.planId, {
        planVersion: getConfirmedPlanVersion() ?? undefined,
        executionMode: (run.policy?.executionMode as BookExecutionMode | undefined) ?? 'WORKFLOW',
        mode: (run.policy?.mode as CreationMode | undefined) ?? 'STANDARD',
        trialEnabled: true,
        endOrdinal: segment.end,
      })
    } catch (err) {
      onError(err)
    }
  }

  function jumpToVolume(volume: BookVolumeSummary) {
    if (volume.startOrdinal == null) return
    document.querySelector(`[data-run-chapter-ordinal="${volume.startOrdinal}"]`)
      ?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
  }

  return {
    volumeReview,
    reviewBusy,
    loadReview,
    handleCreateReview,
    planVolumes,
    nextSegment,
    planExhausted,
    loadCapabilities,
    loadVolumes,
    handleStartNextSegment,
    jumpToVolume,
  }
}
