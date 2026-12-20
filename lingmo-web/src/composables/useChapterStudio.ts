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
  getChapterStudio,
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
    wordCount,
    revision,
    canEdit,
    load,
    markEdited,
    flushSave,
    reloadServer,
    keepLocalAndSave,
  }
}
