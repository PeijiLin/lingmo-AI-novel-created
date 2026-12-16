/**
 * 章节操作（A4）：新建（空白章 / AI 弹窗）、信息、删除、重排与字数同步。
 * 从 CreatorView 抽出；保存保护由调用方以 persistCurrent/resetDirty 注入。
 */
import { ref, type Ref } from 'vue'
import type { ChapterDraftInput } from '@/api/chapters'
import type { ChapterDraft } from '@/api/types'
import type { useChapters } from '@/composables/useChapters'
import { useToast } from '@/composables/useToast'

interface UseChapterOpsOptions {
  chapters: ReturnType<typeof useChapters>
  currentChapter: Ref<ChapterDraft | null>
  chapterTitle: Ref<string>
  chapterSheetOpen: Ref<boolean>
  dirty: Ref<boolean>
  persistCurrent: () => Promise<boolean>
  resetDirty: () => void
}

export function useChapterOps(options: UseChapterOpsOptions) {
  const { chapters, currentChapter, chapterTitle, chapterSheetOpen, dirty, persistCurrent, resetDirty } = options
  const toast = useToast()

  const createDialogOpen = ref(false)
  const creatingChapter = ref(false)

  /** 新建前先落库当前未保存内容，失败则不继续（不打开弹窗 / 不建章） */
  async function guardUnsavedBeforeCreate(): Promise<boolean> {
    if (!dirty.value) return true
    if (await persistCurrent()) return true
    toast.error('保存失败', '当前章节内容尚未保存，请重试后再新建')
    return false
  }

  async function handleCreateChapter() {
    if (!(await guardUnsavedBeforeCreate())) return
    createDialogOpen.value = true
  }

  /** 章树「+」：直接建空白章并进入编辑（1 次点击）；AI 生成仍走弹窗 */
  async function handleCreateBlank() {
    if (creatingChapter.value) return
    if (!(await guardUnsavedBeforeCreate())) return
    creatingChapter.value = true
    try {
      const number = chapters.nextNumber()
      const draft = await chapters.create({
        title: `第${number}章`,
        synopsis: '',
        content: { type: 'doc', content: [] },
      })
      resetDirty()
      chapterSheetOpen.value = false
      toast.success(`已创建 ${draft.title || `第${draft.number}章`}`)
    } catch (err) {
      toast.error('新增章节失败', err instanceof Error ? err.message : undefined)
    } finally {
      creatingChapter.value = false
    }
  }

  async function handleCreateConfirm(payload: ChapterDraftInput) {
    creatingChapter.value = true
    try {
      const draft = await chapters.create(payload)
      createDialogOpen.value = false
      resetDirty()
      toast.success(`已创建 ${draft.title || `第${draft.number}章`}`)
    } catch (err) {
      toast.error('新增章节失败', err instanceof Error ? err.message : undefined)
    } finally {
      creatingChapter.value = false
    }
  }

  const infoTarget = ref<ChapterDraft | null>(null)

  function openInfo(chapter: ChapterDraft) {
    infoTarget.value = chapter
  }

  async function confirmInfo(payload: { id: number; title: string; synopsis: string }) {
    const target = infoTarget.value
    if (!target) return
    try {
      await chapters.saveMeta(payload)
      if (target.id === currentChapter.value?.id) chapterTitle.value = payload.title
      infoTarget.value = null
      toast.success('章节信息已更新')
    } catch (err) {
      toast.error('更新章节信息失败', err instanceof Error ? err.message : undefined)
    }
  }

  const deleteTarget = ref<ChapterDraft | null>(null)
  const deletingChapter = ref(false)

  function openDelete(chapter: ChapterDraft) {
    deleteTarget.value = chapter
  }

  async function confirmDeleteChapter() {
    const target = deleteTarget.value
    if (!target?.id) return
    deletingChapter.value = true
    try {
      // 删除当前章：未保存修改随章节一并放弃，不再自动保存到已删章节
      if (target.id === currentChapter.value?.id) resetDirty()
      await chapters.remove(target.id)
      deleteTarget.value = null
      toast.success(`已删除章节「${target.title || `第${target.number}章`}」`)
    } catch (err) {
      toast.error('删除章节失败', err instanceof Error ? err.message : undefined)
    } finally {
      deletingChapter.value = false
    }
  }

  async function handleReorder(chapterIds: number[]) {
    try {
      await chapters.reorder(chapterIds)
      toast.success('章节顺序已更新')
    } catch (err) {
      toast.error('章节排序失败', err instanceof Error ? err.message : undefined)
    }
  }

  /** 稿纸字数变化即时同步本地章节列表，避免与章节树口径不一致。 */
  function onWordCountChange(count: number) {
    const id = currentChapter.value?.id
    if (id) chapters.updateLocalWordCount(id, count)
  }

  return {
    createDialogOpen,
    creatingChapter,
    handleCreateChapter,
    handleCreateBlank,
    handleCreateConfirm,
    infoTarget,
    openInfo,
    confirmInfo,
    deleteTarget,
    deletingChapter,
    openDelete,
    confirmDeleteChapter,
    handleReorder,
    onWordCountChange,
  }
}
