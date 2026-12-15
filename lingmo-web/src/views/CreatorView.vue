<script setup lang="ts">
/**
 * 创作工作台（规范 4.2 核心页 · 重做）
 * 左：章节树 | 中：稿纸（Tiptap + 浮动朱批） | 右：四档流水线面板
 * 朱批语义：续写（章末追加）/ 润色（替换选区）/ 审校（全章修订），
 * 采纳时才真正落笔——审阅过程不污染稿纸。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { Play, Sparkles, Save, Send, History, ShieldCheck, ListTree, Maximize2, Minimize2, BookOpen } from 'lucide-vue-next'
import CreationShell from '@/layouts/CreationShell.vue'
import { Button, Dialog, Sheet } from '@/components/ui'
import ChapterTree from '@/components/base/ChapterTree.vue'
import ChapterCreateDialog from '@/components/base/ChapterCreateDialog.vue'
import ChapterInfoDialog from '@/components/base/ChapterInfoDialog.vue'
import BookEditDialog from '@/components/base/BookEditDialog.vue'
import DraftPaper from '@/components/base/DraftPaper.vue'
import PipelinePanel from '@/components/base/PipelinePanel.vue'
import PipelineRunInspector from '@/components/base/PipelineRunInspector.vue'
import VermilionNote from '@/components/base/VermilionNote.vue'
import ReviewSheet from '@/components/base/ReviewSheet.vue'
import WikiPanel from '@/components/base/WikiPanel.vue'
import DemoMode from '@/components/base/DemoMode.vue'
import { useToast } from '@/composables/useToast'
import { useReviewQueue } from '@/composables/useReviewQueue'
import { explainAiError } from '@/utils/aiError'
import { useChapters } from '@/composables/useChapters'
import type { ChapterDraftInput } from '@/api/chapters'
import { useAiCreation, type AiAction, type RunChannel, type VermilionNote as VermilionNoteData } from '@/composables/useAiCreation'
import { useMotionPreference } from '@/composables/useMotionPreference'
import { getBookInfo, listCategories, publishBook, updateBook, type ChapterPublishVersion } from '@/api/books'
import { toCategorySelectOptions } from '@/utils/categoryOptions'
import { listWikiPages } from '@/api/wiki'
import type { BookInfoVo, ChapterDraft, CreationMode } from '@/api/types'
import { countWords, tiptapDocToPlainText, textToTiptapDoc } from '@/utils/tiptap'
import { sanitizeTiptapContent } from '@/utils/draftText'
import { playSound, unlockSound } from '@/utils/sound'
import { consumePendingContext } from '@/utils/wikiGraphV2'
import { parsePositiveInt } from '@/utils/validation'
import { loadCreatorPrefs, saveCreatorPrefs } from '@/utils/creatorPrefs'
import { clearPendingNotes, loadPendingNotes, savePendingNotes } from '@/utils/pendingNotes'

const route = useRoute()
const router = useRouter()
const toast = useToast()

const bookId = Number(route.params.id)
if (!Number.isFinite(bookId) || bookId <= 0) {
  router.replace('/workbench')
}

/** P1 试点：一键开关动效，便于真实使用时对照体验。 */
const motion = useMotionPreference()

/* ---------------- 书籍与章节 ---------------- */

const book = ref<BookInfoVo | null>(null)
const chapterTitle = ref('')
const chapters = useChapters(bookId)
const paperRef = ref<InstanceType<typeof DraftPaper> | null>(null)
const focusMode = ref(false)

const currentChapter = computed<ChapterDraft | null>(() => chapters.currentChapter.value)

/* ---------------- 自动保存与未保存保护（A1） ---------------- */

/** 停笔 30 秒自动落库；切章/离开前另有强制保存与确认 */
const AUTOSAVE_DELAY_MS = 30_000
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

const canonPageCount = ref(0)

/** 编辑作品弹窗的分类候选（B3）：与工作台同源拉取，失败时为空（不影响其余编辑） */
const editCategoryOptions = ref<Array<{ label: string; value: string }>>([])

async function loadBook() {
  try {
    const [info, pages, categoryGroups] = await Promise.all([
      getBookInfo(bookId),
      listWikiPages(bookId).catch(() => []),
      listCategories().catch(() => null),
    ])
    book.value = info
    editCategoryOptions.value = toCategorySelectOptions(categoryGroups)
    canonPageCount.value = pages.length
  } catch (err) {
    toast.error('作品信息加载失败', err instanceof Error ? err.message : undefined)
  }
}

function applyChapter(chapter: ChapterDraft | null) {
  chapterTitle.value = chapter?.title ?? ''
  // P0-01：历史草稿里可能残留 <!--plot-->/markdown，载入稿纸前兜底清洗
  paperRef.value?.setDoc(sanitizeTiptapContent(chapter?.content ?? { type: 'doc', content: [] }))
  // T18：载入/切章即与服务端同步，保存状态位常驻基线（不再空白不可见）
  if (chapter?.id) {
    lastSavedAt.value = new Date()
    if (saveState.value !== 'saving') saveState.value = 'idle'
  }
}

watch(
  () => chapters.currentChapter.value,
  (chapter, previous) => {
    applyChapter(chapter)
    // 切章时清掉上一章的朱批状态：批注锚点是 ProseMirror 位置，跨章节没有意义。
    if (chapter?.id !== previous?.id && !ai.state.running) {
      ai.clearFinishedNotes()
      polishRanges.clear()
    }
    // DEF-07：进入章节时恢复该章持久化的待采纳朱批
    if (chapter?.id) restorePendingNotes(chapter.id)
  },
)

/* ---------------- 人审待办（延迟拉取，不阻塞创作台首屏） ---------------- */

const review = useReviewQueue(bookId)
const reviewSheetOpen = ref(false)
/** T10 正典抽屉：站内面板不再整页跳走丢编辑上下文，全屏页保留为深链 */
const canonOpen = ref(false)

const pendingReviewCount = computed(() => {
  const counts = review.overview.value?.counts
  if (!counts) return 0
  return (counts.conflict ?? 0) + (counts.assertion ?? 0) + (counts.safety ?? 0) + (counts.unmet ?? 0)
})

/* ---------------- 整书创作（独立工作室页面） ---------------- */

function openBookCreation() {
  router.push(`/creation/${bookId}`)
}

onMounted(async () => {
  await Promise.all([loadBook(), chapters.loadAll()])
  // 溯源入口：/creator/{bookId}?chapter={chapterId} 定位到指定章节
  const requested = Number(route.query.chapter)
  if (Number.isFinite(requested) && requested > 0) {
    const target = chapters.chapters.value.find((c) => c.id === requested)
    if (target) chapters.select(target)
    else toast.warning('未找到指定章节', '已停留在当前章节')
  }
  applyChapter(chapters.currentChapter.value)
  // 旧入口兼容：/creator/{bookId}?wholebook=1 重定向到独立整书工作室
  if (route.query.wholebook === '1') {
    await router.replace(`/creation/${bookId}`)
    return
  }
  // P2 联动写作：来自关系谱的「本章关系上下文」只插入一次
  await nextTick()
  const pending = consumePendingContext()
  if (pending && paperRef.value) {
    paperRef.value.appendText(`\n\n${pending}`)
    toast.success('已带入本章上下文', '来自关系谱的选中关系，已追加到稿末')
  }
})

onMounted(() => {
  const loadReviewBadge = () => {
    void review.load()
  }
  if (typeof window.requestIdleCallback === 'function') {
    window.requestIdleCallback(loadReviewBadge)
  } else {
    window.setTimeout(loadReviewBadge, 2000)
  }
})

/* ---------------- 保存 / 自动保存 / 发布 ---------------- */

const saving = computed(() => chapters.saving.value)
const publishing = ref(false)
const publishDialogOpen = ref(false)
const publishCandidates = ref<(ChapterPublishVersion & { title: string; number?: number })[]>([])
const selectedPublishIds = ref<number[]>([])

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

function onKeydown(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
    e.preventDefault()
    handleSave()
  }
}

/* ---------------- 未保存保护：切章 / 新建 / 离开页面 ---------------- */

type UnsavedChoice = 'save' | 'discard' | 'cancel'
const switchPrompt = reactive<{
  open: boolean
  reason: string
  resolve: ((choice: UnsavedChoice) => void) | null
}>({ open: false, reason: '', resolve: null })

function askUnsaved(reason: string): Promise<UnsavedChoice> {
  return new Promise((resolve) => {
    switchPrompt.open = true
    switchPrompt.reason = reason
    switchPrompt.resolve = resolve
  })
}

function resolveSwitch(choice: UnsavedChoice) {
  const resolve = switchPrompt.resolve
  switchPrompt.open = false
  switchPrompt.resolve = null
  resolve?.(choice)
}

async function selectChapter(chapter: ChapterDraft) {
  if (chapter.id === currentChapter.value?.id) return
  if (!dirty.value) {
    chapters.select(chapter)
    return
  }
  const choice = await askUnsaved(`切换章节「${chapter.title || `第${chapter.number}章`}」`)
  if (choice === 'cancel') return
  if (choice === 'discard') {
    dirty.value = false
    saveState.value = 'idle'
    clearAutoSaveTimer()
    chapters.select(chapter)
    return
  }
  if (!(await persistCurrent())) {
    toast.error('保存失败', '已停留在当前章节，未切换')
    return
  }
  chapters.select(chapter)
}

/** 窄屏抽屉选章：成功切换才收起抽屉（取消/保存失败时保持打开） */
async function selectFromSheet(chapter: ChapterDraft) {
  const previousId = currentChapter.value?.id
  await selectChapter(chapter)
  if (currentChapter.value?.id !== previousId) chapterSheetOpen.value = false
}

onBeforeRouteLeave(async () => {
  if (!dirty.value) return true
  const choice = await askUnsaved('离开创作台')
  if (choice === 'cancel') return false
  if (choice === 'discard') return true
  if (await persistCurrent()) return true
  toast.error('保存失败', '请重试保存，或确认放弃修改后再离开')
  return false
})

function onBeforeUnload(event: BeforeUnloadEvent) {
  if (!dirty.value) return
  event.preventDefault()
  event.returnValue = ''
}

/** 标签页切走时先抢存一把，降低半途关闭的损失 */
function onVisibilityChange() {
  if (document.visibilityState === 'hidden' && dirty.value && !chapters.saving.value) {
    void persistCurrent()
  }
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
  window.addEventListener('beforeunload', onBeforeUnload)
  document.addEventListener('visibilitychange', onVisibilityChange)
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  window.removeEventListener('beforeunload', onBeforeUnload)
  document.removeEventListener('visibilitychange', onVisibilityChange)
  clearAutoSaveTimer()
  // DEF-07：离开创作台前把在途的去抖落盘立即冲刷，避免最后 500ms 的状态丢失
  if (pendingNoteSyncTimer) {
    clearTimeout(pendingNoteSyncTimer)
    pendingNoteSyncTimer = null
    syncPendingNotes()
  }
})

/* ---------------- 章节操作 ---------------- */

const createDialogOpen = ref(false)
const creatingChapter = ref(false)

async function handleCreateChapter() {
  // 新建会切到新章：先把当前未保存内容落库，失败则不打开弹窗
  if (dirty.value && !(await persistCurrent())) {
    toast.error('保存失败', '当前章节内容尚未保存，请重试后再新建')
    return
  }
  createDialogOpen.value = true
}

async function handleCreateConfirm(payload: ChapterDraftInput) {
  creatingChapter.value = true
  try {
    const draft = await chapters.create(payload)
    createDialogOpen.value = false
    dirty.value = false
    saveState.value = 'idle'
    clearAutoSaveTimer()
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

/* ---------------- 删除 / 重排章节（A4） ---------------- */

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
    if (target.id === currentChapter.value?.id) {
      dirty.value = false
      saveState.value = 'idle'
      clearAutoSaveTimer()
    }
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

/* ---------------- AI 流水线（朱批闭环） ---------------- */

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

const creatorPrefs = loadCreatorPrefs()
const mode = ref<CreationMode>(creatorPrefs.mode)
const maxRewriteRounds = ref(creatorPrefs.maxRewriteRounds)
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

function buildRequest(act: AiAction, forceMode?: CreationMode) {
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
    },
    anchorPos,
    label,
  }
}

async function handleRun(act: AiAction, forceMode?: CreationMode) {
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
  const { request, anchorPos, label } = buildRequest(act, forceMode)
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

async function adoptDraft(text: string) {
  if (!text || !paperRef.value) return
  unlockSound()
  paperRef.value.appendText(text)
  playSound('seal')
  // 应用即落库：不再要求用户额外点保存
  await persistAdopted('AI 整稿')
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

const reviewConfirm = ref<{ open: boolean; noteId: number; length: number }>({
  open: false,
  noteId: 0,
  length: 0,
})

async function confirmReviewAdopt() {
  const { noteId } = reviewConfirm.value
  const note = ai.notes.find((n) => n.id === noteId)
  reviewConfirm.value = { open: false, noteId: 0, length: 0 }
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
function diffFor(note: VermilionNoteData): { currentLabel: string; currentText: string; newLabel: string; newText: string } | null {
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

const activeNotes = computed(() => ai.notes.filter((n) => n.status !== 'dismissed'))

/* ---------------- 流水线抽屉与运行详情 ---------------- */

const pipelineSheetOpen = ref(false)
const chapterSheetOpen = ref(false)
const runInspectorOpen = ref(false)
/** T15：运行回放（DemoMode 组件此前未接线入口） */
const replayOpen = ref(false)

/* ---------------- 编辑作品信息（A2，入口在顶栏书名旁） ---------------- */

const bookEditOpen = ref(false)
const bookEditSaving = ref(false)

async function handleBookEditSave(payload: {
  bookId: number
  bookName: string
  bookDesc: string
  workDirection: string | null
  bookStatus: number
  categoryId: number
  tags: string[]
}) {
  bookEditSaving.value = true
  try {
    const updated = await updateBook(payload)
    if (updated) book.value = { ...book.value, ...updated }
    bookEditOpen.value = false
    toast.success('作品信息已更新')
  } catch (err) {
    toast.error('更新失败', err instanceof Error ? err.message : undefined)
  } finally {
    bookEditSaving.value = false
  }
}

/** 封面上传成功（B1）：联动顶栏书籍对象的 picUrl，弹窗不关闭 */
function handleCoverUploaded(payload: { bookId: number; picUrl: string }) {
  if (book.value && payload.bookId === book.value.id) {
    book.value = { ...book.value, picUrl: payload.picUrl }
  }
  toast.success('封面已更新')
}
</script>

<template>
  <CreationShell :book-title="book?.bookName" :focus-mode="focusMode" @back="router.push('/workbench')">
    <template #title>
      <span class="max-w-28 shrink-0 truncate font-book text-sm font-semibold text-ink sm:max-w-64" :title="book?.bookName">{{ book?.bookName || '未命名作品' }}</span>
      <button
        type="button"
        class="ml-1 inline-flex size-6 shrink-0 items-center justify-center rounded-sm text-mist transition-colors hover:bg-paper hover:text-cinnabar focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        aria-label="编辑作品信息"
        data-edit-book
        @click="bookEditOpen = true"
      >
        <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
          <path d="M17 3a2.85 2.83 0 1 1 4 4L7.5 20.5 2 22l1.5-5.5Z" />
        </svg>
      </button>
      <input
        v-model="chapterTitle"
        class="ml-2 min-w-0 flex-1 basis-0 rounded-sm border-none bg-transparent text-xs text-ink-secondary outline-none transition-colors placeholder:text-mist focus:bg-paper focus:px-1.5 focus:ring-1 focus:ring-ink-indigo/30"
        :placeholder="currentChapter ? '章节标题…' : '（尚未选择章节）'"
        aria-label="章节标题"
        @input="markDirty"
      >
      <span
        v-if="saveHint"
        data-save-hint
        class="ml-2 shrink-0 text-[10px] leading-none"
        :class="saveState === 'error' ? 'text-cinnabar' : 'text-mist'"
      >{{ saveHint }}</span>
    </template>

    <template #actions>
      <div class="ml-auto flex max-w-[44vw] min-w-0 items-center gap-1 overflow-x-auto sm:max-w-none [&>*]:shrink-0">
        <!-- 窄屏：章节树抽屉（顶栏空间有限，按钮只留图标） -->
        <Button
          variant="ghost"
          size="sm"
          :class="focusMode ? '' : 'md:hidden'"
          aria-label="章节目录"
          @click="chapterSheetOpen = true"
        >
          <ListTree class="size-3.5" />
          <span class="hidden sm:inline">章节</span>
        </Button>
        <Button
          variant="ghost"
          size="sm"
          :aria-label="focusMode ? '退出专注模式' : '专注模式'"
          :aria-pressed="focusMode"
          @click="focusMode = !focusMode"
        >
          <Minimize2 v-if="focusMode" class="size-3.5 text-cinnabar" />
          <Maximize2 v-else class="size-3.5" />
          <span class="hidden sm:inline">{{ focusMode ? '退出专注' : '专注' }}</span>
        </Button>
        <!-- 正典设定：AI 写作的权威来源 -->
        <Button variant="ghost" size="sm" aria-label="正典设定" title="正典：AI 写作的权威来源（角色、地点与规则档案）" @click="canonOpen = true">
          <span class="hidden sm:inline">正典</span>
        </Button>
        <!-- 整书创作：独立工作室页面（规划/生成/导演） -->
        <Button variant="ghost" size="sm" aria-label="整书创作" @click="openBookCreation">
          <BookOpen class="size-3.5 text-cinnabar" />
          <span class="hidden sm:inline">整书</span>
        </Button>
        <!-- 人审队列：Sheet 内处理，不卸载稿纸 -->
        <Button variant="outline" size="sm" aria-label="人审队列" title="人审：冲突、断言、安全与未达标章节的裁决队列" @click="reviewSheetOpen = true">
          <ShieldCheck class="size-3.5 text-cinnabar" />
          <span class="hidden sm:inline">人审{{ pendingReviewCount ? ` ${pendingReviewCount}` : '' }}</span>
        </Button>
        <!-- 窄屏：唤起流水线抽屉 -->
        <Button variant="outline" size="sm" :class="focusMode ? '' : 'xl:hidden'" aria-label="AI 流水线" @click="pipelineSheetOpen = true">
          <Sparkles class="size-3.5 text-cinnabar" />
          <span class="hidden sm:inline">流水线</span>
        </Button>
        <Button variant="outline" size="sm" class="max-sm:order-first" aria-label="保存草稿" :loading="saving" @click="handleSave">
          <Save class="size-3.5" />
          <span class="hidden sm:inline">保存草稿</span>
        </Button>
        <Button variant="cinnabar" size="sm" class="max-sm:order-first" aria-label="发布" :loading="publishing" :disabled="saving" @click="handlePublish">
          <Send class="size-3.5" />
          <span class="hidden sm:inline">发布</span>
        </Button>
      </div>
    </template>

    <template #left>
      <ChapterTree
        :chapters="chapters.chapters.value"
        :current-id="currentChapter?.id"
        :loading="chapters.loading.value"
        @select="selectChapter"
        @create="handleCreateChapter"
        @info="openInfo"
        @delete="openDelete"
        @reorder="handleReorder"
      />
    </template>

    <!-- 中央稿纸：朱批浮层 + 采纳/放弃 -->
    <DraftPaper
      ref="paperRef"
      :notes="ai.notes"
      margin-notes
      @change="markDirty"
      @word-count-change="onWordCountChange"
      @selection-change="Object.assign(selection, $event)"
      @adopt="handleAdopt"
      @dismiss="handleDismiss"
    />

    <template #right>
      <div class="flex h-full min-h-0 flex-col">
        <header class="flex shrink-0 items-center gap-2 border-b border-mist-line px-4 py-3">
          <Sparkles class="size-4 text-cinnabar" />
          <h2 class="font-book text-sm font-semibold text-ink">AI 流水线</h2>
          <button
            v-if="canonPageCount === 0"
            type="button"
            class="ml-1 text-[10px] text-cinnabar hover:underline"
            title="未加载任何 Wiki 正典设定，AI 可能自由发挥"
            @click="canonOpen = true"
          >
            未加载正典设定 · 去补充
          </button>
          <Button
            variant="ghost"
            size="sm"
            class="ml-auto"
            :aria-pressed="motion.enabled.value"
            :title="motion.enabled.value ? '关闭动效' : '开启动效'"
            @click="motion.toggle()"
          >
            <Sparkles class="size-3.5" />
            动效{{ motion.enabled.value ? '开' : '关' }}
          </Button>
          <Button
            v-if="ai.state.taskId"
            variant="ghost"
            size="sm"
            @click="runInspectorOpen = true"
          >
            <History class="size-3.5" />
            运行详情
          </Button>
          <Button
            v-if="ai.state.taskId"
            variant="ghost"
            size="sm"
            title="回放：逐步重看本次 AI 运行各阶段的产出"
            @click="replayOpen = true"
          >
            <Play class="size-3.5" />
            回放
          </Button>
        </header>
        <PipelinePanel
          v-model:mode="mode"
          v-model:max-rewrite-rounds="maxRewriteRounds"
          v-model:channel="channel"
          v-model:action="action"
          v-model:target-word-count="targetWordCount"
          v-model:pov="pov"
          :state="ai.state"
          :has-selection="hasSelection"
          :notes="ai.notes"
          :diff-for="diffFor"
          @run="handleRun"
          @abort="ai.abort"
          @adopt-draft="adoptDraft"
          @adopt-note="handleAdopt"
          @dismiss-note="handleDismiss"
          @locate-note="handleLocateNote"
        />
      </div>
    </template>
  </CreationShell>

  <!-- 新建章节：章名 / 简介 / 正文三要素 -->
  <ChapterCreateDialog
    :open="createDialogOpen"
    :book-id="bookId"
    :book-name="book?.bookName"
    :next-number="chapters.nextNumber()"
    :creating="creatingChapter"
    @update:open="createDialogOpen = $event"
    @create="handleCreateConfirm"
  />

  <!-- 章节信息：仅标题 + 简介，不带正文 -->
  <ChapterInfoDialog
    :open="!!infoTarget"
    :chapter="infoTarget"
    :saving="chapters.saving.value"
    @update:open="(v) => !v && (infoTarget = null)"
    @save="confirmInfo"
  />

  <!-- 删除章节确认（A4）：物理删除草稿、不可恢复，二次确认 -->
  <Dialog
    :open="!!deleteTarget"
    title="删除章节"
    width="sm"
    @update:open="(v) => !v && (deleteTarget = null)"
  >
    <p class="text-sm leading-6 text-ink-secondary">
      确定删除章节<strong class="text-ink">「{{ deleteTarget?.title || `第${deleteTarget?.number}章` }}」</strong>吗？
    </p>
    <p class="mt-2 rounded-md border border-cinnabar/30 bg-cinnabar/8 px-3 py-2 text-xs leading-5 text-ink">
      删除后该章节草稿将不可恢复，其余章节章号保持不变（会出现跳号）。已发布的章节无法在此删除。
    </p>
    <template #footer>
      <Button variant="ghost" :disabled="deletingChapter" @click="deleteTarget = null">取消</Button>
      <Button variant="cinnabar" :loading="deletingChapter" data-confirm-delete-chapter @click="confirmDeleteChapter">
        确认删除
      </Button>
    </template>
  </Dialog>

  <!-- 窄屏：流水线 + 朱批抽屉 -->
  <Sheet v-model:open="pipelineSheetOpen" title="AI 流水线与朱批" width-class="w-[min(92vw,22rem)]">
    <PipelinePanel
      v-model:mode="mode"
      v-model:max-rewrite-rounds="maxRewriteRounds"
      v-model:channel="channel"
      v-model:action="action"
      v-model:target-word-count="targetWordCount"
      v-model:pov="pov"
      :state="ai.state"
      :has-selection="hasSelection"
      :notes="ai.notes"
      :diff-for="diffFor"
      @run="(a, m) => { pipelineSheetOpen = false; handleRun(a, m) }"
      @abort="ai.abort"
      @adopt-draft="adoptDraft"
      @adopt-note="handleAdopt"
      @dismiss-note="handleDismiss"
      @locate-note="handleLocateNote"
    />
    <section v-if="activeNotes.length" class="mt-4" aria-label="朱批列表">
      <h3 class="font-book text-sm font-semibold text-ink">朱批（{{ activeNotes.length }}）</h3>
      <div class="mt-2 space-y-2">
        <VermilionNote
          v-for="note in activeNotes"
          :key="note.id"
          :note="note"
          :diff="diffFor(note)"
          show-locate
          @adopt="handleAdopt"
          @dismiss="handleDismiss"
          @locate="handleLocateNote"
        />
      </div>
    </section>
  </Sheet>

  <!-- 窄屏：章节目录抽屉（宽屏由 CreationShell 左栏直接展示） -->
  <Sheet v-model:open="chapterSheetOpen" title="章节目录" width-class="w-[min(92vw,22rem)]">
    <ChapterTree
      :chapters="chapters.chapters.value"
      :current-id="currentChapter?.id"
      :loading="chapters.loading.value"
      @select="selectFromSheet"
      @create="handleCreateChapter"
      @info="openInfo"
      @delete="openDelete"
      @reorder="handleReorder"
    />
  </Sheet>

  <!-- 运行详情：节点与阶段产物概览 -->
  <PipelineRunInspector v-model:open="runInspectorOpen" :run-id="ai.state.taskId" />

  <!-- 运行回放（T15）：逐步重看本次运行各阶段产物 -->
  <Sheet v-model:open="replayOpen" title="运行回放" width-class="w-[min(96vw,56rem)]">
    <DemoMode v-if="replayOpen" :run-id="ai.state.taskId" @exit="replayOpen = false" />
  </Sheet>

  <!-- 人审抽屉：保留稿纸编辑态 -->
  <ReviewSheet v-model:open="reviewSheetOpen" :book-id="bookId" />

  <!-- 正典抽屉（T10）：站内面板不丢编辑上下文，全屏页保留为深链 -->
  <Sheet v-model:open="canonOpen" title="正典设定" width-class="w-[min(96vw,64rem)]">
    <div class="h-full min-h-0">
      <WikiPanel v-if="canonOpen" :book-id="bookId" />
    </div>
    <template #footer>
      <Button variant="ghost" size="sm" @click="router.push(`/wiki/${bookId}`)">全屏打开</Button>
      <Button variant="outline" size="sm" @click="canonOpen = false">关闭</Button>
    </template>
  </Sheet>

  <!-- 编辑作品信息（A2）：入口在顶栏书名旁 -->
  <BookEditDialog
    :open="bookEditOpen"
    :book="book"
    :saving="bookEditSaving"
    :category-options="editCategoryOptions"
    @update:open="bookEditOpen = $event"
    @save="handleBookEditSave"
    @cover-uploaded="handleCoverUploaded"
  />


  <Dialog
    :open="publishDialogOpen"
    title="选择发布章节"
    :description="book?.picUrl
      ? '勾选要公开的章节。其他章节保留原有发布状态。'
      : '勾选要公开的章节。其他章节保留原有发布状态。本书尚无封面，将以竖排书名书封展示，可在编辑作品中补上传封面。'"
    @update:open="(open) => !publishing && (publishDialogOpen = open)"
  >
    <fieldset class="max-h-[50vh] space-y-2 overflow-y-auto" :disabled="publishing">
      <label v-for="chapter in publishCandidates" :key="chapter.chapterId" class="flex items-center gap-3 py-2">
        <input v-model="selectedPublishIds" type="checkbox" :value="chapter.chapterId" />
        <span>第 {{ chapter.number }} 章 · {{ chapter.title }}</span>
      </label>
    </fieldset>
    <template #footer>
      <Button variant="ghost" :disabled="publishing" @click="publishDialogOpen = false">取消</Button>
      <Button
        variant="cinnabar"
        aria-label="确认发布"
        :disabled="selectedPublishIds.length === 0"
        :loading="publishing"
        @click="confirmPublish"
      >
        发布 {{ selectedPublishIds.length }} 章
      </Button>
    </template>
  </Dialog>

  <!-- 审校稿采纳确认：全章替换是重操作，先确认（QA #02） -->
  <Dialog
    :open="reviewConfirm.open"
    title="采纳审校稿"
    width="sm"
    @update:open="(v) => !v && (reviewConfirm.open = false)"
  >
    <p class="text-sm leading-6 text-ink-secondary">
      将以审校稿<strong class="text-ink">全章替换</strong>当前正文（{{ reviewConfirm.length }} 字）。
      建议先在朱批卡里「对照」确认差异；替换后会自动保存，如需回退可在稿纸撤销后再次保存。
    </p>
    <template #footer>
      <Button variant="ghost" @click="reviewConfirm.open = false">取消</Button>
      <Button variant="cinnabar" data-confirm-review-adopt @click="confirmReviewAdopt">替换全章</Button>
    </template>
  </Dialog>

  <!-- 未保存保护：切章/离开前确认（A1） -->
  <Dialog
    :open="switchPrompt.open"
    title="当前章节尚未保存"
    width="sm"
    @update:open="(v) => !v && resolveSwitch('cancel')"
  >
    <p class="text-sm leading-6 text-ink-secondary">
      {{ switchPrompt.reason }}前，检测到未保存的修改。保存后继续，还是放弃这些修改？
    </p>
    <template #footer>
      <Button variant="ghost" data-unsaved-cancel @click="resolveSwitch('cancel')">留在这里</Button>
      <Button variant="outline" data-unsaved-discard @click="resolveSwitch('discard')">放弃修改</Button>
      <Button variant="cinnabar" data-unsaved-save @click="resolveSwitch('save')">保存并继续</Button>
    </template>
  </Dialog>
</template>
