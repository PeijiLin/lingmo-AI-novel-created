<script setup lang="ts">
/**
 * 我的书架（纸墨 2.0）：藏书 + 阅读进度。
 * 书卡主体直达上次阅读章（无进度时回退详情）；「继续阅读」区保留直达入口。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { RefreshCw } from 'lucide-vue-next'
import { Button, PageHeader, Skeleton } from '@/components/ui'
import BookCover from '@/components/base/BookCover.vue'
import BookScrollCard from '@/components/base/BookScrollCard.vue'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useToast } from '@/composables/useToast'
import { listShelfBooks, removeFromBookshelf } from '@/api/shelf'
import { listMyBookProgress } from '@/api/progress'
import { getBookInfo } from '@/api/books'
import type { BookInfoVo, ContinueReadingVo } from '@/api/types'
import { readFinishedStorage, isFinished, type FinishedMap } from '@/utils/readingFinish'
import { countUnfinishedReading, mergeContinueReading, type ContinueReadingItem } from '@/utils/bookshelf'
import { readProgressStorage } from '@/utils/readingProgress'

const router = useRouter()
const toast = useToast()

const books = ref<BookInfoVo[]>([])
const loading = ref(false)
const errorMessage = ref<string | null>(null)

/** 每本书最近阅读的章节 id（书卡直达续读用） */
const latestChapter = ref<Record<number, number>>({})
const finishedMap = ref<FinishedMap>({})

function loadProgress() {
  const map = readProgressStorage()
  const latest: Record<number, number> = {}
  const chapters: Record<number, number> = {}
  for (const [key, entry] of Object.entries(map)) {
    const bookId = Number(key.split(':')[0])
    if (!Number.isInteger(bookId) || bookId <= 0) continue
    if (!latest[bookId] || entry.updatedAt > latest[bookId]) {
      latest[bookId] = entry.updatedAt
      if (entry.chapterId > 0) chapters[bookId] = entry.chapterId
    }
  }
  latestChapter.value = chapters
  finishedMap.value = readFinishedStorage()
}

async function loadBooks() {
  loading.value = true
  errorMessage.value = null
  try {
    const page = await listShelfBooks(1, 24)
    books.value = page.records ?? []
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : '请稍后重试'
    toast.error('书架加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    loading.value = false
  }
}

const removingId = ref<number | null>(null)

/** 移出书架（A5）：只删本人书架行，书籍本身与阅读进度保留；成功后就地剔除不重拉 */
async function removeBook(book: BookInfoVo) {
  if (!book.id || removingId.value != null) return
  removingId.value = book.id
  try {
    await removeFromBookshelf(book.id)
    books.value = books.value.filter((b) => b.id !== book.id)
    toast.success('已移出书架')
  } catch (err) {
    toast.error('移出书架失败', err instanceof Error ? err.message : undefined)
  } finally {
    removingId.value = null
  }
}

const continueItems = ref<ContinueReadingItem[]>([])
const localBookNames = ref<Record<number, string>>({})

/** 继续阅读：云端进度（/book/progress/my）与本地账本合并取新，本地独有条目补查书名。 */
async function loadContinue() {
  loadProgress()
  let cloud: ContinueReadingVo[] = []
  try {
    cloud = await listMyBookProgress()
  } catch {
    cloud = []
  }
  const localMap = readProgressStorage()
  const merged = mergeContinueReading(cloud, localMap, finishedMap.value)
  continueItems.value = merged
  await Promise.all(
    merged
      .filter((item) => !item.bookName)
      .map(async (item) => {
        try {
          const book = await getBookInfo(item.bookId)
          if (book?.bookName) localBookNames.value[item.bookId] = book.bookName
        } catch {
          /* 书名补查失败时回退到「作品 id」展示，不阻塞列表 */
        }
      }),
  )
}

function bookNameOf(item: ContinueReadingItem): string {
  return item.bookName ?? localBookNames.value[item.bookId] ?? `作品 ${item.bookId}`
}

/** 书卡链接：有阅读进度直达上一次阅读章，否则回退详情页 */
function bookLink(book: BookInfoVo): string {
  if (!book.id) return '/bookshelf'
  const chapterId = latestChapter.value[book.id]
  return chapterId ? `/reader/${book.id}?chapterId=${chapterId}` : `/book/${book.id}`
}

function formatProgressDate(ts: number): string {
  if (!Number.isFinite(ts) || ts <= 0) return ''
  return new Date(ts).toLocaleDateString('zh-CN', { month: 'numeric', day: 'numeric' })
}

const readingCount = computed(() => countUnfinishedReading(continueItems.value))
const pageDescription = computed(() =>
  readingCount.value
    ? `在读 ${readingCount.value} 本 · 阅读会留下墨痕进度。`
    : '收藏的书会留在这里；开始阅读后留下墨痕进度。',
)

function refreshAll() {
  void loadBooks()
  void loadContinue()
}

onMounted(refreshAll)
</script>

<template>
  <div>
    <PageHeader title="我的书架" :description="pageDescription">
      <template #actions>
        <Button variant="ghost" size="icon-sm" aria-label="刷新" title="刷新" :loading="loading" @click="refreshAll">
          <RefreshCw class="size-4" />
        </Button>
      </template>
    </PageHeader>

    <section v-if="continueItems.length" class="mt-6" aria-label="继续阅读">
      <h2 class="font-book text-body-lg font-semibold text-ink">继续阅读</h2>
      <ul class="mt-3 space-y-2">
        <li
          v-for="item in continueItems"
          :key="item.bookId"
          class="flex items-center gap-3 rounded-lg border border-mist-line bg-paper-surface px-3 py-2.5 shadow-card"
        >
          <BookCover
            :src="item.picUrl"
            :title="bookNameOf(item)"
            class="aspect-[4/5] w-9 shrink-0 rounded-sm"
          />
          <div class="min-w-0 flex-1">
            <p class="truncate text-body font-medium text-ink">{{ bookNameOf(item) }}</p>
            <p class="mt-0.5 truncate text-caption text-ink-tertiary">
              <template v-if="item.finished">已读完</template>
              <template v-else-if="item.chapterName">上次读到：{{ item.chapterName }}</template>
              <template v-else>上次阅读进度</template>
              <span v-if="item.updatedAt > 0"> · {{ formatProgressDate(item.updatedAt) }}</span>
            </p>
          </div>
          <Button
            v-if="!item.finished"
            variant="outline"
            size="sm"
            @click="router.push(`/reader/${item.bookId}?chapterId=${item.chapterId}`)"
          >
            继续阅读
          </Button>
          <Button v-else variant="ghost" size="sm" @click="router.push(`/book/${item.bookId}`)">查看</Button>
        </li>
      </ul>
    </section>

    <section class="mt-6" aria-label="书架">
      <div v-if="loading" class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6">
        <div v-for="i in 8" :key="i" class="space-y-2">
          <Skeleton class="aspect-[4/5] w-full rounded-lg" />
          <Skeleton class="h-4 w-3/4" />
        </div>
      </div>

      <InkError
        v-else-if="errorMessage"
        title="书架加载失败"
        :description="errorMessage"
        @retry="loadBooks"
      />

      <InkEmpty
        v-else-if="books.length === 0"
        title="书架上还没有书"
        description="去发现页找一本喜欢的，开始阅读后会留下进度。"
      >
        <template #action>
          <Button variant="outline" size="sm" @click="router.push('/discover')">去发现看看</Button>
        </template>
      </InkEmpty>

      <div v-else class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6">
        <BookScrollCard
          v-for="(book, index) in books"
          :key="book.id"
          :book="book"
          removable
          :finished="book.id != null && isFinished(finishedMap, book.id)"
          :link-to="bookLink(book)"
          :style="{ '--stagger-index': Math.min(index, 8) }"
          class="motion-stagger"
          @remove="removeBook"
        />
      </div>
    </section>
  </div>
</template>
