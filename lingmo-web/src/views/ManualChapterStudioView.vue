<script setup lang="ts">
/**
 * 手动稿件版章节创作台（无整书任务的书）：
 * 复用章节创作台的一屏三栏布局、可编辑稿纸、审校案头与发布确认，
 * 直接读写 create_book 章节草稿；旧 AI 流水线保留在顶栏「更多 → AI 流水线」。
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRouter } from 'vue-router'
import { ArrowLeft, Eye, Focus, Loader2 } from 'lucide-vue-next'
import CreationShell from '@/layouts/CreationShell.vue'
import { Button, Sheet } from '@/components/ui'
import StudioPaper from '@/components/studio/StudioPaper.vue'
import StudioReviewPane from '@/components/studio/StudioReviewPane.vue'
import StudioReaderPreview from '@/components/studio/StudioReaderPreview.vue'
import StudioActionDialog from '@/components/studio/StudioActionDialog.vue'
import StudioMoreMenu from '@/components/studio/StudioMoreMenu.vue'
import WikiPanel from '@/components/base/WikiPanel.vue'
import ReviewSheet from '@/components/base/ReviewSheet.vue'
import BookEditDialog from '@/components/base/BookEditDialog.vue'
import { useDraftStudio } from '@/composables/useDraftStudio'
import { useCreatorBookInfo } from '@/composables/useCreatorBookInfo'
import { useToast } from '@/composables/useToast'

const props = defineProps<{
  bookId: number
  /** 当前草稿 id（来自 /creator/:id?chapter= 或入口默认落点） */
  chapterKey: string
}>()

const emit = defineEmits<{ 'switch-chapter': [chapterKey: string] }>()

const router = useRouter()
const toast = useToast()

const {
  chapters,
  current,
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
} = useDraftStudio(() => props.bookId)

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
const focusMode = ref(false)
const readerOpen = ref(false)
const canonOpen = ref(false)
const reviewOpen = ref(false)
const mobilePanel = ref<'left' | 'main' | 'right'>('main')
const dialogMode = ref<'publish' | null>(null)
const confirming = ref(false)
const MOBILE_PANELS = [
  { value: 'left' as const, label: '章目' },
  { value: 'main' as const, label: '稿纸' },
  { value: 'right' as const, label: '审校' },
]

const primaryAction = computed(() => studio.value?.capabilities.primaryAction ?? 'WAIT')
const primaryLabel = computed(() => {
  if (primaryAction.value === 'PUBLISHED') return '已发布'
  if (primaryAction.value === 'PUBLISH') return '发布本章'
  return '等待加载'
})
const primaryBusy = computed(() => confirming.value || publishing.value)
const primaryDisabled = computed(
  () => primaryBusy.value || !studio.value || primaryAction.value !== 'PUBLISH',
)

const chapterHeading = computed(() => {
  if (!studio.value) return '章节创作台'
  return `第 ${studio.value.chapter.ordinal} 章 · ${studio.value.chapter.title || '未命名'}`
})

const nextChapter = computed(() => {
  const idx = chapters.value.findIndex((item) => item.id === current.value?.id)
  if (idx < 0) return null
  const next = chapters.value[idx + 1]
  return next ? { ordinal: next.number ?? 0, title: next.title ?? null } : null
})

function statusLabel(publishedTime?: string | null): string {
  return publishedTime ? '已发布' : '草稿'
}

function chapterIdFromKey(key: string): number | null {
  if (!/^\d+$/.test(key)) return null
  const numeric = Number(key)
  return Number.isFinite(numeric) && numeric > 0 ? numeric : null
}

async function switchChapter(key: string) {
  if (key === props.chapterKey) return
  const saved = await flushSave()
  if (!saved) return
  emit('switch-chapter', key)
}

function retryLoad() {
  void load(chapterIdFromKey(props.chapterKey))
}

function goBack() {
  void router.push('/workbench')
}

function openPipeline() {
  void router.push({ path: `/creator/${props.bookId}`, query: { mode: 'pipeline' } })
}

function openCreation() {
  void router.push(`/creation/${props.bookId}`)
}

function handleEdit(text: string, doc?: Parameters<typeof markEdited>[1]) {
  markEdited(text, doc)
}

async function handleKeepLocal() {
  await keepLocalAndSave()
}

function handlePrimary() {
  if (primaryAction.value === 'PUBLISH') dialogMode.value = 'publish'
}

async function confirmDialog() {
  if (dialogMode.value !== 'publish') {
    dialogMode.value = null
    return
  }
  if (confirming.value || publishing.value) return
  confirming.value = true
  try {
    const ok = await publish()
    if (ok) {
      dialogMode.value = null
      toast.success('本章已发布', '读者现在可以看到本章')
    } else {
      toast.error('发布失败', actionError.value || '请稍后重试')
    }
  } finally {
    confirming.value = false
  }
}

watch(
  () => [props.bookId, props.chapterKey] as const,
  ([, key]) => {
    void load(chapterIdFromKey(key))
  },
  { immediate: true },
)

watch(
  () => props.bookId,
  () => {
    void loadBook()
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
        aria-label="返回工作台"
        @click="goBack"
      >
        <ArrowLeft class="size-3.5" aria-hidden="true" />
        <span class="hidden sm:inline">工作台</span>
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
            :key="ch.id"
            type="button"
            class="flex w-full items-center gap-2 rounded-md px-2 py-1.5 text-left text-xs transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            :class="String(ch.id) === chapterKey ? 'bg-cinnabar-wash text-cinnabar' : 'text-ink-secondary hover:bg-paper'"
            :aria-current="String(ch.id) === chapterKey ? 'page' : undefined"
            @click="switchChapter(String(ch.id))"
          >
            <span class="w-5 shrink-0 text-right tabular-nums text-caption text-ink-tertiary">
              {{ ch.number }}
            </span>
            <span class="min-w-0 flex-1 truncate">
              {{ ch.title || `第 ${ch.number ?? '?'} 章` }}
            </span>
            <span class="shrink-0 rounded-full border border-mist-line px-1.5 py-0.5 text-caption">
              {{ statusLabel(ch.publishedTime) }}
            </span>
          </button>
        </nav>
        <footer
          v-if="studio"
          class="shrink-0 border-t border-mist-line px-3 py-2.5 text-caption text-ink-tertiary"
        >
          本章 {{ wordCount }} 字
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
          @click="retryLoad"
        >
          重试
        </button>
      </div>
      <StudioPaper
        v-else-if="studio"
        :studio="studio"
        :draft-text="draftText"
        :word-count="wordCount"
        :dirty="dirty"
        :saving="saving"
        :saved-at="savedAt"
        :save-error="saveError"
        :conflict="conflict"
        :next-chapter="nextChapter"
        manual
        @edit="handleEdit"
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
        :adopted-chapters="chapters.filter((chapter) => !!chapter.publishedTime).length"
        :total-chapters="chapters.length"
        :busy="primaryBusy"
        manual
        @close="dialogMode = null"
        @confirm="confirmDialog"
      />
    </div>

    <template #right>
      <StudioReviewPane
        v-if="studio"
        :studio="studio"
        :action-error="actionError"
        manual
        @open-pipeline="openPipeline"
      />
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
