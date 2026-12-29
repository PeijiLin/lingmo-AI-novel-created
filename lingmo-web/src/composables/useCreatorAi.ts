/**
 * 创作台 AI 流水线（朱批闭环）与待采纳朱批持久化。
 *
 * 从 CreatorView 抽出：四档参数、运行/采纳/放弃、审校全章替换确认、
 * 对照信息与锚点定位、按章去抖落盘（DEF-07）。数据流与接口调用保持不变。
 */
import { computed, onBeforeUnmount, reactive, ref, watch, type Ref } from 'vue'
import type { BookInfoVo, ChapterDraft, CreationMode } from '@/api/types'
import type { useChapters } from '@/composables/useChapters'
import { useAiCreation, type AiAction, type RunChannel, type VermilionNote as VermilionNoteData } from '@/composables/useAiCreation'
import { useToast } from '@/composables/useToast'
import { explainAiError } from '@/utils/aiError'
import { textToTiptapDoc } from '@/utils/tiptap'
import { playSound, unlockSound } from '@/utils/sound'
import { parsePositiveInt } from '@/utils/validation'
import { loadCreatorPrefs, saveCreatorPrefs } from '@/utils/creatorPrefs'
import { clearPendingNotes, loadPendingNotes, savePendingNotes } from '@/utils/pendingNotes'
import { withAuthorDirective } from '@/utils/chapterHitl'
import type DraftPaper from '@/components/base/DraftPaper.vue'
import type { NoteDiffInfo } from '@/components/base/VermilionNote.vue'

interface UseCreatorAiOptions {
  bookId: number
  book: Ref<BookInfoVo | null>
  chapters: ReturnType<typeof useChapters>
  currentChapter: Ref<ChapterDraft | null>
  paperRef: Ref<InstanceType<typeof DraftPaper> | null>
  dirty: Ref<boolean>
  persistAdopted: (label: string) => Promise<void>
  applyChapter: (chapter: ChapterDraft | null) => void
}

export function useCreatorAi(options: UseCreatorAiOptions) {
  const { bookId, book, chapters, currentChapter, paperRef, dirty, persistAdopted, applyChapter } = options
  const toast = useToast()
  const ai = useAiCreation()

  /* ---------------- DEF-07：待采纳朱批持久化（刷新后可恢复采纳/放弃） ---------------- */

  /** 本章会话内已恢复过的章节：避免切章往返时重复注入 */
  const restoredChapters = new Set<number>()
  let pendingNoteSyncTimer: ReturnType<typeof setTimeout> | null = null

  /** 把当前待采纳朱批按各自章节落盘；当前章无待采纳时清空该章存储 */
  function syncPendingNotes() {
    const pending = ai.notes.filter((n) => n.status === 'ready' && n.text && n.key && n.bookId && n.chapterId)
    const groups = new Map<number, typeof pending>()
    for (const note of pending) {
      const list = groups.get(note.chapterId!) ?? []
      list.push(note)
      groups.set(note.chapterId!, list)
    }
    const currentId = currentChapter.value?.id
    if (currentId && !groups.has(currentId)) {
      clearPendingNotes(bookId, currentId)
    }
    for (const [chapterId, list] of groups) {
      savePendingNotes(bookId, chapterId, list.map((n) => ({
        key: n.key!,
        kind: n.kind,
        label: n.label,
        text: n.text,
        anchorPos: n.anchorPos,
        draft: n.draft,
        savedAt: Date.now(),
      })))
    }
  }

  /** 进入章节时恢复该章持久化的待采纳朱批（按 key 去重） */
  function restorePendingNotes(chapterId: number) {
    if (restoredChapters.has(chapterId)) return
    restoredChapters.add(chapterId)
    const records = loadPendingNotes(bookId, chapterId)
    if (records.length) {
      // 存储按「书:章」分键，身份即键本身：恢复时补全 bookId/chapterId
      ai.restoreNotes(records.map((r) => ({ ...r, bookId, chapterId })))
      toast.success('已恢复待采纳朱批', `共 ${records.length} 条，可继续采纳或放弃（润色稿因选区失效将附于章末）`)
    }
  }

  // 朱批状态高频变更（流式），拖 500ms 去抖落盘；采纳/放弃后自动改写/清空对应章存储
  watch(ai.notes, () => {
    if (pendingNoteSyncTimer) clearTimeout(pendingNoteSyncTimer)
    pendingNoteSyncTimer = setTimeout(syncPendingNotes, 500)
  }, { deep: true })

  /** 切章：清掉上一章朱批状态（锚点是 ProseMirror 位置，跨章无意义）并恢复本章待采纳朱批 */
  function onChapterChanged(chapter: ChapterDraft | null, previous: ChapterDraft | null) {
    if (chapter?.id !== previous?.id && !ai.state.running) {
      ai.clearFinishedNotes()
      polishRanges.clear()
    }
    if (chapter?.id) restorePendingNotes(chapter.id)
  }

  onBeforeUnmount(() => {
    // DEF-07：离开创作台前把在途的去抖落盘立即冲刷，避免最后 500ms 的状态丢失
    if (pendingNoteSyncTimer) {
      clearTimeout(pendingNoteSyncTimer)
      pendingNoteSyncTimer = null
      syncPendingNotes()
    }
  })

  /* ---------------- 四档参数与选区 ---------------- */

  const creatorPrefs = loadCreatorPrefs()
  const mode = ref<CreationMode>(creatorPrefs.mode)
  const maxRewriteRounds = ref<string>(creatorPrefs.maxRewriteRounds)
  const channel = ref<RunChannel>(creatorPrefs.channel)
  const action = ref<AiAction>('续写')
  const targetWordCount = ref('')
  const pov = ref('')

  watch([mode, maxRewriteRounds, channel], ([m, rounds, c]) => {
    saveCreatorPrefs({ mode: m, maxRewriteRounds: rounds, channel: c })
  })

  const selection = reactive({ from: 0, to: 0, empty: true, text: '' })
  const hasSelection = computed(() => !selection.empty && selection.text.trim().length > 0)

  /** 润色朱批的原选区（采纳时替换用；运行期间选区可能漂移） */
  const polishRanges = new Map<number, { from: number; to: number }>()

  /* ---------------- 运行 ---------------- */

  function buildRequest(act: AiAction, forceMode?: CreationMode, directive?: string) {
    const paper = paperRef.value
    const plain = paper?.getPlainText() ?? ''
    let userInput = ''
    let creationType = '续写'
    let anchorPos = 0
    let label = ''

    if (act === '续写') {
      userInput = plain || '（本章尚无内容，请自由开篇）'
      creationType = '续写'
      anchorPos = paper?.getEndPos() ?? 0
      label = '本章末尾'
    } else if (act === '润色') {
      userInput = selection.text
      creationType = '润色'
      anchorPos = selection.from
      label = `选中 ${selection.text.length} 字`
    } else {
      userInput = plain || '（本章尚无内容）'
      creationType = '润色' // 审校经 REFINED+ 管道产出修订稿
      anchorPos = 0
      label = '全章审校'
    }

    // 审校强制 REFINED 及以上（面板会同步显示校正后模式）；限流降级重试可强制 FAST
    const effectiveMode: CreationMode =
      act === '审校' && (mode.value === 'FAST' || mode.value === 'STANDARD') ? 'REFINED' : mode.value
    const finalMode = forceMode ?? effectiveMode
    const trimmedDirective = directive?.trim()

    return {
      request: {
        bookId,
        chapterId: currentChapter.value?.id,
        // F4：请求 title 语义是书名，章名随 outline.chapterTitle，不再把章名当书名
        title: book.value?.bookName || undefined,
        userInput,
        creationType,
        mode: finalMode,
        maxRewriteRounds: finalMode === 'FAST' ? undefined : Number(maxRewriteRounds.value),
        targetWordCount: parsePositiveInt(targetWordCount.value),
        pov: pov.value.trim() || undefined,
        authorDirective: trimmedDirective || undefined,
      },
      anchorPos,
      label,
    }
  }

  async function handleRun(act: AiAction, forceMode?: CreationMode, directive?: string) {
    if (targetWordCount.value.trim() && parsePositiveInt(targetWordCount.value) === undefined) {
      toast.warning('目标字数需为正整数')
      return
    }
    if (!currentChapter.value?.id) {
      toast.warning('请先创建章节再唤起 AI')
      return
    }
    if (act === '润色' && !hasSelection.value) {
      toast.warning('请先在稿纸上选中要润色的文字')
      return
    }
    const { request, anchorPos, label } = buildRequest(act, forceMode, directive)
    if (forceMode) {
      toast.toast('已降级为 FAST 重试', { description: '限流/超时场景改用单链路直写，绕开多阶段调用' })
    }
    try {
      const noteId = await runWithNoteCapture(act, request, anchorPos, label)
      // 异步整章任务没有流式朱批卡（noteId 为 -1），不要把 -1 写进润色区间表
      if (channel.value === 'sync') {
        if (act === '润色') polishRanges.set(noteId, { from: selection.from, to: selection.to })
        else polishRanges.delete(noteId)
      }
    } catch (err) {
      // 手动中止不是失败：卷轴已按「停笔」收尾，不再弹红字
      if (ai.state.aborted) return
      toast.error('AI 创作失败', explainAiError(err) ?? (err instanceof Error ? err.message : undefined))
    }
  }

  /** 捕获本次运行的朱批 id（runSync 内部开卡后无回传，这里通过 notes 首位推断） */
  async function runWithNoteCapture(
    act: AiAction,
    request: Parameters<typeof ai.run>[0]['request'],
    anchorPos: number,
    label: string,
  ): Promise<number> {
    const before = new Set(ai.notes.map((n) => n.id))
    await ai.run({
      request,
      action: act,
      anchorPos,
      label,
      channel: channel.value,
      onAsyncCompleted: async () => {
        // 整章任务完成：重载章节（后端已把终稿落库）。
        // 若用户此刻正在手写（未保存），保留稿纸不强制覆盖：终稿已在服务端，可稍后载入。
        await chapters.loadAll()
        const fresh = chapters.chapters.value.find((c) => c.id === request.chapterId)
        if (fresh && !dirty.value) {
          chapters.select(fresh)
          applyChapter(fresh)
        }
        toast.success(
          '整章任务完成',
          fresh && dirty.value
            ? '终稿已落库；检测到你正在编辑本章，已保留当前稿纸'
            : '终稿已生成，请在朱批中采纳；采纳后会自动保存',
        )
      },
    })
    const created = ai.notes.find((n) => !before.has(n.id))
    return created?.id ?? -1
  }

  /* ---------------- 采纳 / 放弃 ---------------- */

  /** 作者判断 HITL：把指令作为一次明确的新修订发起（固定 STANDARD 稳稿，采纳前不改稿） */
  async function handleRevise(authorDirective: string): Promise<boolean> {
    if (!currentChapter.value?.id) {
      toast.warning('请先创建章节再发起修订')
      return false
    }
    if (ai.state.running) {
      toast.warning('创作流水线正在执行中', '稍等当前运行结束再提交作者判断')
      return false
    }
    const { request, anchorPos, label } = buildRequest('审校')
    try {
      await runWithNoteCapture('审校', withAuthorDirective(request, authorDirective), anchorPos, label)
      toast.success('已按你的判断完成修订', '请对照朱批后决定是否采纳；采纳前正文不变')
      return true
    } catch (err) {
      if (ai.state.aborted) return false
      toast.error('修订发起失败', explainAiError(err) ?? (err instanceof Error ? err.message : undefined))
      return false
    }
  }

  async function adoptDraft(text: string) {
    if (!text || !paperRef.value) return
    unlockSound()
    paperRef.value.appendText(text)
    playSound('seal')
    // 应用即落库：不再要求用户额外点保存
    await persistAdopted('AI 整稿')
  }

  const reviewConfirm = ref<{ open: boolean; noteId: number; length: number }>({
    open: false,
    noteId: 0,
    length: 0,
  })

  function closeReviewConfirm() {
    reviewConfirm.value = { open: false, noteId: 0, length: 0 }
  }

  async function handleAdopt(noteId: number) {
    const note = ai.notes.find((n) => n.id === noteId)
    if (!note || note.status === 'adopted') return
    const paper = paperRef.value
    if (!paper) return

    // 审校是全章替换的重操作：先确认（QA #02），可在朱批卡「对照」里先看差异
    if (note.kind === '审校') {
      reviewConfirm.value = { open: true, noteId, length: note.text.length }
      return
    }
    await applyAdopt(note)
  }

  async function confirmReviewAdopt() {
    const { noteId } = reviewConfirm.value
    const note = ai.notes.find((n) => n.id === noteId)
    closeReviewConfirm()
    if (!note) return
    const paper = paperRef.value
    if (!paper) return
    paper.setDoc(textToTiptapDoc(note.text))
    ai.adoptNote(noteId)
    ai.clearFinishedNotes()
    await persistAdopted('审校稿')
  }

  async function applyAdopt(note: VermilionNoteData) {
    const paper = paperRef.value
    if (!paper) return
    let label = '续写'
    if (note.kind === '续写') {
      paper.appendText(note.text)
    } else if (note.kind === '润色') {
      const range = polishRanges.get(note.id)
      if (range) {
        paper.replaceRange(range.from, range.to, note.text)
      } else {
        paper.appendText(note.text)
        toast.warning('原选区已失效，润色稿已附于章末')
      }
      polishRanges.delete(note.id)
      label = '润色稿'
    }
    ai.adoptNote(note.id)
    ai.clearFinishedNotes()
    // 应用即落库：不再要求用户额外点保存
    await persistAdopted(label)
  }

  function handleDismiss(noteId: number) {
    polishRanges.delete(noteId)
    ai.dismissNote(noteId)
    ai.clearFinishedNotes()
  }

  /* ---------------- QA #02：对照信息与锚点定位 ---------------- */

  /** 朱批卡的对照来源：续写看章末、润色看原选区、审校看全章 */
  function diffFor(note: VermilionNoteData): NoteDiffInfo | null {
    const paper = paperRef.value
    if (!paper || note.status === 'streaming' || note.draft) return null
    if (note.kind === '润色') {
      const range = polishRanges.get(note.id)
      return {
        currentLabel: '原选区',
        currentText: range ? paper.textBetween(range.from, range.to) : '（原选区已失效，采纳时将附于章末）',
        newLabel: '润色稿',
        newText: note.text,
      }
    }
    if (note.kind === '续写') {
      return {
        currentLabel: '本章末尾',
        currentText: paper.getPlainText().slice(-300),
        newLabel: '续写稿（新增）',
        newText: note.text,
      }
    }
    return {
      currentLabel: '当前正文',
      currentText: paper.getPlainText(),
      newLabel: '审校稿（全章替换）',
      newText: note.text,
    }
  }

  /** 朱批列表「定位」：滚动到稿纸落点并朱砂闪烁 */
  function handleLocateNote(noteId: number) {
    const note = ai.notes.find((n) => n.id === noteId)
    if (!note) return
    paperRef.value?.scrollToAnchor(note.anchorPos)
  }

  return {
    ai,
    onChapterChanged,
    mode,
    maxRewriteRounds,
    channel,
    action,
    targetWordCount,
    pov,
    selection,
    hasSelection,
    handleRun,
    adoptDraft,
    handleAdopt,
    handleDismiss,
    handleLocateNote,
    diffFor,
    reviewConfirm,
    closeReviewConfirm,
    confirmReviewAdopt,
    handleRevise,
  }
}
