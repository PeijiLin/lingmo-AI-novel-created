/**
 * 创作台保存与发布逻辑（从 CreatorView 抽出）
 *
 * 覆盖：停笔 30 秒自动保存、保存队列、手动保存（Ctrl+S）、采纳后自动落库、
 * 发布章节候选收集与确认发布。数据流与错误提示口径与原实现保持一致。
 */
import { computed, ref, type Ref } from 'vue'
import type { ChapterDraft } from '@/api/types'
import { publishBook, type ChapterPublishVersion } from '@/api/books'
import { useToast } from '@/composables/useToast'
import type { useChapters } from '@/composables/useChapters'
import type DraftPaper from '@/components/base/DraftPaper.vue'
import { countWords, tiptapDocToPlainText } from '@/utils/tiptap'
import { sanitizeTiptapContent } from '@/utils/draftText'

interface UseChapterPublishOptions {
  bookId: number
  chapters: ReturnType<typeof useChapters>
  chapterTitle: Ref<string>
  paperRef: Ref<InstanceType<typeof DraftPaper> | null>
  loadBook: () => Promise<void>
}

/** 停笔 30 秒自动落库；切章/离开前另有强制保存与确认 */
const AUTOSAVE_DELAY_MS = 30_000

export function useChapterPublish(options: UseChapterPublishOptions) {
  const { bookId, chapters, chapterTitle, paperRef, loadBook } = options
  const toast = useToast()

  const currentChapter = computed<ChapterDraft | null>(() => chapters.currentChapter.value)

  /* ---------------- 自动保存与未保存保护（A1） ---------------- */

  const dirty = ref(false)
  const saveState = ref<'idle' | 'saving' | 'saved' | 'error'>('idle')
  const lastSavedAt = ref<Date | null>(null)
  const lastSaveError = ref('')
  let changeSeq = 0
  let autoSaveTimer: ReturnType<typeof setTimeout> | null = null
  let autoSaveErrorNotified = false
  /** 手动/自动/采纳共用的保存队列：同一时刻只落一次库，避免互相顶版本号 */
  let saveChain: Promise<unknown> = Promise.resolve()

  const saveHint = computed(() => {
    if (!currentChapter.value?.id) return ''
    if (saveState.value === 'saving') return '保存中…'
    if (saveState.value === 'error') return '保存失败'
    if (dirty.value) return '未保存'
    const savedAt = lastSavedAt.value
    if (!savedAt) return ''
    const hh = String(savedAt.getHours()).padStart(2, '0')
    const mm = String(savedAt.getMinutes()).padStart(2, '0')
    return `已保存 ${hh}:${mm}`
  })

  function clearAutoSaveTimer() {
    if (autoSaveTimer) {
      clearTimeout(autoSaveTimer)
      autoSaveTimer = null
    }
  }

  function scheduleAutoSave(delay = AUTOSAVE_DELAY_MS) {
    clearAutoSaveTimer()
    autoSaveTimer = setTimeout(() => {
      void runAutoSave()
    }, delay)
  }

  /** 编辑器每次落笔：置脏并重置自动保存倒计时 */
  function markDirty() {
    dirty.value = true
    changeSeq += 1
    if (saveState.value !== 'saving') saveState.value = 'idle'
    scheduleAutoSave()
  }

  /** 切章/新建/删除后清空脏标记与自动保存计时 */
  function resetDirty() {
    dirty.value = false
    saveState.value = 'idle'
    clearAutoSaveTimer()
  }

  /** 载入/切章即与服务端同步，保存状态位常驻基线（不再空白不可见） */
  function syncSavedBaseline() {
    lastSavedAt.value = new Date()
    if (saveState.value !== 'saving') saveState.value = 'idle'
  }

  function enqueueSave(task: () => Promise<unknown>): Promise<unknown> {
    const next = saveChain.then(task, task)
    saveChain = next.catch(() => undefined)
    return next
  }

  /** 保存当前稿纸快照；返回是否成功。手动/自动/切章/离开/采纳共用。 */
  async function persistCurrent(): Promise<boolean> {
    const chapter = currentChapter.value
    const paper = paperRef.value
    if (!chapter?.id || !paper) return false
    const seq = changeSeq
    const doc = paper.getDoc() ?? { type: 'doc', content: [] }
    const title = chapterTitle.value.trim() || `第${chapter.number ?? '?'}章`
    // 与新建弹窗、章节树保持同一字数口径（Tiptap CharacterCount 会多算标点）
    const wordCount = countWords(tiptapDocToPlainText(doc))
    const chapterId = chapter.id
    saveState.value = 'saving'
    lastSaveError.value = ''
    try {
      await enqueueSave(() => chapters.save({ id: chapterId, title, wordCount, content: doc }))
      lastSavedAt.value = new Date()
      // 保存成功才重新武装失败提示：持续失败时不反复打扰（顶栏状态常驻提示）
      autoSaveErrorNotified = false
      if (seq === changeSeq && currentChapter.value?.id === chapterId) {
        dirty.value = false
        saveState.value = 'saved'
        clearAutoSaveTimer()
      } else {
        // 保存期间又有新改动：保持脏标记并重新计时
        saveState.value = 'idle'
        scheduleAutoSave()
      }
      return true
    } catch (err) {
      lastSaveError.value = err instanceof Error ? err.message : ''
      saveState.value = 'error'
      return false
    }
  }

  /** 30 秒无改动自动落库；失败只提示一次，避免打断写作 */
  async function runAutoSave() {
    autoSaveTimer = null
    if (!dirty.value) return
    if (chapters.saving.value) {
      scheduleAutoSave(5_000)
      return
    }
    const ok = await persistCurrent()
    if (!ok && !autoSaveErrorNotified) {
      autoSaveErrorNotified = true
      toast.error('自动保存失败', '内容仍在稿纸，请检查网络后按 Ctrl+S 重试')
    }
  }

  /** 手动保存（按钮 / Ctrl+S / 发布前）：带明确反馈。返回是否成功，发布流程据此决定是否继续。 */
  async function saveDraft(): Promise<boolean> {
    if (!currentChapter.value?.id || !paperRef.value) {
      toast.warning('请先选择或创建章节')
      return false
    }
    const ok = await persistCurrent()
    if (ok) toast.success('草稿已保存', '章节定稿后 Wiki 正典会异步沉淀，可在 Wiki 页查看')
    else toast.error('保存失败', lastSaveError.value || undefined)
    return ok
  }

  async function handleSave() {
    await saveDraft()
  }

  /**
   * 采纳 AI 结果后自动落库：续写/润色/审校/整稿均复用。
   * 失败只在提示层告知，稿纸内容保留，可 Ctrl+S 重试。
   */
  async function persistAdopted(label: string): Promise<void> {
    const chapter = currentChapter.value
    const chapterId = chapter?.id
    if (!chapterId || !paperRef.value) return
    // 在入队前抓取快照：若保存排队期间用户切章，也不会把新章正文写到旧章
    const doc = paperRef.value.getDoc() ?? { type: 'doc', content: [] }
    const title = chapterTitle.value.trim() || `第${chapter?.number ?? '?'}章`
    const wordCount = countWords(tiptapDocToPlainText(doc))
    try {
      await enqueueSave(() => chapters.save({ id: chapterId, title, wordCount, content: doc }))
      if (currentChapter.value?.id === chapterId) {
        dirty.value = false
        lastSavedAt.value = new Date()
        saveState.value = 'saved'
        clearAutoSaveTimer()
      }
      toast.success(`${label}已写入并自动保存`)
    } catch {
      toast.error(`${label}自动保存失败`, '内容仍在稿纸，请按 Ctrl+S 重试')
    }
  }

  /* ---------------- 发布 ---------------- */

  const publishing = ref(false)
  const publishDialogOpen = ref(false)
  const publishCandidates = ref<(ChapterPublishVersion & { title: string; number?: number })[]>([])
  const selectedPublishIds = ref<number[]>([])

  async function handlePublish() {
    const currentId = currentChapter.value?.id
    publishing.value = true
    try {
      if (!(await saveDraft())) return
      publishCandidates.value = chapters.chapters.value.flatMap((chapter) => {
        const text = tiptapDocToPlainText(sanitizeTiptapContent(chapter.content))
        if (!chapter.id || !chapter.contentRevision || !text.replace(/[\u0085\u200b]/g, '').trim()) return []
        return [{
          chapterId: chapter.id,
          contentRevision: chapter.contentRevision,
          title: chapter.title || '未命名章节',
          number: chapter.number,
        }]
      })
      if (!publishCandidates.value.length) {
        toast.warning('没有可发布的章节', '请先保存至少一章正文')
        return
      }
      selectedPublishIds.value = publishCandidates.value
        .filter((chapter) => chapter.chapterId === currentId).map((chapter) => chapter.chapterId)
      publishDialogOpen.value = true
    } finally {
      publishing.value = false
    }
  }

  async function confirmPublish() {
    const selection = publishCandidates.value
      .filter(({ chapterId }) => selectedPublishIds.value.includes(chapterId))
      .map(({ chapterId, contentRevision }) => ({ chapterId, contentRevision }))
    if (publishing.value || !selection.length) return
    publishing.value = true
    try {
      await publishBook(bookId, selection)
      publishDialogOpen.value = false
      toast.success('作品已发布', `已发布 ${selection.length} 章`)
      void loadBook()
      // 刷新章节列表的 publishedTime：否则刚发布章节的菜单仍显示可删（服务端仍拦截，仅展示不一致）
      void chapters.loadAll()
    } catch (err) {
      toast.error('发布失败', err instanceof Error ? err.message : undefined)
    } finally {
      publishing.value = false
    }
  }

  return {
    dirty,
    saveState,
    lastSavedAt,
    lastSaveError,
    saveHint,
    clearAutoSaveTimer,
    markDirty,
    resetDirty,
    syncSavedBaseline,
    persistCurrent,
    saveDraft,
    handleSave,
    persistAdopted,
    publishing,
    publishDialogOpen,
    publishCandidates,
    selectedPublishIds,
    handlePublish,
    confirmPublish,
  }
}
