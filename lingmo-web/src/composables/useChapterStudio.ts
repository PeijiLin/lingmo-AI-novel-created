/**
 * 章节创作台数据层：聚合读模型加载、工作副本编辑、防抖自动保存与 409 冲突处理。
 *
 * - 编辑只写工作副本，不覆盖 AI 候选稿；
 * - 保存带 expectedRevision 乐观锁，冲突时保留本地正文并提供重载/保留本地两个出口；
 * - 停笔 1.8 秒自动保存；切章/离开前由页面调用 flushSave 强制落库。
 */
import { computed, ref } from 'vue'
import { ApiClientError } from '@/utils/http'
import { countWords } from '@/utils/tiptap'
import {
  addChapterAnnotation,
  adoptChapter,
  decideChapter,
  deleteChapterAnnotation,
  getChapterStudio,
  reReviewChapter,
  saveChapterWorkingCopy,
  type ChapterStudioVo,
  type StudioWorkingCopy,
} from '@/api/chapterStudio'

const AUTOSAVE_DELAY_MS = 1800
const CONFLICT_CODE = 40900

interface StudioTarget {
  bookId: number
  runId: number
  chapterKey: string
}

function messageOf(err: unknown): string {
  if (err instanceof Error && err.message) return err.message
  return '操作失败，请稍后重试'
}

export function useChapterStudio() {
  const studio = ref<ChapterStudioVo | null>(null)
  const loading = ref(false)
  const error = ref<string | null>(null)
  const draftText = ref('')
  const dirty = ref(false)
  const saving = ref(false)
  const savedAt = ref<string | null>(null)
  const saveError = ref<string | null>(null)
  const conflict = ref(false)
  const deciding = ref(false)
  const reReviewing = ref(false)
  const adopting = ref(false)
  const annotating = ref(false)
  const actionError = ref<string | null>(null)

  let target: StudioTarget | null = null
  let timer: ReturnType<typeof setTimeout> | null = null
  let savePromise: Promise<boolean> | null = null

  const wordCount = computed(() => countWords(draftText.value))
  const revision = computed(() => studio.value?.workingCopy.revision ?? 0)
  const canEdit = computed(() => studio.value?.capabilities.canEdit ?? false)

  function cancelTimer() {
    if (timer) {
      clearTimeout(timer)
      timer = null
    }
  }

  async function load(bookId: number, runId: number, chapterKey: string): Promise<void> {
    target = { bookId, runId, chapterKey }
    cancelTimer()
    loading.value = true
    error.value = null
    saveError.value = null
    actionError.value = null
    conflict.value = false
    try {
      const data = await getChapterStudio(bookId, runId, chapterKey)
      studio.value = data
      draftText.value = data.workingCopy.content
      dirty.value = false
      savedAt.value = data.workingCopy.updatedAt ?? null
    } catch (err) {
      studio.value = null
      error.value = messageOf(err)
    } finally {
      loading.value = false
    }
  }

  function scheduleAutosave() {
    cancelTimer()
    timer = setTimeout(() => {
      timer = null
      void doSave()
    }, AUTOSAVE_DELAY_MS)
  }

  function markEdited(text: string): void {
    draftText.value = text
    dirty.value = true
    saveError.value = null
    // 冲突未解决时不继续自动重试，等作者选择“重新加载”或“保留本地”
    if (!conflict.value) scheduleAutosave()
  }

  /** 立即保存（若有待保存修改）；已有保存在途时等待其完成后再判断。 */
  async function flushSave(): Promise<boolean> {
    cancelTimer()
    if (savePromise) {
      await savePromise
    }
    if (conflict.value) return false
    if (!dirty.value || !target || !studio.value) return true
    return doSave()
  }

  function doSave(): Promise<boolean> {
    if (!target || !studio.value) return Promise.resolve(false)
    if (savePromise) return savePromise
    cancelTimer()
    if (!dirty.value) return Promise.resolve(true)
    const snapshotTarget = target
    const text = draftText.value
    const expectedRevision = studio.value.workingCopy.revision
    saving.value = true
    saveError.value = null
    const promise = saveChapterWorkingCopy(snapshotTarget.bookId, snapshotTarget.runId, snapshotTarget.chapterKey, {
      expectedRevision,
      content: text,
    })
      .then((saved: StudioWorkingCopy) => {
        // 保存期间已切换章节：丢弃旧响应，不能覆盖新章节的数据
        if (target !== snapshotTarget) return true
        if (studio.value) {
          studio.value = { ...studio.value, workingCopy: saved }
        }
        // 保存期间用户又改了正文：保留 dirty，稍后继续保存
        if (draftText.value === text) {
          dirty.value = false
        }
        savedAt.value = saved.updatedAt ?? new Date().toISOString()
        conflict.value = false
        return true
      })
      .catch((err: unknown) => {
        if (target !== snapshotTarget) return false
        if (err instanceof ApiClientError && err.code === CONFLICT_CODE) {
          conflict.value = true
        } else {
          saveError.value = messageOf(err)
        }
        return false
      })
      .finally(() => {
        saving.value = false
        savePromise = null
        // 保存在途期间又有新输入：补排一次自动保存
        if (target === snapshotTarget && dirty.value && !conflict.value && timer == null) {
          scheduleAutosave()
        }
      })
    savePromise = promise
    return promise
  }

  /** 冲突出口一：丢弃本地修改，重新加载服务端最新工作副本。 */
  async function reloadServer(): Promise<void> {
    if (!target) return
    const { bookId, runId, chapterKey } = target
    await load(bookId, runId, chapterKey)
  }

  /** 冲突出口二：拉取最新 revision 后，用本地正文覆盖保存。 */
  async function keepLocalAndSave(): Promise<boolean> {
    if (!target) return false
    try {
      const latest = await getChapterStudio(target.bookId, target.runId, target.chapterKey)
      studio.value = latest
      conflict.value = false
      dirty.value = true
      return doSave()
    } catch (err) {
      saveError.value = messageOf(err)
      return false
    }
  }

  /** 连续性裁定：先落库未保存修改，再按所选 A/B/C 方案提交裁定并刷新聚合数据。 */
  async function decide(plan: 'A' | 'B' | 'C', issueId?: string): Promise<boolean> {
    if (!target || !studio.value || deciding.value) return false
    actionError.value = null
    const saved = await flushSave()
    if (!saved) {
      actionError.value = conflict.value ? '请先处理工作副本冲突，再裁定' : (saveError.value || '正文尚未保存，请重试')
      return false
    }
    const targetIssue = issueId || studio.value.decision?.issueId
    if (!targetIssue) {
      actionError.value = '当前没有待裁定的连续性问题'
      return false
    }
    const snapshotTarget = target
    deciding.value = true
    try {
      const data = await decideChapter(snapshotTarget.bookId, snapshotTarget.runId, snapshotTarget.chapterKey, {
        expectedRevision: studio.value.workingCopy.revision,
        issueId: targetIssue,
        plan,
      })
      if (target !== snapshotTarget) return true
      studio.value = data
      draftText.value = data.workingCopy.content
      dirty.value = false
      savedAt.value = data.workingCopy.updatedAt ?? new Date().toISOString()
      conflict.value = false
      return true
    } catch (err) {
      if (target === snapshotTarget) {
        if (err instanceof ApiClientError && err.code === CONFLICT_CODE) {
          conflict.value = true
        }
        actionError.value = messageOf(err)
      }
      return false
    } finally {
      deciding.value = false
    }
  }

  /** 重新审校：先落库未保存修改，再让后端针对当前工作副本正文重跑六维审校。 */
  async function reReview(): Promise<boolean> {
    if (!target || !studio.value || reReviewing.value) return false
    actionError.value = null
    const saved = await flushSave()
    if (!saved) {
      actionError.value = conflict.value ? '请先处理工作副本冲突，再重新审校' : (saveError.value || '正文尚未保存，请重试')
      return false
    }
    if (studio.value.workingCopy.revision <= 0) {
      actionError.value = '正文没有改动，候选稿的审校结果仍然有效'
      return false
    }
    const snapshotTarget = target
    reReviewing.value = true
    try {
      const data = await reReviewChapter(snapshotTarget.bookId, snapshotTarget.runId, snapshotTarget.chapterKey, {
        expectedRevision: studio.value.workingCopy.revision,
      })
      if (target !== snapshotTarget) return true
      studio.value = data
      draftText.value = data.workingCopy.content
      dirty.value = false
      savedAt.value = data.workingCopy.updatedAt ?? new Date().toISOString()
      conflict.value = false
      return true
    } catch (err) {
      if (target === snapshotTarget) {
        if (err instanceof ApiClientError && err.code === CONFLICT_CODE) {
          conflict.value = true
        }
        actionError.value = messageOf(err)
      }
      return false
    } finally {
      reReviewing.value = false
    }
  }

  /** 采用候选：先落库未保存修改，再携带任务版本提交；成功后刷新聚合数据（章节转已定稿）。 */
  async function adopt(expectedVersion: number): Promise<boolean> {
    if (!target || !studio.value || adopting.value) return false
    actionError.value = null
    const saved = await flushSave()
    if (!saved) {
      actionError.value = conflict.value ? '请先处理工作副本冲突，再采用' : (saveError.value || '正文尚未保存，请重试')
      return false
    }
    const snapshotTarget = target
    adopting.value = true
    try {
      const data = await adoptChapter(snapshotTarget.bookId, snapshotTarget.runId, snapshotTarget.chapterKey, {
        expectedVersion,
      })
      if (target !== snapshotTarget) return true
      studio.value = data
      draftText.value = data.workingCopy.content
      dirty.value = false
      savedAt.value = data.workingCopy.updatedAt ?? new Date().toISOString()
      conflict.value = false
      return true
    } catch (err) {
      if (target === snapshotTarget) {
        if (err instanceof ApiClientError && err.code === CONFLICT_CODE) {
          conflict.value = true
        }
        actionError.value = messageOf(err)
      }
      return false
    } finally {
      adopting.value = false
    }
  }

  /** 作者标注：先落库未保存修改（保证段落锚点对应服务端正文），再写入批注。 */
  async function annotate(paragraph: number, quote: string | null, note: string): Promise<boolean> {
    if (!target || !studio.value || annotating.value) return false
    if (!note.trim()) {
      actionError.value = '批注内容不能为空'
      return false
    }
    actionError.value = null
    const saved = await flushSave()
    if (!saved) {
      actionError.value = conflict.value ? '请先处理工作副本冲突，再标注' : (saveError.value || '正文尚未保存，请重试')
      return false
    }
    const snapshotTarget = target
    annotating.value = true
    try {
      const data = await addChapterAnnotation(snapshotTarget.bookId, snapshotTarget.runId, snapshotTarget.chapterKey, {
        paragraph,
        quote,
        note: note.trim(),
      })
      if (target !== snapshotTarget) return true
      studio.value = data
      return true
    } catch (err) {
      if (target === snapshotTarget) actionError.value = messageOf(err)
      return false
    } finally {
      annotating.value = false
    }
  }

  /** 删除标注并刷新聚合数据。 */
  async function removeAnnotation(annotationId: number): Promise<boolean> {
    if (!target || !studio.value || annotating.value) return false
    actionError.value = null
    const snapshotTarget = target
    annotating.value = true
    try {
      const data = await deleteChapterAnnotation(snapshotTarget.bookId, snapshotTarget.runId,
        snapshotTarget.chapterKey, annotationId)
      if (target !== snapshotTarget) return true
      studio.value = data
      return true
    } catch (err) {
      if (target === snapshotTarget) actionError.value = messageOf(err)
      return false
    } finally {
      annotating.value = false
    }
  }

  return {
    studio,
    loading,
    error,
    draftText,
    dirty,
    saving,
    savedAt,
    saveError,
    conflict,
    deciding,
    reReviewing,
    adopting,
    annotating,
    actionError,
    wordCount,
    revision,
    canEdit,
    load,
    markEdited,
    flushSave,
    reloadServer,
    keepLocalAndSave,
    decide,
    reReview,
    adopt,
    annotate,
    removeAnnotation,
  }
}
