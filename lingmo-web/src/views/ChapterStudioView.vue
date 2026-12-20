<script setup lang="ts">
/**
 * 章节创作台（Phase 0）：三栏一屏 —— 左章目 / 中可编辑稿纸 / 右审校案头。
 *
 * - 候选稿与定稿都默认直接可编辑，编辑写入工作副本并自动保存；
 * - 切章/离开前强制 flush 保存；冲突时保留本地正文并提供重载/保留本地两个出口；
 * - 审校问题可定位到稿纸段落。
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import { ArrowLeft, Eye, Focus, Loader2 } from 'lucide-vue-next'
import CreationShell from '@/layouts/CreationShell.vue'
import { Button, Sheet, Tabs, TabsList, TabsPane, TabsTrigger } from '@/components/ui'
import StudioPaper from '@/components/studio/StudioPaper.vue'
import StudioReviewPane from '@/components/studio/StudioReviewPane.vue'
import StudioTaskPane from '@/components/studio/StudioTaskPane.vue'
import StudioProcessPane from '@/components/studio/StudioProcessPane.vue'
import StudioReaderPreview from '@/components/studio/StudioReaderPreview.vue'
import StudioActionDialog from '@/components/studio/StudioActionDialog.vue'
import StudioMoreMenu from '@/components/studio/StudioMoreMenu.vue'
import WikiPanel from '@/components/base/WikiPanel.vue'
import ReviewSheet from '@/components/base/ReviewSheet.vue'
import BookEditDialog from '@/components/base/BookEditDialog.vue'
import DialoguePanel from '@/components/wholebook/DialoguePanel.vue'
import { useChapterStudio } from '@/composables/useChapterStudio'
import { useRunDialogue } from '@/composables/useRunDialogue'
import { useCreatorBookInfo } from '@/composables/useCreatorBookInfo'
import { useToast } from '@/composables/useToast'
import {
  getBookPlan,
  getBookRun,
  getRunActivity,
  respondAuthorRequest,
  resolvePlanProposal,
  type BookRunDetail,
  type RunActivity,
} from '@/api/wholeBook'
import { publishBook } from '@/api/books'
import {
  getChapterReferences,
  type StudioAnnotation,
  type StudioIssue,
  type StudioReference,
} from '@/api/chapterStudio'
import type { DecisionSubmitPayload, ProposalResolvePayload } from '@/composables/dialogueTypes'

const props = defineProps<{
  bookId: number
  runId: number
  chapterKey: string
  /** 嵌入 /creator/:id 时留在当前 URL，切章/返回交给入口页处理 */
  embedded?: boolean
}>()

const emit = defineEmits<{ 'switch-chapter': [chapterKey: string] }>()

const router = useRouter()
const toast = useToast()

const {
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
} = useChapterStudio()

const run = ref<BookRunDetail | null>(null)
const {
  book,
  editCategoryOptions,
  loadBook,
  bookEditOpen,
  bookEditSaving,
  handleBookEditSave,
  handleCoverUploaded,
} = useCreatorBookInfo(props.bookId, toast)
const bookTitle = computed(() => book.value?.bookName ?? '')
const chapterTitles = ref<Record<string, string>>({})
const focusMode = ref(false)
const readerOpen = ref(false)
const canonOpen = ref(false)
const reviewOpen = ref(false)
const publishing = ref(false)
const mobilePanel = ref<'left' | 'main' | 'right'>('main')
const dialogMode = ref<'adopt' | 'publish' | null>(null)
const MOBILE_PANELS = [
  { value: 'left' as const, label: '章目' },
  { value: 'main' as const, label: '稿纸' },
  { value: 'right' as const, label: '审校' },
]
const paperRef = ref<InstanceType<typeof StudioPaper> | null>(null)
const deskTab = ref<'review' | 'task' | 'process' | 'dialogue'>('review')
const activity = ref<RunActivity | null>(null)
const activityLoading = ref(false)
const activityError = ref<string | null>(null)
const selectedText = ref('')
const references = ref<StudioReference[]>([])
const referencesLoading = ref(false)
const referencesError = ref<string | null>(null)

const {
  items: dialogueItems,
  pendingRequest: dialoguePendingRequest,
  pendingProposal: dialoguePendingProposal,
  loading: dialogueLoading,
  error: dialogueError,
  sending: dialogueSending,
  refresh: refreshDialogue,
  sendMessage: sendDialogueMessage,
} = useRunDialogue(props.bookId, () => props.runId, {
  shouldPoll: () => deskTab.value === 'dialogue',
})

const currentRunChapter = computed(
  () => chapters.value.find((chapter) => chapter.chapterKey === props.chapterKey) ?? null,
)

const nextChapter = computed(() => {
  const ordinal = studio.value?.chapter.ordinal
  if (ordinal == null) return null
  return chapters.value.find((chapter) => chapter.ordinal === ordinal + 1) ?? null
})

const runVersion = computed(() => run.value?.run.version ?? null)
const primaryAction = computed(() => studio.value?.capabilities.primaryAction ?? 'WAIT')
const primaryLabel = computed(() => {
  switch (primaryAction.value) {
    case 'ADOPT':
      return '采用候选'
    case 'PUBLISH':
      return '发布本章'
    case 'PUBLISHED':
      return '已发布'
    case 'RESOLVE_HIGH':
      return '处理 HIGH 审校'
    case 'REVIEW_STALE':
      return '重新审校'
    default:
      return '等待生成'
  }
})
const primaryBusy = computed(() => adopting.value || reReviewing.value || publishing.value)
const primaryDisabled = computed(() =>
  primaryBusy.value || ['WAIT', 'RESOLVE_HIGH', 'PUBLISHED'].includes(primaryAction.value),
)

const chapters = computed(() =>
  [...(run.value?.chapters ?? [])].sort((a, b) => a.ordinal - b.ordinal),
)

const chapterHeading = computed(() => {
  if (!studio.value) return '章节创作台'
  return `第 ${studio.value.chapter.ordinal} 章 · ${studio.value.chapter.title || '未命名'}`
})

const CHAPTER_STATUS_LABEL: Record<string, string> = {
  PENDING: '待写',
  RUNNING: '生成中',
  READY: '待采用',
  ADOPTED: '已定稿',
  NEEDS_ATTENTION: '需处理',
  CANCELLED: '已取消',
}

function statusLabel(status: string): string {
  return CHAPTER_STATUS_LABEL[status] ?? status
}

async function loadContext() {
  const [detail] = await Promise.allSettled([
    getBookRun(props.bookId, props.runId),
    loadBook(),
  ])
  if (detail.status === 'fulfilled') {
    run.value = detail.value
    const planId = detail.value.run.planId
    if (planId) {
      try {
        const plan = await getBookPlan(props.bookId, planId)
        const map: Record<string, string> = {}
        for (const card of plan.content?.chapters ?? []) {
          if (card.chapterKey) map[card.chapterKey] = card.title
        }
        chapterTitles.value = map
      } catch {
        // 章节标题缺失时回退为章号展示
      }
    }
  }
}

async function switchChapter(key: string) {
  if (key === props.chapterKey) return
  await flushSave()
  if (props.embedded) {
    emit('switch-chapter', key)
    return
  }
  void router.push({
    name: 'chapterStudio',
    params: { bookId: props.bookId, runId: props.runId, chapterKey: key },
  })
}

function goBack() {
  void router.push(props.embedded ? '/workbench' : `/creation/${props.bookId}`)
}

function openPipeline() {
  void router.push({ path: `/creator/${props.bookId}`, query: { mode: 'pipeline' } })
}

function openCreation() {
  void router.push(`/creation/${props.bookId}`)
}

function locateIssue(issue: StudioIssue) {
  const anchor = issue.anchor
  if (!anchor?.verified) return
  paperRef.value?.locateParagraph(anchor.paragraph)
}

/** 按引文在正文中的位置换算段落序号；找不到时回退到标注自身记录的段落。 */
function paragraphOf(quote: string | null | undefined, fallback = 0): number {
  if (!quote) return fallback
  const index = draftText.value.indexOf(quote)
  if (index < 0) return fallback
  return draftText.value.slice(0, index).split('\n').length - 1
}

function locateAnnotation(annotation: StudioAnnotation) {
  paperRef.value?.locateParagraph(paragraphOf(annotation.quote, annotation.paragraph))
}

async function handleAnnotate(note: string) {
  const quote = selectedText.value || null
  const ok = await annotate(paragraphOf(quote), quote, note)
  if (ok) {
    toast.success('已记下标注')
    selectedText.value = ''
  } else if (actionError.value) {
    toast.error('标注未保存', actionError.value)
  }
}

async function handleDeleteAnnotation(id: number) {
  const ok = await removeAnnotation(id)
  if (!ok && actionError.value) toast.error('删除失败', actionError.value)
}

function handleEdit(text: string) {
  markEdited(text)
}

async function handleKeepLocal() {
  await keepLocalAndSave()
}

async function handleDecide(plan: 'A' | 'B' | 'C') {
  const ok = await decide(plan)
  if (ok) {
    toast.success(`已按 ${plan} 案处理`, '连续性裁定已记录，可以继续打磨或采用候选')
  } else if (actionError.value) {
    toast.error('裁定未完成', actionError.value)
  }
}

async function handleReReview() {
  const ok = await reReview()
  if (ok) {
    toast.success('已重新审校', '评分与问题列表已按当前正文更新')
  } else if (actionError.value) {
    toast.error('重新审校未完成', actionError.value)
  }
}

async function handleAdopt() {
  if (runVersion.value == null) {
    toast.error('采用失败', '任务版本尚未加载，请稍后重试')
    return
  }
  const ok = await adopt(runVersion.value)
  if (ok) {
    toast.success('已采用候选', '本章已定稿，可以继续发布')
    await loadContext()
    await load(props.bookId, props.runId, props.chapterKey)
  } else if (actionError.value) {
    toast.error('采用未完成', actionError.value)
  }
}

async function handlePublish() {
  const versions = studio.value?.versions
  if (!versions?.finalDraftId || !versions.finalRevision) {
    toast.error('发布失败', '本章还没有可发布的定稿版本')
    return
  }
  publishing.value = true
  try {
    await publishBook(props.bookId, [
      { chapterId: versions.finalDraftId, contentRevision: versions.finalRevision },
    ])
    toast.success('本章已发布', '读者现在可以看到本章')
    await load(props.bookId, props.runId, props.chapterKey)
  } catch (err) {
    toast.error('发布失败', err instanceof Error ? err.message : '请稍后重试')
  } finally {
    publishing.value = false
  }
}

async function handlePrimary() {
  if (primaryAction.value === 'ADOPT') {
    dialogMode.value = 'adopt'
  } else if (primaryAction.value === 'PUBLISH') {
    dialogMode.value = 'publish'
  } else if (primaryAction.value === 'REVIEW_STALE') {
    await handleReReview()
  }
}

async function confirmDialog() {
  const mode = dialogMode.value
  try {
    if (mode === 'adopt') await handleAdopt()
    else if (mode === 'publish') await handlePublish()
  } finally {
    dialogMode.value = null
  }
}

async function loadActivity() {
  activityLoading.value = true
  activityError.value = null
  try {
    activity.value = await getRunActivity(props.bookId, props.runId)
  } catch (err) {
    activityError.value = err instanceof Error ? err.message : '活动流加载失败'
  } finally {
    activityLoading.value = false
  }
}

async function loadReferences() {
  if (referencesLoading.value) return
  referencesLoading.value = true
  referencesError.value = null
  try {
    references.value = await getChapterReferences(props.bookId, props.runId, props.chapterKey)
  } catch (err) {
    referencesError.value = err instanceof Error ? err.message : '引用加载失败'
  } finally {
    referencesLoading.value = false
  }
}

watch(deskTab, (tab) => {
  if (tab === 'task' && references.value.length === 0 && !referencesError.value) {
    void loadReferences()
  }
})

watch(
  () => props.chapterKey,
  () => {
    references.value = []
    referencesError.value = null
  },
)

async function submitDecision(payload: DecisionSubmitPayload): Promise<boolean> {
  const request = dialoguePendingRequest.value
  if (!request) return false
  try {
    await respondAuthorRequest(props.bookId, props.runId, request.requestId, {
      expectedVersion: request.version,
      replyType: payload.replyType,
      text: payload.text,
      candidateId: request.candidateId ?? null,
      optionId: payload.optionId,
    })
    await refreshDialogue()
    return true
  } catch (err) {
    toast.error('提交失败', err instanceof Error ? err.message : undefined)
    return false
  }
}

async function resolveProposal(payload: ProposalResolvePayload): Promise<boolean> {
  const proposal = dialoguePendingProposal.value
  if (!proposal) return false
  try {
    await resolvePlanProposal(props.bookId, props.runId, proposal.proposalId, {
      expectedVersion: proposal.version,
      accept: payload.accept,
      note: payload.note,
    })
    await refreshDialogue()
    return true
  } catch (err) {
    toast.error('裁定失败', err instanceof Error ? err.message : undefined)
    return false
  }
}

async function sendMessage(text: string): Promise<boolean> {
  try {
    return await sendDialogueMessage(text)
  } catch (err) {
    toast.error('消息发送失败', err instanceof Error ? err.message : undefined)
    return false
  }
}

watch(
  () => [props.bookId, props.runId] as const,
  () => {
    void loadContext()
    void loadActivity()
  },
  { immediate: true },
)

watch(
  () => [props.bookId, props.runId, props.chapterKey] as const,
  ([bookId, runId, chapterKey]) => {
    void load(bookId, runId, chapterKey)
  },
  { immediate: true },
)

onBeforeRouteLeave(async () => {
  await flushSave()
})

onBeforeUnmount(() => {
  void flushSave()
})
</script>

<template>
  <CreationShell
    v-model:mobile-panel="mobilePanel"
    :book-title="bookTitle || '章节创作台'"
    :chapter-title="chapterHeading"
    :focus-mode="focusMode"
    @back="goBack"
  >
    <template #header>
      <button
        type="button"
        class="inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        :aria-label="embedded ? '返回工作台' : '返回整书创作'"
        @click="goBack"
      >
        <ArrowLeft class="size-3.5" aria-hidden="true" />
        <span class="hidden sm:inline">{{ embedded ? '工作台' : '整书创作' }}</span>
      </button>
      <div class="flex min-w-0 flex-1 items-center gap-2">
        <span class="max-w-40 shrink-0 truncate font-book text-sm font-semibold text-ink">
          {{ bookTitle || '章节创作台' }}
        </span>
        <span class="hidden truncate text-xs text-ink-secondary sm:inline">{{ chapterHeading }}</span>
      </div>
      <button
        type="button"
        class="inline-flex shrink-0 items-center gap-1 rounded-sm bg-cinnabar px-2.5 py-1 text-xs font-semibold text-white transition-opacity hover:opacity-90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed disabled:opacity-40"
        :data-primary-action="primaryAction"
        :disabled="primaryDisabled"
        :title="studio?.capabilities.blockedReasons[0]?.message"
        @click="handlePrimary"
      >
        <Loader2 v-if="primaryBusy" class="size-3.5 animate-spin" aria-hidden="true" />
        {{ primaryLabel }}
      </button>
      <button
        type="button"
        class="inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        data-reader-preview-toggle
        @click="readerOpen = true"
      >
        <Eye class="size-3.5" aria-hidden="true" />
        <span class="hidden sm:inline">读者视角</span>
      </button>
      <button
        type="button"
        class="inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        :class="focusMode ? 'bg-ink-indigo/10 text-ink-indigo' : 'text-ink-secondary hover:bg-paper hover:text-ink'"
        :aria-pressed="focusMode"
        title="专注模式：隐藏左右栏"
        @click="focusMode = !focusMode"
      >
        <Focus class="size-3.5" aria-hidden="true" />
        <span class="hidden sm:inline">专注</span>
      </button>
      <StudioMoreMenu
        @open-pipeline="openPipeline"
        @edit-book="bookEditOpen = true"
        @open-canon="canonOpen = true"
        @open-review="reviewOpen = true"
        @open-creation="openCreation"
      />
    </template>

    <template #left>
      <div class="flex h-full min-h-0 flex-col">
        <header class="shrink-0 border-b border-mist-line px-3 py-2.5">
          <p class="text-caption font-semibold tracking-wide text-ink-tertiary">章目</p>
        </header>
        <nav class="min-h-0 flex-1 space-y-0.5 overflow-y-auto p-2" aria-label="章目列表">
          <button
            v-for="ch in chapters"
            :key="ch.chapterKey"
            type="button"
            class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-xs transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            :class="ch.chapterKey === chapterKey ? 'bg-cinnabar-wash text-cinnabar' : 'text-ink-secondary hover:bg-paper'"
            :aria-current="ch.chapterKey === chapterKey ? 'page' : undefined"
            @click="switchChapter(ch.chapterKey)"
          >
            <span class="w-5 shrink-0 text-right tabular-nums text-caption text-ink-tertiary">
              {{ ch.ordinal }}
            </span>
            <span class="min-w-0 flex-1 truncate">
              {{ chapterTitles[ch.chapterKey] || `第 ${ch.ordinal} 章` }}
            </span>
            <span class="shrink-0 rounded-full border border-mist-line px-1.5 py-0.5 text-caption">
              {{ statusLabel(ch.status) }}
            </span>
          </button>
        </nav>
        <footer
          v-if="studio"
          class="shrink-0 border-t border-mist-line px-3 py-2.5 text-caption text-ink-tertiary"
        >
          本章 {{ wordCount }} / {{ studio.chapter.targetWords }} 字
        </footer>
      </div>
    </template>

    <div class="min-h-0 flex-1">
      <div
        v-if="loading && !studio"
        class="flex h-full items-center justify-center text-xs text-ink-secondary"
      >
        <Loader2 class="mr-2 size-4 animate-spin" aria-hidden="true" />
        加载章节创作台…
      </div>
      <div
        v-else-if="error"
        role="alert"
        class="flex h-full flex-col items-center justify-center gap-2 text-xs text-cinnabar"
      >
        <span>{{ error }}</span>
        <button
          type="button"
          class="rounded border border-cinnabar-line px-2 py-1 transition-colors hover:bg-paper"
          @click="load(bookId, runId, chapterKey)"
        >
          重试
        </button>
      </div>
      <StudioPaper
        v-else-if="studio"
        ref="paperRef"
        :studio="studio"
        :draft-text="draftText"
        :word-count="wordCount"
        :dirty="dirty"
        :saving="saving"
        :saved-at="savedAt"
        :save-error="saveError"
        :conflict="conflict"
        :next-chapter="nextChapter"
        @edit="handleEdit"
        @selection="selectedText = $event"
        @reload-server="reloadServer"
        @keep-local="handleKeepLocal"
      />
      <StudioReaderPreview
        :open="readerOpen"
        :title="studio?.chapter.title || ''"
        :ordinal="studio?.chapter.ordinal || 0"
        :content="draftText"
        @close="readerOpen = false"
      />
      <StudioActionDialog
        v-if="studio && dialogMode"
        :open="dialogMode !== null"
        :mode="dialogMode"
        :studio="studio"
        :adopted-chapters="chapters.filter((chapter) => chapter.status === 'ADOPTED').length"
        :total-chapters="chapters.length"
        :busy="adopting || publishing"
        @close="dialogMode = null"
        @confirm="confirmDialog"
      />
    </div>

    <template #right>
      <Tabs v-if="studio" v-model="deskTab" class="flex h-full min-h-0 flex-col">
        <TabsList class="shrink-0 px-3 pt-2">
          <TabsTrigger value="review">审校</TabsTrigger>
          <TabsTrigger value="task">任务</TabsTrigger>
          <TabsTrigger value="process">过程</TabsTrigger>
          <TabsTrigger value="dialogue">对话</TabsTrigger>
        </TabsList>
        <div class="min-h-0 flex-1">
          <TabsPane value="review" class="h-full">
            <StudioReviewPane
              :studio="studio"
              :deciding="deciding"
              :re-reviewing="reReviewing"
              :annotating="annotating"
              :selected-text="selectedText"
              :annotations="studio.annotations ?? []"
              :action-error="actionError"
              @locate="locateIssue"
              @decide="handleDecide"
              @re-review="handleReReview"
              @annotate="handleAnnotate"
              @delete-annotation="handleDeleteAnnotation"
              @locate-annotation="locateAnnotation"
            />
          </TabsPane>
          <TabsPane value="task" class="h-full">
            <StudioTaskPane
              :studio="studio"
              :chapter="currentRunChapter"
              :references="references"
              :references-loading="referencesLoading"
              :references-error="referencesError"
              @load-references="loadReferences"
            />
          </TabsPane>
          <TabsPane value="process" class="h-full">
            <StudioProcessPane
              :activity="activity"
              :loading="activityLoading"
              :error="activityError"
              :chapter-key="chapterKey"
              :chapter-ordinal="studio.chapter.ordinal"
              @refresh="loadActivity"
            />
          </TabsPane>
          <TabsPane value="dialogue" class="h-full">
            <DialoguePanel
              v-if="deskTab === 'dialogue'"
              :items="dialogueItems"
              :pending-request="dialoguePendingRequest"
              :pending-proposal="dialoguePendingProposal"
              :loading="dialogueLoading"
              :error="dialogueError"
              :sending="dialogueSending"
              :submit="submitDecision"
              :resolve="resolveProposal"
              :send="sendMessage"
              @retry="refreshDialogue"
            />
          </TabsPane>
        </div>
      </Tabs>
      <div v-else class="p-4 text-xs text-ink-tertiary">等待章节数据…</div>
    </template>
    <template #mobile-nav>
      <div class="grid grid-cols-3" role="group" aria-label="切换章目、稿纸与审校">
        <button
          v-for="item in MOBILE_PANELS"
          :key="item.value"
          type="button"
          class="flex flex-col items-center gap-0.5 py-2 text-caption transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ink-indigo/40"
          :class="mobilePanel === item.value ? 'text-cinnabar' : 'text-ink-tertiary'"
          :data-mobile-panel="item.value"
          :aria-pressed="mobilePanel === item.value"
          @click="mobilePanel = item.value"
        >
          <span
            class="size-1.5 rounded-full"
            :class="mobilePanel === item.value ? 'bg-cinnabar' : 'bg-mist'"
            aria-hidden="true"
          />
          {{ item.label }}
        </button>
      </div>
    </template>
  </CreationShell>

  <Sheet v-model:open="canonOpen" title="正典设定" width-class="w-[min(96vw,64rem)]">
    <div class="h-full min-h-0">
      <WikiPanel v-if="canonOpen" :book-id="bookId" />
    </div>
    <template #footer>
      <Button variant="ghost" size="sm" @click="router.push(`/wiki/${bookId}`)">全屏打开</Button>
      <Button variant="outline" size="sm" @click="canonOpen = false">关闭</Button>
    </template>
  </Sheet>
  <ReviewSheet v-model:open="reviewOpen" :book-id="bookId" />
  <BookEditDialog
    :open="bookEditOpen"
    :book="book"
    :saving="bookEditSaving"
    :category-options="editCategoryOptions"
    @update:open="bookEditOpen = $event"
    @save="handleBookEditSave"
    @cover-uploaded="handleCoverUploaded"
  />
</template>
