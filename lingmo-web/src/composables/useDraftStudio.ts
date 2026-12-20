/**
 * 手动稿件版章节创作台数据层（无整书任务的书）：直接读写 create_book 章节草稿。
 *
 * 与 useChapterStudio 暴露相近的状态/动作，供手动章节创作台复用新创作台稿纸、
 * 审校面板与发布确认弹窗：
 * - 载入章节列表并定位当前章；
 * - 编辑防抖自动保存 + 乐观锁冲突（40900）两个出口；
 * - 发布前强制落库并携带 contentRevision 单章发布。
 */
import { computed, ref } from 'vue'
import type { JSONContent } from '@tiptap/core'
import type { ChapterDraft } from '@/api/types'
import type { ChapterStudioVo } from '@/api/chapterStudio'
import { pageChapterDrafts, updateChapter } from '@/api/chapters'
import { publishBook } from '@/api/books'
import { ApiClientError } from '@/utils/http'
import { fetchAllPages } from '@/utils/pagination'
import { sanitizeTiptapContent } from '@/utils/draftText'
import { countWords, textToTiptapDoc, tiptapDocToPlainText } from '@/utils/tiptap'

const AUTOSAVE_DELAY_MS = 1800
const CONFLICT_CODE = 40900

function messageOf(err: unknown): string {
  if (err instanceof Error && err.message) return err.message
  return '操作失败，请稍后重试'
}

export function useDraftStudio(getBookId: () => number) {
  const chapters = ref<ChapterDraft[]>([])
  const current = ref<ChapterDraft | null>(null)
  const draftDoc = ref<JSONContent | null>(null)
  const draftText = ref('')
  const loading = ref(false)
  const error = ref<string | null>(null)
  const dirty = ref(false)
  const saving = ref(false)
  const savedAt = ref<string | null>(null)
  const saveError = ref<string | null>(null)
  const conflict = ref(false)
  const publishing = ref(false)
  const actionError = ref<string | null>(null)

  let timer: ReturnType<typeof setTimeout> | null = null
  let savePromise: Promise<boolean> | null = null
  let loadToken = 0

  const wordCount = computed(() => countWords(draftText.value))

  function cancelTimer() {
    if (timer) {
      clearTimeout(timer)
      timer = null
    }
  }

  function applyCurrent(draft: ChapterDraft) {
    current.value = { ...draft }
    const doc = sanitizeTiptapContent(draft.content)
    draftDoc.value = doc
    draftText.value = tiptapDocToPlainText(doc)
    dirty.value = false
    saveError.value = null
    conflict.value = false
    actionError.value = null
    savedAt.value = draft.updateTime ?? null
  }

  async function fetchChapters(): Promise<ChapterDraft[]> {
    const records = await fetchAllPages((pageNum, pageSize) =>
      pageChapterDrafts({ bookId: getBookId(), pageNum, pageSize }),
    )
    const sorted = [...records].sort((a, b) => (a.number ?? 0) - (b.number ?? 0))
    chapters.value = sorted
    return sorted
  }

  async function load(chapterId?: number | null): Promise<void> {
    const token = ++loadToken
    cancelTimer()
    loading.value = true
    error.value = null
    try {
      let list = chapters.value
      if (!list.length) list = await fetchChapters()
      if (token !== loadToken) return
      const wanted = chapterId ?? null
      const draft = (wanted != null ? list.find((item) => item.id === wanted) : null) ?? list[0] ?? null
      if (!draft) {
        current.value = null
        draftDoc.value = null
        draftText.value = ''
        error.value = '还没有章节'
        return
      }
      applyCurrent(draft)
    } catch (err) {
      if (token !== loadToken) return
      current.value = null
      error.value = messageOf(err)
    } finally {
      if (token === loadToken) loading.value = false
    }
  }

  function scheduleAutosave() {
    cancelTimer()
    timer = setTimeout(() => {
      timer = null
      void doSave()
    }, AUTOSAVE_DELAY_MS)
  }

  function markEdited(text: string, doc?: JSONContent | null): void {
    draftText.value = text
    draftDoc.value = doc ?? textToTiptapDoc(text)
    dirty.value = true
    saveError.value = null
    if (!conflict.value) scheduleAutosave()
  }

  async function flushSave(): Promise<boolean> {
    cancelTimer()
    if (savePromise) await savePromise
    if (conflict.value) return false
    if (!dirty.value || !current.value) return true
    return doSave()
  }

  function doSave(): Promise<boolean> {
    const draft = current.value
    if (!draft?.id) return Promise.resolve(false)
    if (savePromise) return savePromise
    cancelTimer()
    if (!dirty.value) return Promise.resolve(true)
    const snapshotId = draft.id
    const text = draftText.value
    const doc = draftDoc.value ?? textToTiptapDoc(text)
    const title = draft.title?.trim() || `第${draft.number ?? '?'}章`
    const expectedRevision = draft.contentRevision
    const words = countWords(text)
    saving.value = true
    saveError.value = null
    const promise = updateChapter({
      id: snapshotId,
      title,
      content: doc,
      wordCount: words,
      expectedContentRevision: expectedRevision,
    })
      .then((revision) => {
        if (current.value?.id !== snapshotId) return true
        const committed = typeof revision === 'number' ? revision : expectedRevision
        const now = new Date().toISOString()
        current.value = {
          ...current.value,
          contentRevision: committed,
          content: doc,
          wordCount: words,
          title,
          updateTime: now,
        }
        const idx = chapters.value.findIndex((item) => item.id === snapshotId)
        if (idx !== -1) {
          chapters.value[idx] = {
            ...chapters.value[idx],
            contentRevision: committed,
            content: doc,
            wordCount: words,
            title,
            updateTime: now,
          }
        }
        savedAt.value = now
        if (draftText.value === text) dirty.value = false
        conflict.value = false
        return true
      })
      .catch((err: unknown) => {
        if (current.value?.id !== snapshotId) return false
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
        if (current.value?.id === snapshotId && dirty.value && !conflict.value && timer == null) {
          scheduleAutosave()
        }
      })
    savePromise = promise
    return promise
  }

  /** 冲突出口一：丢弃本地修改，重新载入服务端章节。 */
  async function reloadServer(): Promise<void> {
    const id = current.value?.id ?? null
    if (id == null) return
    cancelTimer()
    loading.value = true
    try {
      const list = await fetchChapters()
      const fresh = list.find((item) => item.id === id)
      if (fresh) applyCurrent(fresh)
      else {
        current.value = null
        error.value = '章节已不存在'
      }
    } catch (err) {
      saveError.value = messageOf(err)
    } finally {
      loading.value = false
    }
  }

  /** 冲突出口二：取服务端最新版本号后，用本地正文覆盖保存。 */
  async function keepLocalAndSave(): Promise<boolean> {
    const id = current.value?.id
    if (id == null) return false
    try {
      const list = await fetchChapters()
      const latest = list.find((item) => item.id === id)
      if (!latest) {
        saveError.value = '章节已不存在'
        return false
      }
      if (current.value && current.value.id === id) {
        current.value = { ...current.value, contentRevision: latest.contentRevision }
      }
      conflict.value = false
      return await doSave()
    } catch (err) {
      saveError.value = messageOf(err)
      return false
    }
  }

  /** 单章发布：先落库，再按最新 contentRevision 发布。 */
  async function publish(): Promise<boolean> {
    const draft = current.value
    if (!draft?.id || publishing.value) return false
    actionError.value = null
    if (!draftText.value.trim()) {
      actionError.value = '本章还没有正文'
      return false
    }
    if (dirty.value || conflict.value) {
      const saved = await flushSave()
      if (!saved) {
        actionError.value = conflict.value
          ? '章节已在其他位置更新，请先处理版本冲突'
          : saveError.value || '保存失败'
        return false
      }
    }
    const latest = current.value
    if (!latest?.id || latest.contentRevision == null) {
      actionError.value = '缺少章节版本，请刷新后重试'
      return false
    }
    publishing.value = true
    try {
      await publishBook(getBookId(), [{ chapterId: latest.id, contentRevision: latest.contentRevision }])
      const now = new Date().toISOString()
      current.value = { ...latest, publishedTime: now }
      const idx = chapters.value.findIndex((item) => item.id === latest.id)
      if (idx !== -1) chapters.value[idx] = { ...chapters.value[idx], publishedTime: now }
      return true
    } catch (err) {
      actionError.value = messageOf(err)
      return false
    } finally {
      publishing.value = false
    }
  }

  const studio = computed<ChapterStudioVo | null>(() => {
    const draft = current.value
    if (!draft || draft.id == null) return null
    const published = !!draft.publishedTime
    return {
      chapter: {
        ordinal: draft.number ?? 0,
        chapterKey: String(draft.id),
        title: draft.title ?? '',
        objective: draft.synopsis ?? null,
        status: published ? 'PUBLISHED' : 'DRAFT',
        targetWords: 0,
        actualWords: wordCount.value,
      },
      versions: {
        candidateId: null,
        candidateRevision: null,
        finalDraftId: draft.id,
        finalRevision: draft.contentRevision ?? null,
        hasCandidate: false,
      },
      workingCopy: {
        revision: draft.contentRevision ?? 0,
        content: draftText.value,
        wordCount: wordCount.value,
        updatedAt: savedAt.value,
        baseCandidateId: null,
        dirty: dirty.value,
      },
      review: {
        status: 'NONE',
        stale: false,
        overallScore: null,
        approved: null,
        summary: null,
        dimensions: [],
        issueCount: 0,
        highCount: 0,
        reviewedRevision: null,
      },
      issues: [],
      capabilities: {
        canEdit: true,
        canAdopt: false,
        canPublish: !published,
        primaryAction: published ? 'PUBLISHED' : 'PUBLISH',
        blockedReasons: [],
      },
      published: {
        published,
        chapterId: draft.id,
        contentRevision: draft.contentRevision ?? null,
      },
      comparison: null,
      annotations: [],
    }
  })

  return {
    chapters,
    current,
    draftDoc,
    draftText,
    loading,
    error,
    dirty,
    saving,
    savedAt,
    saveError,
    conflict,
    publishing,
    actionError,
    wordCount,
    studio,
    load,
    markEdited,
    flushSave,
    reloadServer,
    keepLocalAndSave,
    publish,
  }
}
