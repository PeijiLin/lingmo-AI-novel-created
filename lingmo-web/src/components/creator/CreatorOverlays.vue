<script setup lang="ts">
/**
 * 创作台弹层群：新建/信息/删除章节、窄屏章节目录与流水线抽屉、运行详情/回放、
 * 人审/正典抽屉、作品编辑、审校/未保存确认。
 * 数据流与接口调用仍由 CreatorView 编排，本组件只做展示与事件转发。
 */
import { ref, watch } from 'vue'
import { Button, ConfirmDialog, Dialog, Sheet } from '@/components/ui'
import ChapterTree from '@/components/base/ChapterTree.vue'
import ChapterCreateDialog from '@/components/base/ChapterCreateDialog.vue'
import ChapterInfoDialog from '@/components/base/ChapterInfoDialog.vue'
import BookEditDialog from '@/components/base/BookEditDialog.vue'
import PipelinePanel from '@/components/base/PipelinePanel.vue'
import PipelineRunInspector from '@/components/base/PipelineRunInspector.vue'
import ReviewSheet from '@/components/base/ReviewSheet.vue'
import WikiPanel from '@/components/base/WikiPanel.vue'
import DemoMode from '@/components/base/DemoMode.vue'
import type { ChapterDraftInput } from '@/api/chapters'
import type { BookInfoVo, ChapterDraft, CreationMode } from '@/api/types'
import type { AiAction, AiRunState, RunChannel, VermilionNote as VermilionNoteData } from '@/composables/useAiCreation'
import type { NoteDiffInfo } from '@/components/base/VermilionNote.vue'

defineProps<{
  bookId: number
  book: BookInfoVo | null
  chaptersList: ChapterDraft[]
  currentChapterId?: number
  chaptersLoading?: boolean
  chaptersSaving?: boolean
  nextNumber: number
  creatingChapter?: boolean
  deletingChapter?: boolean
  bookEditSaving?: boolean
  editCategoryOptions: Array<{ label: string; value: string }>
  aiState: AiRunState
  notes: VermilionNoteData[]
  hasSelection: boolean
  selectionLength?: number
  diffFor: (note: VermilionNoteData) => NoteDiffInfo | null
  revise?: (authorDirective: string) => Promise<boolean> | boolean
  taskId: number | null
  reviewConfirmOpen: boolean
  reviewConfirmLength: number
  unsavedOpen: boolean
  unsavedReason: string
}>()

const createDialogOpen = defineModel<boolean>('createDialogOpen', { default: false })
const chapterSheetOpen = defineModel<boolean>('chapterSheetOpen', { default: false })
const pipelineSheetOpen = defineModel<boolean>('pipelineSheetOpen', { default: false })
const runInspectorOpen = defineModel<boolean>('runInspectorOpen', { default: false })
const replayOpen = defineModel<boolean>('replayOpen', { default: false })
const reviewSheetOpen = defineModel<boolean>('reviewSheetOpen', { default: false })
const canonOpen = defineModel<boolean>('canonOpen', { default: false })
const bookEditOpen = defineModel<boolean>('bookEditOpen', { default: false })
const infoTarget = defineModel<ChapterDraft | null>('infoTarget')
const deleteTarget = defineModel<ChapterDraft | null>('deleteTarget')

const mode = defineModel<CreationMode>('mode', { required: true })
const maxRewriteRounds = defineModel<string>('maxRewriteRounds', { required: true })
const channel = defineModel<RunChannel>('channel', { required: true })
const action = defineModel<AiAction>('action', { required: true })
const targetWordCount = defineModel<string>('targetWordCount', { required: true })
const pov = defineModel<string>('pov', { required: true })

const emit = defineEmits<{
  'create-chapter': [payload: ChapterDraftInput]
  'chapter-info-save': [payload: { id: number; title: string; synopsis: string }]
  'confirm-delete': []
  'pipeline-run': [action: AiAction, forceMode?: CreationMode, directive?: string]
  'pipeline-abort': []
  'adopt-draft': [text: string]
  'adopt-note': [id: number]
  'dismiss-note': [id: number]
  'locate-note': [id: number]
  'select-chapter': [chapter: ChapterDraft]
  'create-blank': []
  'create-ai': []
  'open-info': [chapter: ChapterDraft]
  'open-delete': [chapter: ChapterDraft]
  reorder: [chapterIds: number[]]
  'confirm-review-adopt': []
  'close-review-confirm': []
  'book-edit-save': [payload: {
    bookId: number
    bookName: string
    bookDesc: string
    workDirection: string | null
    bookStatus: number
    categoryId: number
    tags: string[]
  }]
  'cover-uploaded': [payload: { bookId: number; picUrl: string }]
  'open-wiki-full': []
  'unsaved-cancel': []
  'unsaved-discard': []
  'unsaved-save': []
}>()

const sheetPipelineRef = ref<InstanceType<typeof PipelinePanel> | null>(null)
let pendingSheetAction: ((panel: InstanceType<typeof PipelinePanel>) => void) | null = null

function runOnSheet(action: (panel: InstanceType<typeof PipelinePanel>) => void) {
  if (sheetPipelineRef.value) action(sheetPipelineRef.value)
  else pendingSheetAction = action
}

watch(sheetPipelineRef, (panel) => {
  if (panel && pendingSheetAction) {
    const fn = pendingSheetAction
    pendingSheetAction = null
    fn(panel)
  }
})
watch(pipelineSheetOpen, (open) => {
  if (!open) pendingSheetAction = null
})

defineExpose({
  focusComposer: () => runOnSheet((panel) => panel.focusComposer()),
  openNotesTab: (noteId?: number) => runOnSheet((panel) => panel.openNotesTab(noteId)),
})
</script>

<template>
  <!-- 新建章节：章名 / 简介 / 正文三要素 -->
  <ChapterCreateDialog
    :open="createDialogOpen"
    :book-id="bookId"
    :book-name="book?.bookName"
    :next-number="nextNumber"
    :creating="creatingChapter"
    @update:open="createDialogOpen = $event"
    @create="emit('create-chapter', $event)"
  />

  <!-- 章节信息：仅标题 + 简介，不带正文 -->
  <ChapterInfoDialog
    :open="!!infoTarget"
    :chapter="infoTarget"
    :saving="chaptersSaving"
    @update:open="(v) => !v && (infoTarget = null)"
    @save="emit('chapter-info-save', $event)"
  />

  <!-- 删除章节确认（A4）：物理删除草稿、不可恢复，二次确认 -->
  <ConfirmDialog
    :open="!!deleteTarget"
    title="删除章节"
    danger
    confirm-text="确认删除"
    :loading="deletingChapter"
    :confirm-attrs="{ 'data-confirm-delete-chapter': '' }"
    @update:open="(v) => !v && (deleteTarget = null)"
    @confirm="emit('confirm-delete')"
  >
    <p class="text-sm leading-6 text-ink-secondary">
      确定删除章节<strong class="text-ink">「{{ deleteTarget?.title || `第${deleteTarget?.number}章` }}」</strong>吗？
    </p>
    <p class="mt-2 rounded-md border border-cinnabar/30 bg-cinnabar/8 px-3 py-2 text-xs leading-5 text-ink">
      删除后该章节草稿将不可恢复，其余章节章号保持不变（会出现跳号）。已发布的章节无法在此删除。
    </p>
  </ConfirmDialog>

  <!-- 窄屏：流水线抽屉（朱批由 PipelinePanel「朱批」页签统一承载） -->
  <Sheet v-model:open="pipelineSheetOpen" title="AI 流水线与朱批" width-class="w-[min(92vw,22rem)]">
    <PipelinePanel
      ref="sheetPipelineRef"
      v-model:mode="mode"
      v-model:max-rewrite-rounds="maxRewriteRounds"
      v-model:channel="channel"
      v-model:action="action"
      v-model:target-word-count="targetWordCount"
      v-model:pov="pov"
      :state="aiState"
      :has-selection="hasSelection"
      :selection-length="selectionLength"
      :notes="notes"
      :diff-for="diffFor"
      :revise="revise"
      @run="(a, m, d) => { pipelineSheetOpen = false; emit('pipeline-run', a, m, d) }"
      @abort="emit('pipeline-abort')"
      @adopt-draft="emit('adopt-draft', $event)"
      @adopt-note="emit('adopt-note', $event)"
      @dismiss-note="emit('dismiss-note', $event)"
      @locate-note="emit('locate-note', $event)"
    />
  </Sheet>

  <!-- 窄屏：章节目录抽屉（宽屏由 CreationShell 左栏直接展示） -->
  <Sheet v-model:open="chapterSheetOpen" title="章节目录" width-class="w-[min(92vw,22rem)]">
    <ChapterTree
      :chapters="chaptersList"
      :current-id="currentChapterId"
      :loading="chaptersLoading"
      @select="emit('select-chapter', $event)"
      @create="emit('create-blank')"
      @create-ai="emit('create-ai')"
      @info="emit('open-info', $event)"
      @delete="emit('open-delete', $event)"
      @reorder="emit('reorder', $event)"
    />
  </Sheet>

  <!-- 运行详情：节点与阶段产物概览 -->
  <PipelineRunInspector v-model:open="runInspectorOpen" :run-id="taskId" />

  <!-- 运行回放（T15）：逐步重看本次运行各阶段产物 -->
  <Sheet v-model:open="replayOpen" title="运行回放" width-class="w-[min(96vw,56rem)]">
    <DemoMode v-if="replayOpen" :run-id="taskId" @exit="replayOpen = false" />
  </Sheet>

  <!-- 人审抽屉：保留稿纸编辑态 -->
  <ReviewSheet v-model:open="reviewSheetOpen" :book-id="bookId" />

  <!-- 正典抽屉（T10）：站内面板不丢编辑上下文，全屏页保留为深链 -->
  <Sheet v-model:open="canonOpen" title="正典设定" width-class="w-[min(96vw,64rem)]">
    <div class="h-full min-h-0">
      <WikiPanel v-if="canonOpen" :book-id="bookId" />
    </div>
    <template #footer>
      <Button variant="ghost" size="sm" @click="emit('open-wiki-full')">全屏打开</Button>
      <Button variant="outline" size="sm" @click="canonOpen = false">关闭</Button>
    </template>
  </Sheet>

  <!-- 编辑作品信息（A2）：入口在顶栏「更多」菜单 -->
  <BookEditDialog
    :open="bookEditOpen"
    :book="book"
    :saving="bookEditSaving"
    :category-options="editCategoryOptions"
    @update:open="bookEditOpen = $event"
    @save="emit('book-edit-save', $event)"
    @cover-uploaded="emit('cover-uploaded', $event)"
  />

  <!-- 审校稿采纳确认：全章替换是重操作，先确认（QA #02） -->
  <ConfirmDialog
    :open="reviewConfirmOpen"
    title="采纳审校稿"
    danger
    confirm-text="替换全章"
    :confirm-attrs="{ 'data-confirm-review-adopt': '' }"
    @update:open="(v) => !v && emit('close-review-confirm')"
    @confirm="emit('confirm-review-adopt')"
  >
    <p class="text-sm leading-6 text-ink-secondary">
      将以审校稿<strong class="text-ink">全章替换</strong>当前正文（{{ reviewConfirmLength }} 字）。
      建议先在朱批卡里「对照」确认差异；替换后会自动保存，如需回退可在稿纸撤销后再次保存。
    </p>
  </ConfirmDialog>

  <!-- 未保存保护：切章/离开前确认（A1） -->
  <Dialog
    :open="unsavedOpen"
    title="当前章节尚未保存"
    width="sm"
    @update:open="(v) => !v && emit('unsaved-cancel')"
  >
    <p class="text-sm leading-6 text-ink-secondary">
      {{ unsavedReason }}前，检测到未保存的修改。保存后继续，还是放弃这些修改？
    </p>
    <template #footer>
      <Button variant="ghost" data-unsaved-cancel @click="emit('unsaved-cancel')">留在这里</Button>
      <Button variant="outline" data-unsaved-discard @click="emit('unsaved-discard')">放弃修改</Button>
      <Button variant="default" data-unsaved-save @click="emit('unsaved-save')">保存并继续</Button>
    </template>
  </Dialog>
</template>
