/**
 * 章节稿管理（按 bookId 加载/新增/保存/换章）
 */
import { ref } from 'vue'
import type { ChapterDraft } from '@/api/types'
import { addChapter, deleteChapter, pageChapterDrafts, reorderChapters, updateChapter, updateChapterMeta, type ChapterDraftInput } from '@/api/chapters'
import { fetchAllPages } from '@/utils/pagination'

export function useChapters(bookId: number) {
  const chapters = ref<ChapterDraft[]>([])
  const currentChapter = ref<ChapterDraft | null>(null)
  const loading = ref(false)
  const saving = ref(false)

  async function loadAll() {
    loading.value = true
    try {
      // 拉全量章节：分页累计拉满（不再以固定大页为上限，长篇跨页不丢章）
      const records = await fetchAllPages((pageNum, pageSize) => pageChapterDrafts({ bookId, pageNum, pageSize }))
      // 后端已按 number 升序，这里再稳定排一次以防接口差异
      chapters.value = [...records].sort((a, b) => (a.number ?? 0) - (b.number ?? 0))
      if (!currentChapter.value && chapters.value.length > 0) {
        currentChapter.value = chapters.value[0]
      }
      return chapters.value
    } finally {
      loading.value = false
    }
  }

  function select(chapter: ChapterDraft) {
    currentChapter.value = chapter
    return chapter
  }

  /** 章号取当前 max(number)+1，而非数组长度（删章/乱序时不会撞号） */
  function nextNumber(): number {
    return Math.max(0, ...chapters.value.map((c) => c.number ?? 0)) + 1
  }

  async function create(payload: ChapterDraftInput): Promise<ChapterDraft> {
    const draft = await addChapter({ ...payload, bookId, number: nextNumber() })
    chapters.value.push(draft)
    currentChapter.value = draft
    return draft
  }

  function expectedRevision(id: number): { expectedContentRevision?: number } {
    const draft = currentChapter.value?.id === id
      ? currentChapter.value
      : chapters.value.find((chapter) => chapter.id === id)
    return draft?.contentRevision == null ? {} : { expectedContentRevision: draft.contentRevision }
  }

  async function save(payload: { id: number; title: string; wordCount: number; content: unknown }): Promise<void> {
    saving.value = true
    try {
      const revision = await updateChapter({ ...payload, ...expectedRevision(payload.id) })
      const committed = typeof revision === 'number' ? { contentRevision: revision } : {}
      // 同步本地列表
      const idx = chapters.value.findIndex((c) => c.id === payload.id)
      if (idx !== -1) {
        chapters.value[idx] = {
          ...chapters.value[idx],
          ...committed,
          title: payload.title,
          wordCount: payload.wordCount,
          content: payload.content,
        }
      }
      if (currentChapter.value?.id === payload.id) {
        // 必须带上 content：CreatorView 监听 currentChapter 并调用 setDoc，
        // 若这里丢了 content，保存后稿纸会被空文档覆盖。
        currentChapter.value = {
          ...currentChapter.value,
          ...committed,
          title: payload.title,
          wordCount: payload.wordCount,
          content: payload.content,
        }
      }
    } finally {
      saving.value = false
    }
  }

  /** 采纳朱批后只同步本地字数：列表即时一致，但不写库、不替换正文 */
  function updateLocalWordCount(id: number, count: number) {
    for (const chapter of chapters.value) {
      if (chapter.id === id) chapter.wordCount = count
    }
    if (currentChapter.value?.id === id) {
      currentChapter.value.wordCount = count
    }
  }

  /** 仅改标题/简介：不发 content，避免触发章节定稿结算 */
  async function saveMeta(payload: { id: number; title: string; synopsis: string }): Promise<void> {
    saving.value = true
    try {
      const revision = await updateChapterMeta({ ...payload, ...expectedRevision(payload.id) })
      const committed = typeof revision === 'number' ? { contentRevision: revision } : {}
      const idx = chapters.value.findIndex((c) => c.id === payload.id)
      if (idx !== -1) {
        chapters.value[idx] = { ...chapters.value[idx], ...committed, title: payload.title, synopsis: payload.synopsis }
      }
      if (currentChapter.value?.id === payload.id) {
        // 原地改字段，保持引用不变：CreatorView 的 watch 只替换引用时才 setDoc，
        // 否则会把用户尚未保存的正文覆盖掉。
        currentChapter.value.title = payload.title
        currentChapter.value.synopsis = payload.synopsis
        if (typeof revision === 'number') currentChapter.value.contentRevision = revision
      }
    } finally {
      saving.value = false
    }
  }

  /**
   * 删除章节（A4）：删后剩余章号不变（跳号，nextNumber 仍按 max+1 取，不撞号）。
   * 删除当前章时同位下一章顺延为当前章，末尾则回落前一章；删空后当前章为空。
   */
  async function remove(id: number): Promise<void> {
    await deleteChapter(id)
    const idx = chapters.value.findIndex((c) => c.id === id)
    if (idx === -1) return
    const wasCurrent = currentChapter.value?.id === id
    chapters.value.splice(idx, 1)
    if (wasCurrent) {
      const next = chapters.value[idx] ?? chapters.value[idx - 1] ?? null
      currentChapter.value = next
    }
  }

  /**
   * 章节重排（A4）：把服务端返回的新顺序/新章号整体同步到本地列表。
   * 当前章仅原地更新 number/contentRevision，不替换对象引用——
   * CreatorView 监听引用变化会调 setDoc，重排绝不能覆盖用户未保存正文。
   */
  async function reorder(chapterIds: number[]): Promise<void> {
    const ordered = await reorderChapters({ bookId, chapterIds })
    const sorted = [...ordered].sort((a, b) => (a.number ?? 0) - (b.number ?? 0))
    const currentId = currentChapter.value?.id
    chapters.value = sorted
    if (currentId != null) {
      const fresh = sorted.find((c) => c.id === currentId)
      if (fresh && currentChapter.value) {
        currentChapter.value.number = fresh.number
        currentChapter.value.contentRevision = fresh.contentRevision
      }
    }
  }

  return {
    chapters,
    currentChapter,
    loading,
    saving,
    loadAll,
    select,
    create,
    save,
    saveMeta,
    remove,
    reorder,
    updateLocalWordCount,
    nextNumber,
  }
}
