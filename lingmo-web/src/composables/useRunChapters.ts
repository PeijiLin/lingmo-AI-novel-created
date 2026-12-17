/**
 * 整书任务章节交互（从 WholeBookRunPanel 抽出）：
 * 采用连续选择、候选正文审阅、连续性误报裁定、批量放行与换版重写。
 */
import { computed, reactive, ref, type ComputedRef } from 'vue'
import {
  adoptionConflicts,
  getRewriteImpact,
  getRunChapterCandidate,
  resolveContinuityIssue,
  resolveContinuityIssues,
  type AdoptionSelection,
  type BookRunCandidate,
  type BookRunChapter,
  type BookRunDetail,
} from '@/api/wholeBook'
import { adoptable, type BookAdoptionConflictItem, type PendingCheck } from '@/components/creation/runShared'
import type { useBookRun } from './useBookRun'

type BookRunStore = ReturnType<typeof useBookRun>

interface UseRunChaptersOptions {
  bookId: number
  detail: ComputedRef<BookRunDetail | null>
  adopt: BookRunStore['adopt']
  retry: BookRunStore['retry']
  restore: BookRunStore['restore']
  onError: (err: unknown) => void
  onAdopted: (ordinals: number[]) => void
}

export function useRunChapters(options: UseRunChaptersOptions) {
  const { bookId, detail, adopt, retry, restore, onError, onAdopted } = options

  /* ---------------- 章节进度与采用选择 ---------------- */

  const firstAdoptableOrdinal = computed(() => {
    const chapters = detail.value?.chapters ?? []
    for (const chapter of chapters) {
      if (chapter.status === 'ADOPTED') continue
      if (adoptable(chapter)) return chapter.ordinal
      break
    }
    return null
  })

  /** 阻断章：首个未采用且不可采用的章节（采用必须从该章开始连续选择） */
  const blockingChapter = computed(() => {
    const chapters = detail.value?.chapters ?? []
    for (const chapter of chapters) {
      if (chapter.status === 'ADOPTED') continue
      return chapter
    }
    return null
  })

  /** 存在阻断章且尚未就绪时，采用操作被阻塞 */
  const adoptionBlocked = computed(
    () => blockingChapter.value != null && !adoptable(blockingChapter.value) && blockingChapter.value.status !== 'ADOPTED',
  )

  const selectedOrdinals = ref<number[]>([])

  /** 勾选保持连续性：选中某章自动带上自首章起的全部可采用章；取消某章则截断其后 */
  function toggleSelect(ordinal: number) {
    const first = firstAdoptableOrdinal.value
    if (first == null || ordinal < first) return
    const index = selectedOrdinals.value.indexOf(ordinal)
    if (index >= 0) {
      // 取消该章及其后所有已选（保持前缀连续）
      selectedOrdinals.value = selectedOrdinals.value.filter((o) => o < ordinal)
    } else {
      const chapters = detail.value?.chapters ?? []
      const additions: number[] = []
      for (const chapter of chapters) {
        if (adoptable(chapter) && chapter.ordinal >= first && chapter.ordinal <= ordinal) {
          additions.push(chapter.ordinal)
        }
      }
      const merged = [...new Set([...selectedOrdinals.value, ...additions])].sort((a, b) => a - b)
      // 超过 12 章一次采用上限时截断提示
      if (merged.length > 12) {
        selectedOrdinals.value = merged.slice(0, 12)
        onError(Object.assign(new RangeError('单次最多采用 12 章，已截断到前 12 章'), { recoverable: true }))
        return
      }
      selectedOrdinals.value = merged
    }
  }

  const selectionComplete = computed(
    () => selectedOrdinals.value.length > 0
      && selectedOrdinals.value.every((ordinal, index) => ordinal === selectedOrdinals.value[0] + index)
      && selectedOrdinals.value[0] === firstAdoptableOrdinal.value,
  )

  const adoptionConflictsList = ref<BookAdoptionConflictItem[]>([])

  /** 组装选择：逐章拉候选详情取得占位章绑定（draftId/expectedContentRevision 必须成对） */
  async function handleAdopt() {
    if (!detail.value) return
    adoptionConflictsList.value = []
    const chapters = detail.value.chapters.filter((chapter) => selectedOrdinals.value.includes(chapter.ordinal))
    try {
      const selections: AdoptionSelection[] = []
      for (const chapter of chapters) {
        const candidate = await getRunChapterCandidate(bookId, detail.value.run.id, chapter.chapterKey)
        selections.push({
          chapterKey: chapter.chapterKey,
          candidateId: chapter.candidateId!,
          candidateRevision: chapter.attempt,
          draftId: candidate?.draftId ?? null,
          expectedContentRevision: candidate?.expectedContentRevision ?? null,
        })
      }
      const result = await adopt(selections)
      selectedOrdinals.value = []
      onAdopted(result.chapters.map((chapter) => chapter.ordinal))
    } catch (err) {
      const conflicts = adoptionConflicts(err)
      if (conflicts?.length) {
        adoptionConflictsList.value = conflicts
      } else {
        onError(err)
      }
    }
  }

  /* ---------------- 章节审阅（候选正文） ---------------- */

  const openOrdinal = ref<number | null>(null)
  const candidateText = ref<BookRunCandidate | null>(null)
  const candidateLoading = ref(false)

  async function openChapter(chapter: BookRunChapter) {
    if (!detail.value) return
    if (openOrdinal.value === chapter.ordinal) {
      openOrdinal.value = null
      candidateText.value = null
      return
    }
    openOrdinal.value = chapter.ordinal
    candidateText.value = null
    if (chapter.candidateId == null) return
    candidateLoading.value = true
    try {
      candidateText.value = await getRunChapterCandidate(bookId, detail.value.run.id, chapter.chapterKey)
    } catch (err) {
      onError(err)
    } finally {
      candidateLoading.value = false
    }
  }

  /* ---------------- 连续性语义误报裁定（M8 补齐） ---------------- */

  const adjudicating = ref(false)

  async function handleAdjudicate(checkId?: string) {
    if (!detail.value || !candidateText.value || !checkId || openOrdinal.value == null) return
    const chapter = detail.value.chapters.find((c) => c.ordinal === openOrdinal.value)
    if (!chapter) return
    adjudicating.value = true
    try {
      await resolveContinuityIssue(bookId, detail.value.run.id, chapter.chapterKey, checkId, {
        expectedVersion: detail.value.run.version,
        candidateId: candidateText.value.id,
        candidateRevision: candidateText.value.revision,
        reason: '作者核对正文：该判定为误报，约束实际未违反',
      })
      await restore()
      candidateText.value = await getRunChapterCandidate(bookId, detail.value.run.id, chapter.chapterKey)
    } catch (err) {
      onError(err)
    } finally {
      adjudicating.value = false
    }
  }

  /* ---------------- 待裁定问题汇总与批量放行 ---------------- */

  const pendingChecks = ref<PendingCheck[]>([])
  const scanning = ref(false)
  const scanned = ref(false)
  const batchAdjudicating = ref(false)
  const confirmingBatch = ref(false)

  async function scanPendingChecks() {
    if (!detail.value) return
    scanning.value = true
    confirmingBatch.value = false
    const found: PendingCheck[] = []
    try {
      for (const chapter of detail.value.chapters) {
        if (chapter.candidateId == null) continue
        const candidate = await getRunChapterCandidate(bookId, detail.value.run.id, chapter.chapterKey)
        if (!candidate) continue
        for (const check of candidate.continuity?.report?.checks ?? []) {
          if (check.verdict === 'PASS' || check.adjudicated || !check.checkId) continue
          found.push({
            chapterOrdinal: chapter.ordinal,
            chapterKey: chapter.chapterKey,
            candidateId: candidate.id,
            candidateRevision: candidate.revision,
            checkId: check.checkId,
            kind: check.kind,
            description: check.description,
            verdict: check.verdict,
            reason: check.reason,
          })
        }
      }
      pendingChecks.value = found
      scanned.value = true
    } catch (err) {
      onError(err)
    } finally {
      scanning.value = false
    }
  }

  async function adjudicateAllPending() {
    if (!detail.value || !pendingChecks.value.length) return
    if (!confirmingBatch.value) {
      confirmingBatch.value = true
      return
    }
    batchAdjudicating.value = true
    try {
      await resolveContinuityIssues(bookId, detail.value.run.id, {
        expectedVersion: detail.value.run.version,
        items: pendingChecks.value.map((check) => ({
          chapterKey: check.chapterKey,
          issueId: check.checkId,
          candidateId: check.candidateId,
          candidateRevision: check.candidateRevision,
          reason: '作者汇总核对：该判定为误报，约束实际未违反',
        })),
      })
      pendingChecks.value = []
      confirmingBatch.value = false
      await restore()
    } catch (err) {
      onError(err)
    } finally {
      batchAdjudicating.value = false
    }
  }

  /* ---------------- 失败章重试 / 换版重写 ---------------- */

  /** 重写对话框（简化为内联卡）：reason 必填，先查影响再确认 */
  const rewriteState = reactive({
    chapterKey: '',
    ordinal: 0,
    reason: '',
    laterCount: 0,
    evidence: [] as Array<{ ordinal: number; reason: string }>,
    conservative: true,
    loaded: false,
  })

  async function openRewrite(chapter: BookRunChapter) {
    if (!detail.value) return
    rewriteState.chapterKey = chapter.chapterKey
    rewriteState.ordinal = chapter.ordinal
    rewriteState.reason = ''
    rewriteState.laterCount = 0
    rewriteState.evidence = []
    rewriteState.conservative = true
    rewriteState.loaded = false
    try {
      const impact = await getRewriteImpact(bookId, detail.value.run.id, chapter.chapterKey)
      rewriteState.laterCount = impact.laterCandidates.length
      rewriteState.evidence = impact.evidence ?? []
      rewriteState.conservative = impact.conservative ?? true
    } catch (err) {
      onError(err)
      return
    }
    rewriteState.loaded = true
  }

  async function confirmRewrite() {
    const reason = rewriteState.reason.trim() || '作者不满意本稿，要求换版重写'
    try {
      await retry(rewriteState.chapterKey, { mode: 'REWRITE', reason, confirmImpact: true })
      rewriteState.chapterKey = ''
      selectedOrdinals.value = []
    } catch (err) {
      onError(err)
    }
  }

  function cancelRewrite() {
    rewriteState.chapterKey = ''
  }

  async function retryStep(chapter: BookRunChapter) {
    try {
      await retry(chapter.chapterKey, { mode: 'STEP' })
    } catch (err) {
      onError(err)
    }
  }

  async function retryExtraction(chapter: BookRunChapter) {
    try {
      await retry(chapter.chapterKey, { mode: 'EXTRACTION', candidateId: chapter.candidateId ?? null })
    } catch (err) {
      onError(err)
    }
  }

  return {
    firstAdoptableOrdinal,
    blockingChapter,
    adoptionBlocked,
    selectedOrdinals,
    toggleSelect,
    selectionComplete,
    adoptionConflictsList,
    handleAdopt,
    openOrdinal,
    candidateText,
    candidateLoading,
    openChapter,
    adjudicating,
    handleAdjudicate,
    pendingChecks,
    scanning,
    scanned,
    batchAdjudicating,
    confirmingBatch,
    scanPendingChecks,
    adjudicateAllPending,
    rewriteState,
    openRewrite,
    confirmRewrite,
    cancelRewrite,
    retryStep,
    retryExtraction,
  }
}
