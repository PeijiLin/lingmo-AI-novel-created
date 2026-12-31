<script setup lang="ts">
/**
 * 发现（纸墨 2.0）：分类书目纸面陈列；顶部「发现 / 排行」分段切换。
 * 加载失败走 InkError，与空态严格区分。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RouterLink, useRoute, useRouter } from 'vue-router'
import { Flame, RefreshCw } from 'lucide-vue-next'
import { Button, Input, PageHeader, SegmentedControl, Select, Skeleton, type SelectOption } from '@/components/ui'
import BookCover from '@/components/base/BookCover.vue'
import BookScrollCard from '@/components/base/BookScrollCard.vue'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useToast } from '@/composables/useToast'
import { listCategories, listRanking, pageBooks, searchBooks } from '@/api/books'
import { formatVisitCount, sanitizeRanking } from '@/utils/ranking'
import type { BookCategoryVo, BookInfoVo } from '@/api/types'

const route = useRoute()
const router = useRouter()
const toast = useToast()

const categories = ref<BookCategoryVo[]>([])
const activeCategory = ref<number | null>(null) // null = 全部
const books = ref<BookInfoVo[]>([])
const loading = ref(false)
const errorMessage = ref<string | null>(null)

/** 顶部分段：发现 / 排行（排行路由保留可直达） */
const VIEW_OPTIONS = [
  { label: '发现', value: 'discover' },
  { label: '排行', value: 'ranking' },
]
function onViewChange(value: string) {
  if (value === 'ranking') void router.push('/ranking')
}

/** B5 标签筛选：输入停顿 300ms 或回车后生效，空值表示不筛选 */
const tagKeyword = ref('')
let tagTimer: ReturnType<typeof setTimeout> | null = null

function onTagInput() {
  if (tagTimer) clearTimeout(tagTimer)
  tagTimer = setTimeout(() => loadBooks(), 300)
}

function onTagEnter() {
  if (tagTimer) clearTimeout(tagTimer)
  tagTimer = null
  void loadBooks()
}

onBeforeUnmount(() => {
  if (tagTimer) clearTimeout(tagTimer)
  if (searchTimer) clearTimeout(searchTimer)
})

/* ---------------- 关键词搜索（C1）：与标签筛选同款防抖，回车立即触发 */

const searchKeyword = ref(typeof route.query.keyword === 'string' ? route.query.keyword : '')
let searchTimer: ReturnType<typeof setTimeout> | null = null

function onSearchInput() {
  if (searchTimer) clearTimeout(searchTimer)
  searchTimer = setTimeout(() => loadBooks(), 300)
}

function onSearchEnter() {
  if (searchTimer) clearTimeout(searchTimer)
  searchTimer = null
  void loadBooks()
}

/** 顶栏搜索跳转到发现页时同步关键词（已在发现页时也要刷新结果） */
watch(
  () => route.query.keyword,
  (value) => {
    const next = typeof value === 'string' ? value : ''
    if (next !== searchKeyword.value) {
      searchKeyword.value = next
      void loadBooks()
    }
  },
)

async function loadCategories() {
  try {
    const map = await listCategories()
    const all: BookCategoryVo[] = Object.values(map ?? {}).flat()
    categories.value = all
  } catch {
    // 分类加载失败不阻塞书目
  }
}

/* ---------------- T8 分页与排序：筛选条件变化回第一页，「加载更多」追加下一页 ---------------- */

type SortMode = 'LATEST' | 'HOTTEST' | 'WORD_COUNT'

const SORT_OPTIONS: SelectOption[] = [
  { label: '最新', value: 'LATEST' },
  { label: '最热', value: 'HOTTEST' },
  { label: '字数最多', value: 'WORD_COUNT' },
]

const PAGE_SIZE = 24
const pageNum = ref(1)
const totalBooks = ref(0)
const sortMode = ref<SortMode>('LATEST')
const hasMore = computed(() => books.value.length < totalBooks.value)

/* 热门作品条带：仅默认无筛选且榜单 ≥ 2 本时显示，失败静默隐藏不阻塞书目 */
const featuredBooks = ref<BookInfoVo[]>([])
const showFeatured = computed(
  () =>
    activeCategory.value === null &&
    !searchKeyword.value.trim() &&
    !tagKeyword.value.trim() &&
    featuredBooks.value.length >= 2,
)

/* 在途请求序号：筛选/排序/关键词多路触发并发拉取时，只有最新一次的响应可生效，
   否则慢到的旧响应会覆盖新结果、甚至把旧分类的一页拼进新列表（同 useBookRun 轮询守卫口径） */
let loadSeq = 0

async function loadBooks(append = false) {
  if (!append) pageNum.value = 1
  const seq = ++loadSeq
  loading.value = true
  errorMessage.value = null
  try {
    const keyword = searchKeyword.value.trim()
    const page = keyword
      ? await searchBooks(keyword, pageNum.value, PAGE_SIZE, sortMode.value)
      : await pageBooks({
          pageNum: pageNum.value,
          pageSize: PAGE_SIZE,
          categoryId: activeCategory.value ?? undefined,
          tag: tagKeyword.value.trim() || undefined,
          sortMode: sortMode.value,
        })
    if (seq !== loadSeq) return
    const records = page.records ?? []
    books.value = append ? [...books.value, ...records] : records
    totalBooks.value = page.total ?? records.length
  } catch (err) {
    if (seq !== loadSeq) return
    errorMessage.value = err instanceof Error ? err.message : '请稍后重试'
    toast.error('书目加载失败', err instanceof Error ? err.message : undefined)
    if (append) pageNum.value -= 1
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

function loadMore() {
  if (loading.value || !hasMore.value) return
  pageNum.value += 1
  void loadBooks(true)
}

function onSortChange(value: string | undefined) {
  if (!value) return
  const next = value as SortMode
  if (next === sortMode.value) return
  sortMode.value = next
  void loadBooks()
}

function pickCategory(id: number | null) {
  activeCategory.value = id
  void loadBooks()
}

const spotlightBook = computed<BookInfoVo | null>(() => featuredBooks.value[0] ?? null)
const editorialPicks = computed<BookInfoVo[]>(() => featuredBooks.value.slice(1, 5))

function spotlightMetaParts(book: BookInfoVo): string[] {
  const parts: string[] = [book.authorName || '佚名']
  if (book.categoryName) parts.push(book.categoryName)
  if (typeof book.wordCount === 'number' && book.wordCount > 0) {
    parts.push(`${formatVisitCount(book.wordCount)} 字`)
  }
  if (typeof book.visitCount === 'number' && book.visitCount > 0) {
    parts.push(`${formatVisitCount(book.visitCount)} 阅读`)
  }
  return parts
}

function pickMetaLine(book: BookInfoVo): string {
  const parts: string[] = [book.authorName || '佚名']
  if (book.categoryName) parts.push(book.categoryName)
  if (typeof book.wordCount === 'number' && book.wordCount > 0) {
    parts.push(`${formatVisitCount(book.wordCount)} 字`)
  }
  return parts.join(' · ')
}

function pillClass(active: boolean): string {
  return [
    'inline-flex h-8 shrink-0 items-center rounded-full px-3.5 text-body-sm font-medium transition-colors duration-150 ease-[var(--ease-paper)]',
    'focus-visible:outline-solid focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ink-indigo/60',
    active
      ? 'border border-ink-indigo/30 bg-ink-indigo/10 text-ink-indigo'
      : 'liquid-glass-control text-ink-secondary hover:text-ink',
  ].join(' ')
}

async function loadFeatured() {
  try {
    featuredBooks.value = sanitizeRanking(await listRanking(6, 'TOTAL'))
  } catch {
    featuredBooks.value = []
  }
}

function refreshDiscover() {
  void Promise.all([loadBooks(), loadFeatured()])
}

onMounted(async () => {
  await Promise.all([loadCategories(), loadFeatured(), loadBooks()])
})
</script>

<template>
  <div>
    <PageHeader title="发现" description="在别人的作品里，找到下一部要写的理由。">
      <template #actions>
        <SegmentedControl
          :options="VIEW_OPTIONS"
          model-value="discover"
          aria-label="发现与排行切换"
          size="sm"
          @update:model-value="onViewChange"
        />
        <button
          type="button"
          aria-label="刷新"
          title="刷新"
          :disabled="loading"
          class="liquid-glass-control inline-flex size-9 items-center justify-center rounded-full text-ink-secondary hover:text-ink focus-visible:outline-solid focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ink-indigo/60 disabled:pointer-events-none disabled:opacity-50"
          @click="refreshDiscover"
        >
          <RefreshCw :class="['size-4', loading && 'animate-spin']" aria-hidden="true" />
        </button>
      </template>
    </PageHeader>

    <!-- 吸顶双层筛选栏：适配 64px 液态玻璃顶栏，上层分类胶囊，下层搜索/标签/排序与计数 -->
    <div
      data-discover-filter-bar
      class="sticky top-16 z-20 -mx-4 mt-5 border-b border-mist-line/80 bg-paper/90 px-4 py-3 backdrop-blur-md sm:-mx-6 sm:px-6"
    >
      <div class="space-y-2.5">
        <nav
          class="-mx-1 flex min-w-0 items-center gap-1.5 overflow-x-auto whitespace-nowrap px-1 py-1.5"
          aria-label="分类筛选"
        >
          <button
            type="button"
            :aria-pressed="activeCategory === null"
            :class="pillClass(activeCategory === null)"
            @click="pickCategory(null)"
          >
            全部
          </button>
          <button
            v-for="cat in categories"
            :key="cat.id"
            type="button"
            :aria-pressed="activeCategory === cat.id"
            :class="pillClass(activeCategory === cat.id)"
            @click="pickCategory(cat.id ?? null)"
          >
            {{ cat.categoryName }}
          </button>
        </nav>

        <div class="flex flex-wrap items-center justify-between gap-2.5">
          <div class="flex min-w-0 flex-1 flex-wrap items-center gap-2 sm:flex-nowrap">
            <div class="w-44 min-w-0 flex-1 sm:w-56 sm:flex-none lg:w-64">
              <Input
                v-model="searchKeyword"
                placeholder="搜书名或作者，如 雾港"
                maxlength="50"
                data-book-search
                aria-label="搜索书名或作者"
                @input="onSearchInput"
                @keyup.enter="onSearchEnter"
              />
            </div>
            <div class="w-36 min-w-0 flex-1 sm:w-44 sm:flex-none">
              <Input
                v-model="tagKeyword"
                placeholder="按标签筛选，如 悬疑"
                maxlength="20"
                data-tag-filter
                aria-label="按标签筛选"
                @input="onTagInput"
                @keyup.enter="onTagEnter"
              />
            </div>
            <div data-sort-select class="w-28 shrink-0">
              <Select
                :model-value="sortMode"
                :options="SORT_OPTIONS"
                placeholder="排序"
                aria-label="排序方式"
                @update:model-value="onSortChange"
              />
            </div>
          </div>
          <p
            v-if="!loading && !errorMessage"
            data-discover-total
            class="hidden shrink-0 text-caption tabular-nums text-ink-tertiary lg:block"
          >
            共 {{ totalBooks.toLocaleString('en-US') }} 部作品
          </p>
        </div>
      </div>
    </div>

    <!-- 编辑精选橱窗（默认无筛选且实时榜单 ≥ 2 本时展示，点阵画布与门户/工作台统一） -->
    <section
      v-if="showFeatured"
      data-discover-featured
      class="stage-dotted-grid mt-6 rounded-xl border border-mist-line p-4 shadow-card sm:p-5"
      aria-label="编辑精选 · 热门作品"
    >
      <div class="mb-4 flex items-center justify-between gap-2">
        <h2 class="flex items-center gap-1.5 font-book text-body-lg font-semibold text-ink">
          <Flame class="size-4 text-cinnabar" aria-hidden="true" />
          <span>编辑精选 · 热门作品</span>
        </h2>
        <RouterLink
          to="/ranking"
          class="shrink-0 rounded-sm text-body-sm font-medium text-ink-indigo transition-colors hover:text-ink-indigo/80 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        >
          查看全部排行 →
        </RouterLink>
      </div>

      <div class="grid grid-cols-1 gap-4 lg:grid-cols-12">
        <div v-if="spotlightBook" data-discover-spotlight class="lg:col-span-5">
          <RouterLink
            :to="`/book/${spotlightBook.id}`"
            class="group flex h-full gap-4 rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card transition-all duration-200 ease-[var(--ease-paper)] hover:-translate-y-0.5 hover:border-ink-indigo/35 hover:shadow-card-hover focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          >
            <div class="w-24 shrink-0 sm:w-28">
              <BookCover
                :src="spotlightBook.picUrl"
                :title="spotlightBook.bookName"
                class="aspect-[4/5] w-full rounded-md border border-mist-line/80 shadow-card transition-transform duration-300 ease-[var(--ease-paper)] group-hover:scale-[1.02]"
              />
            </div>
            <div class="flex min-w-0 flex-1 flex-col">
              <div class="flex flex-wrap items-center gap-2">
                <span class="inline-flex items-center rounded-full border border-cinnabar/25 bg-cinnabar-wash px-2 py-0.5 text-caption font-medium text-cinnabar">
                  榜首精选
                </span>
              </div>
              <h3 class="mt-2 line-clamp-2 font-book text-title font-semibold leading-snug text-ink transition-colors group-hover:text-ink-indigo">
                {{ spotlightBook.bookName }}
              </h3>
              <p class="mt-1.5 flex flex-wrap items-center gap-x-1.5 gap-y-0.5 text-caption tabular-nums text-ink-tertiary">
                <template v-for="(part, idx) in spotlightMetaParts(spotlightBook)" :key="idx">
                  <span v-if="idx > 0" aria-hidden="true">·</span>
                  <span>{{ part }}</span>
                </template>
              </p>
              <p class="mt-2.5 line-clamp-3 text-body-sm leading-relaxed text-ink-secondary">
                {{ spotlightBook.bookDesc?.trim() || '暂无简介' }}
              </p>
              <span class="mt-auto pt-3 text-body-sm font-medium text-ink-indigo transition-transform duration-150 ease-[var(--ease-paper)] group-hover:translate-x-0.5">
                进入详情试读 →
              </span>
            </div>
          </RouterLink>
        </div>

        <div
          v-if="editorialPicks.length > 0"
          data-discover-editorial-picks
          class="grid grid-cols-1 content-start items-start gap-3 sm:grid-cols-2 lg:col-span-7"
        >
          <RouterLink
            v-for="book in editorialPicks"
            :key="book.id"
            :to="`/book/${book.id}`"
            data-discover-editorial-pick
            class="group flex items-start gap-3 rounded-lg border border-mist-line bg-paper-surface p-3 shadow-card transition-all duration-200 ease-[var(--ease-paper)] hover:-translate-y-0.5 hover:border-ink-indigo/35 hover:shadow-card-hover focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          >
            <div class="w-14 shrink-0">
              <BookCover
                :src="book.picUrl"
                :title="book.bookName"
                compact
                class="aspect-[4/5] w-full rounded-sm border border-mist-line/80 transition-transform duration-300 ease-[var(--ease-paper)] group-hover:scale-[1.03]"
              />
            </div>
            <div class="flex min-w-0 flex-1 flex-col">
              <h3 class="line-clamp-1 font-book text-body font-semibold text-ink transition-colors group-hover:text-ink-indigo">
                {{ book.bookName }}
              </h3>
              <p class="mt-0.5 truncate text-caption tabular-nums text-ink-tertiary" :title="pickMetaLine(book)">
                {{ pickMetaLine(book) }}
              </p>
              <p
                v-if="book.bookDesc?.trim()"
                class="mt-1.5 line-clamp-1 text-caption text-ink-secondary"
              >
                {{ book.bookDesc.trim() }}
              </p>
            </div>
          </RouterLink>
        </div>
      </div>
    </section>

    <!-- 书卷陈列 -->
    <section class="mt-6" aria-label="书目">
      <div v-if="loading" class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6">
        <div v-for="i in 12" :key="i" class="space-y-2">
          <Skeleton class="aspect-[4/5] w-full rounded-lg" />
          <Skeleton class="h-4 w-3/4" />
        </div>
      </div>

      <InkError
        v-else-if="errorMessage"
        title="书目加载失败"
        :description="errorMessage"
        @retry="loadBooks()"
      />

      <InkEmpty
        v-else-if="books.length === 0"
        :text="searchKeyword.trim() ? '没有找到相关作品，换个关键词试试。' : '暂无书目'"
        :description="searchKeyword.trim() ? undefined : '快去创作一部，或换个分类看看。'"
      />

      <div v-else class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6">
        <BookScrollCard
          v-for="(book, index) in books"
          :key="book.id"
          :book="book"
          :link-to="`/book/${book.id}`"
          :style="{ '--stagger-index': Math.min(index, 8) }"
          class="motion-stagger"
        />
      </div>

      <div v-if="books.length > 0 && !errorMessage" class="mt-8 flex flex-col items-center gap-2">
        <Button v-if="hasMore" variant="outline" size="sm" :loading="loading" @click="loadMore">加载更多</Button>
        <p v-else class="text-caption text-ink-tertiary">已显示全部 {{ totalBooks }} 本</p>
      </div>
    </section>
  </div>
</template>
