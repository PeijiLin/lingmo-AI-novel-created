<script setup lang="ts">
/**
 * 阅读器（规范 3.2 / 4.2：窄栏衬线、墨线进度、翻页、阅读+1）
 * 墨线晕染：当前章节如墨滴晕开，读完留淡墨痕（与朱批「一红一墨」对偶）。
 * 阅读偏好与章节内位置仅存本地，不跨设备同步。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ArrowLeft, BookOpen, List, Minus, Plus, Settings2 } from 'lucide-vue-next'
import ReaderShell from '@/layouts/ReaderShell.vue'
import { Button, Sheet } from '@/components/ui'
import SpineInk from '@/components/base/SpineInk.vue'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useToast } from '@/composables/useToast'
import { useMotionPreference } from '@/composables/useMotionPreference'
import { getBookInfo, getChapterContent, pageChapters, reportChapterRead } from '@/api/books'
import { getWikiPage, listWikiPages } from '@/api/wiki'
import type { BookChapterVo, BookInfoVo, WikiPage, WikiPageDetail } from '@/api/types'
import { buildAliasIndex, segmentByAliases, type AliasEntry } from '@/utils/aliasHover'
import {
  isFinished,
  markFinished,
  readFinishedStorage,
  writeFinishedStorage,
  type FinishedMap,
} from '@/utils/readingFinish'
import { cn } from '@/utils/cn'
import { sanitizeDraftText } from '@/utils/draftText'
import { fetchAllPages } from '@/utils/pagination'
import { chapterLabel } from '@/utils/readerChapters'
import AnnotationPopover from '@/components/base/AnnotationPopover.vue'
import { addAnnotation, listAnnotations, renderAnnotatedText } from '@/utils/annotations'
import {
  scheduleProgressUpload,
  syncAnnotationsFromCloud,
  syncProgressFromCloud,
  uploadAnnotationCloud,
} from '@/utils/progressSync'
import { playSound, unlockSound } from '@/utils/sound'
import { isAuthenticated } from '@/utils/token'
import {
  parseReaderSettings,
  READER_SETTINGS_KEY,
  type ReaderSettings,
  type ReaderTheme,
} from '@/utils/readerSettings'
import {
  clampScrollY,
  getEntry,
  getLatestEntry,
  makeReadingEntry,
  readProgressStorage,
  resolveChapterId,
  setEntry,
  writeProgressStorage,
} from '@/utils/readingProgress'
import {
  markReported,
  readReportedStorage,
  shouldReport,
  writeReportedStorage,
  type ReportedMap,
} from '@/utils/readTracking'

const route = useRoute()
const toast = useToast()
const motion = useMotionPreference()

const bookId = Number(route.params.id)
const requestedChapterId = Number(route.query.chapterId) || undefined

const book = ref<BookInfoVo | null>(null)
const chapters = ref<BookChapterVo[]>([])
const current = ref<BookChapterVo | null>(null)
const content = ref('')
const loading = ref(false)
const loadError = ref<string | null>(null)
const chapterError = ref<string | null>(null)
const dirOpen = ref(false)
const catalogOpen = ref(true)
const progress = ref(0)

/* ---------------- 阅读偏好 ---------------- */

const settings = ref<ReaderSettings>(parseReaderSettings(readStorage(READER_SETTINGS_KEY)))
const chapterAnnotations = ref<ReturnType<typeof listAnnotations>>([])
const pendingQuote = ref('')
const settingsOpen = ref(false)
const lineHeights = [1.6, 1.75, 1.9, 2.1]
const themes: ReaderTheme[] = ['paper', 'sepia', 'night']
const themeLabels: Record<ReaderTheme, string> = { paper: '纸白', sepia: '护眼', night: '夜间' }

const readerStyle = computed(() => ({
  fontSize: `${settings.value.fontSize}px`,
  lineHeight: String(settings.value.lineHeight),
}))

function persistSettings() {
  writeStorage(READER_SETTINGS_KEY, JSON.stringify(settings.value))
}

function onSelectText() {
  if (!settings.value.annotations) return
  const sel = window.getSelection()?.toString().trim() ?? ''
  if (sel.length < 2) return
  pendingQuote.value = sel
}

function saveAnnotation(note: string) {
  const chapterId = current.value?.id
  if (!chapterId || !pendingQuote.value) return
  const ann = addAnnotation({ bookId, chapterId, quote: pendingQuote.value, note })
  // C4：登录后同步上云（失败静默，下次进阅读器再补推）
  void uploadAnnotationCloud(ann).catch(() => undefined)
  chapterAnnotations.value = listAnnotations(bookId, chapterId)
  pendingQuote.value = ''
  // 终审 Minor：游客批注只存本地，文案如实区分（progressSync 对游客已门控上云）
  toast.success('朱批已落', isAuthenticated() ? '已同步云端，其他设备可见' : '仅保存在本页，登录后可同步')
}

function stepFontSize(delta: number) {
  const next = Math.min(22, Math.max(16, settings.value.fontSize + delta))
  settings.value = { ...settings.value, fontSize: next }
  persistSettings()
}

function cycleLineHeight() {
  const i = lineHeights.indexOf(settings.value.lineHeight)
  settings.value = { ...settings.value, lineHeight: lineHeights[(i + 1) % lineHeights.length] }
  persistSettings()
}

function setTheme(theme: ReaderTheme) {
  settings.value = { ...settings.value, theme }
  persistSettings()
}

/* ---------------- 进度与阅读量 ---------------- */

const progressMap = ref(readProgressStorage())
const reported = ref<ReportedMap>(readReportedStorage())
const readDelta = ref(0)

/* ---------------- 角色浮注（wiki 别名） ---------------- */
const aliasEntries = ref<AliasEntry[]>([])

/**
 * 正文分段（单一数据源，避免重复渲染）：
 * 朱批命中优先整体着色，未命中的片段再按角色别名切分——两个开关可叠加生效。
 */
const bodySegments = computed<Array<{ text: string; annotationId?: string; entry?: AliasEntry }>>(() => {
  const base = settings.value.annotations
    ? renderAnnotatedText(content.value, chapterAnnotations.value)
    : [{ text: content.value }]
  if (!settings.value.aliases || aliasEntries.value.length === 0) {
    return base
  }
  return base.flatMap((seg) => {
    if (seg.annotationId) return [seg]
    return segmentByAliases(seg.text, aliasEntries.value).map((part) => ({ text: part.text, entry: part.entry }))
  })
})

function saveProgress(chapterId: number, scrollY: number) {
  const entry = makeReadingEntry(chapterId, scrollY)
  progressMap.value = setEntry(progressMap.value, bookId, entry)
  writeProgressStorage(progressMap.value)
  // C4：防抖上云（未登录时自动跳过）
  scheduleProgressUpload(bookId, entry, isFinished(finishedMap.value, bookId))
}

const idx = computed(() => chapters.value.findIndex((c) => c.id === current.value?.id))
const hasPrev = computed(() => idx.value > 0)
const hasNext = computed(() => idx.value >= 0 && idx.value < chapters.value.length - 1)
const nextChapter = computed(() => (hasNext.value ? chapters.value[idx.value + 1] : null))
/** 章号只拼一次：目录/正文标题/下一章预告共用同一展示名 */
const labelOf = (ch: BookChapterVo | null | undefined) =>
  chapterLabel(ch?.chapterName, ch?.chapterNum ?? undefined)
const finishedMap = ref<FinishedMap>(readFinishedStorage())
const bookFinished = computed(() => isFinished(finishedMap.value, bookId))

/** 书脊已读淡痕：只认本书进度记录里的章节，不靠「当前章之前都算读过」猜测 */
const readIds = computed(() =>
  Object.entries(progressMap.value)
    .filter(([key]) => key.startsWith(`${bookId}:`))
    .map(([, entry]) => entry.chapterId),
)

/** 换章才重播翻页动画；章内正文加载不重复触发 */
const pageKey = computed(() => current.value?.id ?? 0)

function onSpineSelect(index: number) {
  const target = chapters.value[index]
  if (target) void openChapter(target)
}

/** 目录按钮：≥lg 折叠/展开左侧常驻目录；<lg 打开抽屉 */
function openCatalog() {
  if (
    typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia('(min-width: 1024px)').matches
  ) {
    catalogOpen.value = !catalogOpen.value
  } else {
    dirOpen.value = true
  }
}

function selectChapter(ch: BookChapterVo) {
  dirOpen.value = false
  void openChapter(ch)
}

async function openChapter(chapter: BookChapterVo) {
  const chapterId = chapter.id
  if (!chapterId) return
  const previousId = current.value?.id
  if (previousId && previousId !== chapterId) saveProgress(previousId, window.scrollY)
  current.value = chapter
  content.value = ''
  chapterError.value = null
  loading.value = true
  try {
    const data = await getChapterContent(chapterId)
    content.value = sanitizeDraftText(data.content ?? '')
    chapterAnnotations.value = settings.value.annotations
      ? listAnnotations(bookId, chapterId)
      : []
    const entry = getEntry(progressMap.value, bookId, chapterId)
    const restoreY = entry ? entry.scrollY : 0
    await nextTick()
    requestAnimationFrame(() => {
      const max = document.documentElement.scrollHeight - document.documentElement.clientHeight
      window.scrollTo({ top: clampScrollY(restoreY, max) })
      onScroll()
    })
    if (shouldReport(reported.value, chapterId)) {
      reported.value = markReported(reported.value, chapterId)
      writeReportedStorage(reported.value)
      reportChapterRead(chapterId, bookId)
        .then(() => {
          readDelta.value += 1
        })
        .catch(() => undefined)
    }
  } catch (err) {
    const message = err instanceof Error ? err.message : '请稍后重试'
    chapterError.value = message
    toast.error('章节加载失败', message)
  } finally {
    loading.value = false
  }
}

function go(delta: number) {
  unlockSound()
  const next = chapters.value[idx.value + delta]
  if (next) {
    openChapter(next)
    playSound('pageTurn')
  }
}

function onScroll() {
  const el = document.documentElement
  const max = el.scrollHeight - el.clientHeight
  progress.value = max > 0 ? Math.min(1, window.scrollY / max) : 0
  // 末章读到近底部：本地盖「读完」印，幂等且不影响正文。
  // 末章不足一屏时 max<=0 恒定 progress=0、永远触发不了，整章可见即视为已读完（浏览器冒烟实测短末章盖不上章）。
  const reachedEnd = max <= 0 || progress.value >= 0.9
  if (!hasNext.value && chapters.value.length > 0 && reachedEnd && !bookFinished.value) {
    finishedMap.value = markFinished(finishedMap.value, bookId)
    writeFinishedStorage(finishedMap.value)
    // 首次打开末章即盖章时本地可能尚无进度条目：用当前章现场条目上行，
    // 否则 finished 只能等切章/SPA 离开才同步（整页刷新/关闭会丢这次上行）
    const latest = getLatestEntry(progressMap.value, bookId)
      ?? (current.value?.id ? makeReadingEntry(current.value.id, window.scrollY) : undefined)
    if (latest) scheduleProgressUpload(bookId, latest, true)
  }
}

function onKeydown(e: KeyboardEvent) {
  const target = e.target as HTMLElement | null
  if (target && (target.isContentEditable || ['INPUT', 'TEXTAREA', 'SELECT'].includes(target.tagName))) {
    return
  }
  if (e.key === 'ArrowLeft' && hasPrev.value) {
    e.preventDefault()
    go(-1)
  } else if (e.key === 'ArrowRight' && hasNext.value) {
    e.preventDefault()
    go(1)
  }
}

watch(dirOpen, async (open) => {
  if (!open) return
  await nextTick()
  document
    .querySelector(`[data-chapter-id="${current.value?.id}"]`)
    ?.scrollIntoView({ block: 'nearest' })
})

/** 别名索引不阻塞正文；只取正典角色页，上限 60 页防止首屏请求风暴 */
async function loadAliases() {
  // T20 游客：Wiki 接口需登录，游客只读纯文本（避免 40100 广播跳登录打断阅读）
  if (!isAuthenticated()) {
    aliasEntries.value = []
    return
  }
  try {
    const pages: WikiPage[] = (await listWikiPages(bookId, {
      entityType: 'CHARACTER',
      status: 'CANON',
    })) ?? []
    const details: Record<number, WikiPageDetail> = {}
    const slice = pages.filter((p) => p.id != null).slice(0, 60)
    await Promise.all(
      slice.map(async (page) => {
        try {
          details[page.id!] = await getWikiPage(page.id!)
        } catch {
          /* 单页详情失败不影响其他别名 */
        }
      }),
    )
    aliasEntries.value = buildAliasIndex(slice, details, pages)
  } catch {
    aliasEntries.value = []
  }
}

async function load() {
  loading.value = true
  loadError.value = null
  void loadAliases()
  try {
    book.value = await getBookInfo(bookId)
    const records = await fetchAllPages((pageNum, pageSize) => pageChapters({ pageNum, pageSize, bookInfoId: bookId }))
    chapters.value = records.sort((a, b) => (a.chapterNum ?? 0) - (b.chapterNum ?? 0))
    // C4：选定续读章节前先与云端合并进度/读完标记并同步批注（失败静默用本地）
    const synced = await syncProgressFromCloud(bookId, progressMap.value, finishedMap.value)
    progressMap.value = synced.map
    finishedMap.value = synced.finishedMap
    writeProgressStorage(progressMap.value)
    writeFinishedStorage(finishedMap.value)
    await syncAnnotationsFromCloud(bookId)
    const chapterIds = chapters.value.map((c) => c.id).filter((id): id is number => !!id)
    const savedId = resolveChapterId(getLatestEntry(progressMap.value, bookId), chapterIds)
    const targetId = requestedChapterId ?? savedId
    const target =
      chapters.value.find((c) => c.id === targetId)
      ?? chapters.value[0]
      ?? chapters.value[0]
      ?? null
    if (target) await openChapter(target)
  } catch (err) {
    const message = err instanceof Error ? err.message : '请稍后重试'
    loadError.value = message
    toast.error('阅读页加载失败', message)
  } finally {
    loading.value = false
  }
}

function readStorage(key: string, session = false): string | null {
  try {
    return (session ? sessionStorage : localStorage).getItem(key)
  } catch {
    return null
  }
}

function writeStorage(key: string, value: string, session = false) {
  try {
    (session ? sessionStorage : localStorage).setItem(key, value)
  } catch {
    /* 存储不可用时静默降级 */
  }
}

onMounted(() => {
  window.addEventListener('scroll', onScroll, { passive: true })
  window.addEventListener('keydown', onKeydown)
  load()
})

onBeforeUnmount(() => {
  if (current.value?.id) saveProgress(current.value.id, window.scrollY)
  window.removeEventListener('scroll', onScroll)
  window.removeEventListener('keydown', onKeydown)
})
</script>

<template>
  <ReaderShell
    :theme="settings.theme"
    :back-to="`/book/${bookId}`"
    back-label="作品详情"
    :force-show-bar="settingsOpen"
    :catalog-open="catalogOpen"
  >
    <template #title>
      <h2 class="min-w-0 truncate text-center font-book text-body font-semibold text-ink">
        {{ book?.bookName }}{{ current ? ` · ${current.chapterName}` : '' }}
      </h2>
    </template>
    <template #actions>
      <span class="hidden text-caption text-ink-tertiary sm:inline">{{ (book?.visitCount ?? 0) + readDelta }} 阅读</span>
      <button
        type="button"
        aria-label="目录"
        :aria-expanded="catalogOpen"
        class="inline-flex h-8 items-center gap-1 rounded-md px-2 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        @click="openCatalog"
      >
        <List class="size-4" />
        <span class="hidden lg:inline">目录</span>
      </button>
      <button
        type="button"
        aria-label="阅读设置"
        :aria-expanded="settingsOpen"
        class="inline-flex size-8 items-center justify-center rounded-md text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        @click="settingsOpen = !settingsOpen"
      >
        <Settings2 class="size-4" />
      </button>
    </template>
    <template #catalog>
      <div class="flex h-full flex-col">
        <div class="flex items-center justify-between border-b border-mist-line px-3 py-2.5">
          <span class="text-xs font-medium text-ink">目录</span>
          <span class="text-caption text-ink-tertiary">{{ chapters.length }} 章</span>
        </div>
        <ul class="flex-1 space-y-0.5 overflow-y-auto px-2 py-2">
          <li v-for="ch in chapters" :key="ch.id">
            <button
              type="button"
              :class="cn(
                'flex w-full items-center justify-between rounded-md px-2.5 py-2 text-left text-body-sm transition-colors duration-150 ease-[var(--ease-paper)]',
                'hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
                current?.id === ch.id ? 'bg-ink-indigo/8 text-ink-indigo' : 'text-ink-secondary',
              )"
              @click="selectChapter(ch)"
            >
              <span class="truncate">{{ labelOf(ch) }}</span>
              <BookOpen v-if="current?.id === ch.id" class="size-3.5 shrink-0 text-cinnabar" />
            </button>
          </li>
        </ul>
      </div>
    </template>

      <!-- 窄屏顶部墨线；宽屏由右侧书脊承担进度 -->
      <div class="pointer-events-none fixed inset-x-0 top-0 z-[var(--z-bottom-nav)] h-0.5 bg-mist-line lg:hidden">
        <div
          data-reading-progress
          class="h-full origin-left bg-ink-indigo transition-transform duration-150 ease-[var(--ease-paper)]"
          :style="{ transform: `scaleX(${progress})` }"
        />
      </div>

      <!-- 宽屏书脊：章刻度 / 墨滴 / 已读淡痕 -->
      <SpineInk
        :chapters="chapters"
        :current-index="idx"
        :progress="progress"
        :read-ids="readIds"
        @select="onSpineSelect"
      />

      <div class="mx-auto max-w-2xl px-6 py-8 sm:px-8">
      <!-- 阅读偏好面板 -->
      <div
        v-if="settingsOpen"
        class="mt-4 flex flex-wrap items-center gap-x-6 gap-y-3 rounded-lg border border-mist-line bg-paper-surface px-4 py-3 text-xs text-ink-secondary"
      >
        <div class="flex items-center gap-2">
          <span>字号</span>
          <button
            type="button"
            aria-label="减小字号"
            class="inline-flex size-6 items-center justify-center rounded-sm border border-mist-line transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            @click="stepFontSize(-1)"
          >
            <Minus class="size-3" />
          </button>
          <span class="w-5 text-center font-medium text-ink">{{ settings.fontSize }}</span>
          <button
            type="button"
            aria-label="增大字号"
            class="inline-flex size-6 items-center justify-center rounded-sm border border-mist-line transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            @click="stepFontSize(1)"
          >
            <Plus class="size-3" />
          </button>
        </div>
        <button
          type="button"
          class="rounded-sm border border-mist-line px-2 py-1 transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          @click="cycleLineHeight"
        >
          行高 {{ settings.lineHeight }}
        </button>
        <div class="flex items-center gap-1">
          <button
            v-for="theme in themes"
            :key="theme"
            type="button"
            :aria-pressed="settings.theme === theme"
            :class="cn(
              'rounded-sm border px-2 py-1 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
              settings.theme === theme
                ? 'border-cinnabar/50 bg-cinnabar-wash text-cinnabar'
                : 'border-mist-line hover:text-ink',
            )"
            @click="setTheme(theme)"
          >
            {{ themeLabels[theme] }}
          </button>
        </div>
        <button
          type="button"
          :aria-pressed="settings.aliases"
          :class="cn(
            'rounded-sm border px-2 py-1 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
            settings.aliases
              ? 'border-cinnabar/50 bg-cinnabar-wash text-cinnabar'
              : 'border-mist-line hover:text-ink',
          )"
          title="角色浮注：正典角色在正文中的浮注标注"
          @click="settings = { ...settings, aliases: !settings.aliases }; persistSettings()"
        >
          角色浮注{{ settings.aliases ? '开' : '关' }}
        </button>
        <button
          type="button"
          :aria-pressed="settings.annotations"
          :class="cn(
            'rounded-sm border px-2 py-1 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
            settings.annotations
              ? 'border-cinnabar/50 bg-cinnabar-wash text-cinnabar'
              : 'border-mist-line hover:text-ink',
          )"
          title="朱批：显示我的划线批注"
          @click="settings = { ...settings, annotations: !settings.annotations }; persistSettings()"
        >
          朱批{{ settings.annotations ? '开' : '关' }}
        </button>
        <button
          type="button"
          :aria-pressed="motion.enabled.value"
          :class="cn(
            'rounded-sm border px-2 py-1 transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
            motion.enabled.value
              ? 'border-cinnabar/50 bg-cinnabar-wash text-cinnabar'
              : 'border-mist-line hover:text-ink',
          )"
          title="动效：翻页与入场动画开关"
          @click="motion.toggle()"
        >
          动效{{ motion.enabled.value ? '开' : '关' }}
        </button>
      </div>

      <InkError
        v-if="loadError && chapters.length === 0"
        class="mt-8"
        title="阅读页加载失败"
        :description="loadError"
        @retry="load"
      />

      <!-- 正文：窄栏衬线；换章时纸页从右侧滑入 -->
      <div
        v-if="!(loadError && chapters.length === 0)"
        class="mt-10 overflow-x-clip perspective-[1000px]"
        :style="readerStyle"
      >
        <div
          :key="pageKey"
          data-page-sheet
          :class="motion.enabled.value ? 'motion-page-enter' : ''"
        >
          <article v-if="chapterError" class="font-read">
            <InkError
              title="章节加载失败"
              :description="chapterError"
              @retry="current && openChapter(current)"
            />
          </article>

          <article v-else-if="loading && !content" class="space-y-4 font-read">
            <div v-for="i in 8" :key="i" class="h-4 animate-pulse rounded bg-mist-line/60" />
          </article>

          <article v-else class="font-read text-justify text-ink" @mouseup="onSelectText">
            <h1 class="mb-6 text-center font-book text-2xl font-semibold">{{ labelOf(current) }}</h1>
            <div class="whitespace-pre-wrap">
              <template v-for="(seg, i) in bodySegments" :key="i">
                <mark v-if="seg.annotationId" class="bg-cinnabar-wash text-ink" :data-annotation="seg.annotationId">{{ seg.text }}</mark>
                <span v-else-if="seg.entry" class="alias-mark" :data-alias="seg.entry.alias" tabindex="0">
                  {{ seg.text }}
                  <span class="alias-card" role="tooltip">
                    <strong>{{ seg.entry.title }}</strong>
                    <span>{{ seg.entry.summary }}</span>
                  </span>
                </span>
                <template v-else>{{ seg.text }}</template>
              </template>
            </div>
          </article>
          <AnnotationPopover
            v-if="pendingQuote"
            :quote="pendingQuote"
            class="fixed bottom-[calc(4.75rem+env(safe-area-inset-bottom))] left-1/2 z-50 w-72 -translate-x-1/2 sm:bottom-6"
            @save="saveAnnotation"
            @cancel="pendingQuote = ''"
          />
        </div>
      </div>

      <InkEmpty v-if="!loading && !loadError && chapters.length === 0" text="这本书还没有可读章节。" />

      <!-- 翻页 -->
      <!-- T17：下一章入口只保留章末折页预告卡，分页条不再重复 -->
      <nav v-if="chapters.length" class="mt-12 flex items-center justify-center gap-6 border-t border-mist-line pt-6">
        <Button variant="outline" :disabled="!hasPrev" @click="go(-1)">
          <ArrowLeft class="size-4" />
          上一章
        </Button>
        <span class="text-xs text-ink-tertiary">{{ idx + 1 }} / {{ chapters.length }}</span>
      </nav>

      <!-- 章末：墨尽分隔 + 下一章折页预告；末章盖「读完」印 -->
      <section v-if="hasNext && nextChapter" data-chapter-end class="mx-auto mt-10 max-w-2xl px-6 sm:px-8">
        <div class="chapter-end-ink" aria-hidden="true">墨尽</div>
        <button
          type="button"
          class="next-fold group flex w-full items-center justify-between gap-3 rounded-r-md border border-l-2 border-l-cinnabar/50 border-mist-line bg-paper-surface px-4 py-3 text-left transition-transform duration-[var(--dur-page)] ease-[var(--ease-paper)] hover:translate-x-1 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          @click="go(1)"
        >
          <span>
            <span class="block text-caption tracking-wide text-ink-tertiary">下一章 · 折页预告</span>
            <span class="font-book text-sm text-ink">{{ labelOf(nextChapter) }}</span>
          </span>
          <span class="font-book text-xs text-cinnabar">翻过去 →</span>
        </button>
      </section>
      <section v-else-if="chapters.length" data-book-end class="mx-auto mt-10 max-w-2xl px-6 text-center sm:px-8">
        <div class="chapter-end-ink" aria-hidden="true">墨尽 · 全书终</div>
        <span
          v-if="bookFinished"
          data-finish-seal
          class="finish-seal motion-seal mx-auto mt-6 flex size-14 rotate-[-8deg] items-center justify-center rounded-sm border-2 border-cinnabar font-book text-lg font-bold text-cinnabar"
          aria-label="已读完"
        >读完</span>
      </section>
    </div>

    <!-- 目录抽屉 -->
    <Sheet v-model:open="dirOpen" title="目录" width-class="w-[min(92vw,20rem)]">
      <ul class="space-y-0.5">
        <li v-for="ch in chapters" :key="ch.id">
          <button
            type="button"
            :data-chapter-id="ch.id"
            :class="cn(
              'flex w-full items-center justify-between rounded-md px-2.5 py-2 text-left text-[13px] transition-colors duration-150 ease-[var(--ease-paper)]',
              'hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
              current?.id === ch.id ? 'bg-ink-indigo/8 text-ink-indigo' : 'text-ink-secondary',
            )"
            @click="dirOpen = false; openChapter(ch)"
          >
            <span class="truncate">{{ labelOf(ch) }}</span>
            <BookOpen v-if="current?.id === ch.id" class="size-3.5 shrink-0 text-cinnabar" />
          </button>
        </li>
      </ul>
    </Sheet>
  </ReaderShell>
</template>

<style scoped>
/* 角色浮注：点状下划线 + 纸面小签；只展示，不遮挡正文排版 */
.alias-mark {
  position: relative;
  cursor: help;
  text-decoration-line: underline;
  text-decoration-style: dotted;
  text-decoration-color: var(--cinnabar);
  text-underline-offset: 3px;
  outline: none;
}

.alias-card {
  position: absolute;
  left: 50%;
  bottom: calc(100% + 6px);
  z-index: 30;
  display: none;
  min-width: 9rem;
  max-width: 16rem;
  transform: translateX(-50%);
  border: 1px solid var(--mist-line);
  border-radius: 0.25rem;
  background: var(--paper-surface);
  padding: 0.4rem 0.6rem;
  box-shadow: var(--shadow-card);
  font-size: 11px;
  line-height: 1.5;
  text-align: left;
  white-space: normal;
}

.alias-card strong {
  display: block;
  font-family: var(--font-book);
  color: var(--ink);
}

.alias-card span {
  color: var(--ink-secondary);
}

.alias-mark:hover .alias-card,
.alias-mark:focus-visible .alias-card {
  display: block;
}

/* 章末墨尽：一条淡墨分隔，字随墨色沉下去 */
.chapter-end-ink {
  position: relative;
  margin-bottom: 1.25rem;
  color: var(--mist);
  font-family: var(--font-book);
  font-size: 11px;
  letter-spacing: 0.4em;
  text-align: center;
}

.chapter-end-ink::before,
.chapter-end-ink::after {
  position: absolute;
  top: 50%;
  width: 28%;
  height: 1px;
  background: linear-gradient(90deg, transparent, var(--mist-line));
  content: '';
}

.chapter-end-ink::before {
  left: 8%;
}

.chapter-end-ink::after {
  right: 8%;
  transform: scaleX(-1);
}

.finish-seal {
  background: var(--paper-surface);
  box-shadow: 0 1px 4px rgba(46, 64, 84, 0.1);
}
</style>
