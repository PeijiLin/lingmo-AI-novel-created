<script setup lang="ts">
/**
 * /creator/:id 入口：有整书任务时直接在当前 URL 呈现章节创作台（不跳 /studio）；
 * 没有整书任务时呈现手动稿件版章节创作台（直接读写 create_book 章节草稿）；
 * 整书能力不可用、非法书籍 id 或 ?mode=pipeline 时渲染旧创作台，
 * 保留 AI 续写/润色/审校、章节管理、作品信息、正典、人审队列与流水线面板。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Loader2 } from 'lucide-vue-next'
import CreatorView from '@/views/CreatorView.vue'
import ChapterStudioView from '@/views/ChapterStudioView.vue'
import ManualChapterStudioView from '@/views/ManualChapterStudioView.vue'
import { getBookRun, listBookRuns } from '@/api/wholeBook'
import { pageChapterDrafts } from '@/api/chapters'
import { fetchAllPages } from '@/utils/pagination'
import {
  pickStudioEntry,
  type StudioEntryRequest,
  type StudioRunChapters,
} from '@/utils/studioEntry'

const props = defineProps<{ id: string }>()

const route = useRoute()
const router = useRouter()
const bookId = computed(() => Number(props.id))

const loading = ref(true)
const view = ref<'studio' | 'manual' | 'legacy'>('legacy')
const hasRuns = ref(false)
const studioAvailable = ref(false)
const entries = ref<StudioRunChapters[]>([])
const runId = ref<number | null>(null)
const chapterKey = ref('')
const manualChapterKey = ref('')
let resolutionToken = 0

async function loadEntries(): Promise<StudioRunChapters[]> {
  const runs = await listBookRuns(bookId.value, 5)
  if (!runs?.length) return []
  // 已取消的任务排到最后，只在没有其他任务时兜底，不优先把作者带进作废任务
  const ordered = [...runs].sort(
    (a, b) => Number(a.status === 'CANCELLED') - Number(b.status === 'CANCELLED'),
  )
  return Promise.all(
    ordered.map(async (summary) => {
      try {
        const detail = await getBookRun(bookId.value, summary.id)
        return { runId: summary.id, chapters: detail?.chapters ?? [] }
      } catch {
        return { runId: summary.id, chapters: [] }
      }
    }),
  )
}

/** ?chapter= 可能是草稿 id（来自正典/关系谱溯源）或章序，也可能是 chapterKey。 */
async function resolveRequested(raw: unknown): Promise<StudioEntryRequest> {
  if (raw == null || raw === '') return {}
  const value = String(raw)
  if (!/^\d+$/.test(value)) return { chapterKey: value }
  const numeric = Number(value)
  try {
    const page = await pageChapterDrafts({ bookId: bookId.value, pageNum: 1, pageSize: 200 })
    const match = page.records?.find((chapter) => chapter.id === numeric)
    if (match?.number != null) return { ordinal: match.number }
  } catch {
    // 草稿映射失败时按章序兜底
  }
  return { ordinal: numeric }
}

/** 手动稿件模式：按草稿 id / 章序定位章节；找不到时落到首章。 */
async function resolveManualChapterKey(raw: unknown): Promise<string> {
  const drafts = await fetchAllPages((pageNum, pageSize) =>
    pageChapterDrafts({ bookId: bookId.value, pageNum, pageSize }),
  )
  if (!drafts.length) return ''
  const first = drafts[0]?.id
  if (raw == null || raw === '') return first != null ? String(first) : ''
  const value = String(raw)
  if (/^\d+$/.test(value)) {
    const numeric = Number(value)
    const byId = drafts.find((draft) => draft.id === numeric)
    if (byId?.id != null) return String(byId.id)
    const byNumber = drafts.find((draft) => draft.number === numeric)
    if (byNumber?.id != null) return String(byNumber.id)
  }
  const byKey = drafts.find((draft) => String(draft.id) === value)
  if (byKey?.id != null) return String(byKey.id)
  return first != null ? String(first) : ''
}

async function init() {
  const token = ++resolutionToken
  const id = bookId.value
  const wantLegacy = route.query.mode === 'pipeline'
  if (!Number.isFinite(id) || id <= 0) {
    view.value = 'legacy'
    studioAvailable.value = false
    loading.value = false
    return
  }
  if (wantLegacy) {
    view.value = 'legacy'
    loading.value = false
  } else {
    loading.value = true
  }
  try {
    const list = await loadEntries()
    if (token !== resolutionToken) return
    entries.value = list
    hasRuns.value = list.some((entry) => entry.chapters.length > 0)
    studioAvailable.value = true
    if (wantLegacy) {
      view.value = 'legacy'
      return
    }
    if (hasRuns.value) {
      const requested = await resolveRequested(route.query.chapter)
      if (token !== resolutionToken) return
      const entry = pickStudioEntry(list, requested)
      if (entry) {
        runId.value = entry.runId
        chapterKey.value = entry.chapterKey
        view.value = 'studio'
        return
      }
    }
    const manualKey = await resolveManualChapterKey(route.query.chapter)
    if (token !== resolutionToken) return
    manualChapterKey.value = manualKey
    view.value = 'manual'
  } catch {
    if (token !== resolutionToken) return
    entries.value = []
    hasRuns.value = false
    studioAvailable.value = false
    view.value = 'legacy'
  } finally {
    if (token === resolutionToken) loading.value = false
  }
}

function handleSwitchChapter(key: string) {
  if (view.value === 'manual') manualChapterKey.value = key
  else chapterKey.value = key
  void router.replace({
    path: route.path,
    query: { ...route.query, chapter: key },
  })
}

watch(
  () => [props.id, route.query.mode] as const,
  () => {
    void init()
  },
  { immediate: true },
)

watch(
  () => route.query.chapter,
  async (value) => {
    if (value == null || value === '') return
    if (view.value === 'manual') {
      if (String(value) === manualChapterKey.value) return
      const key = await resolveManualChapterKey(value)
      if (view.value === 'manual') manualChapterKey.value = key
      return
    }
    if (view.value !== 'studio') return
    if (String(value) === chapterKey.value) return
    const requested = await resolveRequested(value)
    const entry = pickStudioEntry(entries.value, requested)
    if (!entry) return
    if (entry.runId !== runId.value) runId.value = entry.runId
    chapterKey.value = entry.chapterKey
  },
)
</script>

<template>
  <div
    v-if="loading"
    class="flex h-screen items-center justify-center text-xs text-ink-secondary"
    role="status"
  >
    <Loader2 class="mr-2 size-4 animate-spin" aria-hidden="true" />
    正在进入章节创作台…
  </div>
  <ChapterStudioView
    v-else-if="view === 'studio' && runId != null && chapterKey"
    :key="`studio-${bookId}`"
    :book-id="bookId"
    :run-id="runId"
    :chapter-key="chapterKey"
    embedded
    @switch-chapter="handleSwitchChapter"
  />
  <ManualChapterStudioView
    v-else-if="view === 'manual'"
    :key="`manual-${bookId}`"
    :book-id="bookId"
    :chapter-key="manualChapterKey"
    @switch-chapter="handleSwitchChapter"
  />
  <CreatorView v-else :studio-entry="studioAvailable" />
</template>
