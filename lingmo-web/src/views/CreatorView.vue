<script setup lang="ts">
/**
 * 创作工作台（规范 4.2 核心页 · 纸墨 2.0）
 * 左：章节树 | 中：稿纸（Tiptap + 浮动朱批） | 右：四档流水线面板
 * 顶栏、发布弹窗、弹层群与保存/发布逻辑分别拆至 CreatorTopBar / PublishDialog /
 * CreatorOverlays / useChapterPublish，本文件保留数据流与事件编排。
 * 朱批语义：续写（章末追加）/ 润色（替换选区）/ 审校（全章修订），
 * 采纳时才真正落笔——审阅过程不污染稿纸。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { History, PanelRightClose, PanelRightOpen, Play, Sparkles } from 'lucide-vue-next'
import CreationShell from '@/layouts/CreationShell.vue'
import { Button } from '@/components/ui'
import ChapterTree from '@/components/base/ChapterTree.vue'
import DraftPaper from '@/components/base/DraftPaper.vue'
import PipelinePanel from '@/components/base/PipelinePanel.vue'
import CreatorTopBar from '@/components/creator/CreatorTopBar.vue'
import PublishDialog from '@/components/creator/PublishDialog.vue'
import CreatorOverlays from '@/components/creator/CreatorOverlays.vue'
import { useToast } from '@/composables/useToast'
import { useReviewQueue } from '@/composables/useReviewQueue'
import { useChapters } from '@/composables/useChapters'
import { useMotionPreference } from '@/composables/useMotionPreference'
import { useChapterPublish } from '@/composables/useChapterPublish'
import { useCreatorAi } from '@/composables/useCreatorAi'
import { useUnsavedGuard } from '@/composables/useUnsavedGuard'
import { useChapterOps } from '@/composables/useChapterOps'
import { getBookInfo, listCategories, updateBook } from '@/api/books'
import { toCategorySelectOptions } from '@/utils/categoryOptions'
import { listWikiPages } from '@/api/wiki'
import type { BookInfoVo, ChapterDraft } from '@/api/types'
import { sanitizeTiptapContent } from '@/utils/draftText'
import { consumePendingContext } from '@/utils/wikiGraphV2'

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
/** 1024–1279px 右栏默认折叠为图标条；≥1280 默认展开 */
const pipelineCollapsed = ref(typeof window !== 'undefined' && window.innerWidth < 1280)

const currentChapter = computed<ChapterDraft | null>(() => chapters.currentChapter.value)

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

/* ---------------- 自动保存与发布（useChapterPublish） ---------------- */

const {
  dirty,
  saveState,
  saveHint,
  clearAutoSaveTimer,
  markDirty,
  resetDirty,
  syncSavedBaseline,
  persistCurrent,
  handleSave,
  persistAdopted,
  publishing,
  publishDialogOpen,
  publishCandidates,
  selectedPublishIds,
  handlePublish,
  confirmPublish,
} = useChapterPublish({ bookId, chapters, chapterTitle, paperRef, loadBook })

function applyChapter(chapter: ChapterDraft | null) {
  chapterTitle.value = chapter?.title ?? ''
  // P0-01：历史草稿里可能残留 <!--plot-->/markdown，载入稿纸前兜底清洗
  paperRef.value?.setDoc(sanitizeTiptapContent(chapter?.content ?? { type: 'doc', content: [] }))
  // T18：载入/切章即与服务端同步，保存状态位常驻基线（不再空白不可见）
  if (chapter?.id) syncSavedBaseline()
}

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

/* ---------------- 未保存保护：切章 / 新建 / 离开页面 ---------------- */

const { switchPrompt, askUnsaved, resolveSwitch } = useUnsavedGuard({
  dirty,
  saving: chapters.saving,
  persistCurrent,
})

async function selectChapter(chapter: ChapterDraft) {
  if (chapter.id === currentChapter.value?.id) return
  if (!dirty.value) {
    chapters.select(chapter)
    return
  }
  const choice = await askUnsaved(`切换章节「${chapter.title || `第${chapter.number}章`}」`)
  if (choice === 'cancel') return
  if (choice === 'discard') {
    resetDirty()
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

function onKeydown(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
    e.preventDefault()
    handleSave()
  }
}

onMounted(() => {
  window.addEventListener('keydown', onKeydown)
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKeydown)
  clearAutoSaveTimer()
})

/* ---------------- 章节操作 ---------------- */

const chapterSheetOpen = ref(false)

const {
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
} = useChapterOps({
  chapters,
  currentChapter,
  chapterTitle,
  chapterSheetOpen,
  dirty,
  persistCurrent,
  resetDirty,
})

/* ---------------- AI 流水线（朱批闭环）与朱批持久化 ---------------- */

const {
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
} = useCreatorAi({
  bookId,
  book,
  chapters,
  currentChapter,
  paperRef,
  dirty,
  persistAdopted,
  applyChapter,
})

watch(
  () => chapters.currentChapter.value,
  (chapter, previous) => {
    applyChapter(chapter)
    onChapterChanged(chapter, previous)
  },
)

const pipelineSheetOpen = ref(false)
const runInspectorOpen = ref(false)
/** T15：运行回放（DemoMode 组件此前未接线入口） */
const replayOpen = ref(false)

/* ---------------- 编辑作品信息（A2，入口在顶栏「更多」菜单） ---------------- */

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
  <CreationShell
    :book-title="book?.bookName"
    :focus-mode="focusMode"
    :right-collapsed="pipelineCollapsed"
    @back="router.push('/workbench')"
  >
    <template #header>
      <CreatorTopBar
        v-model:chapter-title="chapterTitle"
        :book-title="book?.bookName"
        :has-chapter="!!currentChapter"
        :save-hint="saveHint"
        :save-state="saveState"
        :saving="chapters.saving.value"
        :publishing="publishing"
        :focus-mode="focusMode"
        :pending-review-count="pendingReviewCount"
        @back="router.push('/workbench')"
        @mark-dirty="markDirty"
        @toggle-focus="focusMode = !focusMode"
        @publish="handlePublish"
        @save="handleSave"
        @open-chapters="chapterSheetOpen = true"
        @edit-book="bookEditOpen = true"
        @open-canon="canonOpen = true"
        @open-creation="openBookCreation"
        @open-review="reviewSheetOpen = true"
        @open-pipeline="pipelineSheetOpen = true"
      />
    </template>

    <template #left>
      <ChapterTree
        :chapters="chapters.chapters.value"
        :current-id="currentChapter?.id"
        :loading="chapters.loading.value"
        @select="selectChapter"
        @create="handleCreateBlank"
        @create-ai="handleCreateChapter"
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
      <div class="flex h-full min-h-0 w-full">
        <!-- 折叠态：窄图标条（1024–1279px 默认） -->
        <div v-show="pipelineCollapsed" class="flex w-full flex-col items-center gap-1 py-2" aria-label="流水线折叠栏">
          <Button variant="ghost" size="icon-sm" aria-label="展开流水线" title="展开流水线" @click="pipelineCollapsed = false">
            <PanelRightOpen class="size-4" />
          </Button>
          <Button variant="ghost" size="icon-sm" aria-label="展开 AI 流水线" title="AI 流水线" @click="pipelineCollapsed = false">
            <Sparkles class="size-4 text-cinnabar" />
          </Button>
          <Button v-if="ai.state.taskId" variant="ghost" size="icon-sm" aria-label="运行详情" title="运行详情" @click="runInspectorOpen = true">
            <History class="size-4" />
          </Button>
          <Button v-if="ai.state.taskId" variant="ghost" size="icon-sm" aria-label="回放" title="回放" @click="replayOpen = true">
            <Play class="size-4" />
          </Button>
        </div>

        <!-- 展开态：流水线面板 -->
        <div v-show="!pipelineCollapsed" class="flex min-h-0 min-w-0 flex-1 flex-col">
          <header class="flex shrink-0 items-center gap-2 border-b border-mist-line px-4 py-3">
            <Sparkles class="size-4 shrink-0 text-cinnabar" />
            <h2 class="shrink-0 font-book text-sm font-semibold text-ink">AI 流水线</h2>
            <button
              v-if="canonPageCount === 0"
              type="button"
              class="ml-1 text-caption text-cinnabar hover:underline"
              title="未加载任何 Wiki 正典设定，AI 可能自由发挥"
              @click="canonOpen = true"
            >
              未加载正典设定 · 去补充
            </button>
            <div class="ml-auto flex items-center gap-0.5">
              <Button
                variant="ghost"
                size="sm"
                :aria-pressed="motion.enabled.value"
                :title="motion.enabled.value ? '关闭动效' : '开启动效'"
                @click="motion.toggle()"
              >
                <Sparkles class="size-3.5" />
                动效{{ motion.enabled.value ? '开' : '关' }}
              </Button>
              <Button v-if="ai.state.taskId" variant="ghost" size="sm" @click="runInspectorOpen = true">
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
              <Button variant="ghost" size="icon-sm" aria-label="收起流水线" title="收起流水线" @click="pipelineCollapsed = true">
                <PanelRightClose class="size-4" />
              </Button>
            </div>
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
      </div>
    </template>
  </CreationShell>

  <PublishDialog
    v-model:open="publishDialogOpen"
    v-model:selected-ids="selectedPublishIds"
    :has-cover="!!book?.picUrl"
    :publishing="publishing"
    :candidates="publishCandidates"
    @confirm="confirmPublish"
  />

  <CreatorOverlays
    v-model:create-dialog-open="createDialogOpen"
    v-model:chapter-sheet-open="chapterSheetOpen"
    v-model:pipeline-sheet-open="pipelineSheetOpen"
    v-model:run-inspector-open="runInspectorOpen"
    v-model:replay-open="replayOpen"
    v-model:review-sheet-open="reviewSheetOpen"
    v-model:canon-open="canonOpen"
    v-model:book-edit-open="bookEditOpen"
    v-model:info-target="infoTarget"
    v-model:delete-target="deleteTarget"
    v-model:mode="mode"
    v-model:max-rewrite-rounds="maxRewriteRounds"
    v-model:channel="channel"
    v-model:action="action"
    v-model:target-word-count="targetWordCount"
    v-model:pov="pov"
    :book-id="bookId"
    :book="book"
    :chapters-list="chapters.chapters.value"
    :current-chapter-id="currentChapter?.id"
    :chapters-loading="chapters.loading.value"
    :chapters-saving="chapters.saving.value"
    :next-number="chapters.nextNumber()"
    :creating-chapter="creatingChapter"
    :deleting-chapter="deletingChapter"
    :book-edit-saving="bookEditSaving"
    :edit-category-options="editCategoryOptions"
    :ai-state="ai.state"
    :notes="ai.notes"
    :has-selection="hasSelection"
    :diff-for="diffFor"
    :task-id="ai.state.taskId"
    :review-confirm-open="reviewConfirm.open"
    :review-confirm-length="reviewConfirm.length"
    :unsaved-open="switchPrompt.open"
    :unsaved-reason="switchPrompt.reason"
    @create-chapter="handleCreateConfirm"
    @chapter-info-save="confirmInfo"
    @confirm-delete="confirmDeleteChapter"
    @pipeline-run="handleRun"
    @pipeline-abort="ai.abort"
    @adopt-draft="adoptDraft"
    @adopt-note="handleAdopt"
    @dismiss-note="handleDismiss"
    @locate-note="handleLocateNote"
    @select-chapter="selectFromSheet"
    @create-blank="handleCreateBlank"
    @create-ai="handleCreateChapter"
    @open-info="openInfo"
    @open-delete="openDelete"
    @reorder="handleReorder"
    @confirm-review-adopt="confirmReviewAdopt"
    @close-review-confirm="closeReviewConfirm"
    @book-edit-save="handleBookEditSave"
    @cover-uploaded="handleCoverUploaded"
    @open-wiki-full="router.push(`/wiki/${bookId}`)"
    @unsaved-cancel="resolveSwitch('cancel')"
    @unsaved-discard="resolveSwitch('discard')"
    @unsaved-save="resolveSwitch('save')"
  />
</template>
