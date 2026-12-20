<script setup lang="ts">
/**
 * /creator/:id 入口：有整书任务时直接在当前 URL 呈现章节创作台（不跳 /studio）；
 * 无整书任务、整书能力不可用或 ?mode=pipeline 时渲染旧创作台，
 * 保留 AI 续写/润色/审校、章节管理、作品信息、正典、人审队列与流水线面板。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Loader2 } from 'lucide-vue-next'
import CreatorView from '@/views/CreatorView.vue'
import ChapterStudioView from '@/views/ChapterStudioView.vue'
import { getBookRun, listBookRuns } from '@/api/wholeBook'
import { pageChapterDrafts } from '@/api/chapters'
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
const view = ref<'studio' | 'legacy'>('legacy')
const hasRuns = ref(false)
const entries = ref<StudioRunChapters[]>([])
const runId = ref<number | null>(null)
const chapterKey = ref('')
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

async function init() {
  const token = ++resolutionToken
  const id = bookId.value
  const wantLegacy = route.query.mode === 'pipeline'
  if (!Number.isFinite(id) || id <= 0) {
    view.value = 'legacy'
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
    if (wantLegacy || !hasRuns.value) {
      view.value = 'legacy'
      return
    }
    const requested = await resolveRequested(route.query.chapter)
    if (token !== resolutionToken) return
    const entry = pickStudioEntry(list, requested)
    if (!entry) {
      view.value = 'legacy'
      return
    }
    runId.value = entry.runId
    chapterKey.value = entry.chapterKey
    view.value = 'studio'
  } catch {
    if (token !== resolutionToken) return
    entries.value = []
    hasRuns.value = false
    view.value = 'legacy'
  } finally {
    if (token === resolutionToken) loading.value = false
  }
}

function handleSwitchChapter(key: string) {
  chapterKey.value = key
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
    if (view.value !== 'studio' || value == null || value === '') return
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
    :book-id="bookId"
    :run-id="runId"
    :chapter-key="chapterKey"
    embedded
    @switch-chapter="handleSwitchChapter"
  />
  <CreatorView v-else :studio-entry="hasRuns" />
</template>
