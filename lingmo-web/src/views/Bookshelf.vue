<script setup lang="ts">
/**
 * 我的书架（规范 4.2：藏书 + 阅读进度）
 * 书目来自后端 GET /bookshelf/list；阅读进度仍叠加 localStorage（novel_read_progress）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { RefreshCw } from 'lucide-vue-next'
import AppShell from '@/layouts/AppShell.vue'
import { Button, Skeleton } from '@/components/ui'
import BookScrollCard from '@/components/base/BookScrollCard.vue'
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

const readProgress = ref<Record<number, number>>({})
const finishedMap = ref<FinishedMap>({})

function loadProgress() {
  const map = readProgressStorage()
  const latest: Record<number, number> = {}
  for (const [key, entry] of Object.entries(map)) {
    const bookId = Number(key.split(':')[0])
    if (!Number.isInteger(bookId) || bookId <= 0) continue
    if (!latest[bookId] || entry.updatedAt > latest[bookId]) latest[bookId] = entry.updatedAt
  }
  readProgress.value = latest
  finishedMap.value = readFinishedStorage()
}

async function loadBooks() {
  loading.value = true
  try {
    const page = await listShelfBooks(1, 24)
    books.value = page.records ?? []
  } catch (err) {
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

function formatProgressDate(ts: number): string {
  if (!Number.isFinite(ts) || ts <= 0) return ''
  return new Date(ts).toLocaleDateString('zh-CN', { month: 'numeric', day: 'numeric' })
}

const readingCount = computed(() => countUnfinishedReading(continueItems.value))

onMounted(() => {
  loadContinue()
  loadBooks()
})
</script>

<template>
  <AppShell>
    <div class="flex items-center justify-between gap-3">
      <div>
        <h1 class="font-book text-xl font-semibold text-ink">我的书架</h1>
        <p class="mt-1 text-xs text-ink-secondary">
          {{ readingCount ? `在读 ${readingCount} 本 · 阅读会留下墨痕进度。` : '收藏的书会留在这里；开始阅读后留下墨痕进度。' }}
        </p>
      </div>
      <Button variant="ghost" size="sm" :loading="loading" @click="() => { loadBooks(); loadContinue() }">
        <RefreshCw class="size-3.5" />
        刷新
      </Button>
    </div>

    <section v-if="continueItems.length" class="mt-6" aria-label="继续阅读">
      <h2 class="font-book text-base font-semibold text-ink">继续阅读</h2>
      <ul class="mt-3 space-y-2">
        <li
          v-for="item in continueItems"
          :key="item.bookId"
          class="flex items-center gap-3 rounded-lg border border-mist-line bg-paper-surface px-3 py-2.5 shadow-card"
        >
          <img
            v-if="item.picUrl"
            :src="item.picUrl"
            alt=""
            class="h-12 w-9 shrink-0 rounded-sm object-cover"
            loading="lazy"
          />
          <span
            v-else
            class="flex h-12 w-9 shrink-0 items-center justify-center rounded-sm bg-cinnabar/90 font-book text-xs font-bold text-paper-surface"
            aria-hidden="true"
          >书</span>
          <div class="min-w-0 flex-1">
            <p class="truncate text-sm font-medium text-ink">
              {{ item.bookName ?? localBookNames[item.bookId] ?? `作品 ${item.bookId}` }}
            </p>
            <p class="mt-0.5 truncate text-[11px] text-mist">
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
          <Skeleton class="aspect-[3/4] w-full rounded-lg" />
          <Skeleton class="h-4 w-3/4" />
        </div>
      </div>
      <div v-else-if="books.length === 0" class="flex flex-col items-center gap-4 py-16 text-center">
        <p class="text-sm text-ink-secondary">书架上还没有书，去发现页找一本吧。</p>
        <Button variant="outline" size="sm" @click="router.push('/discover')">去发现看看</Button>
      </div>
      <div v-else class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6">
        <BookScrollCard
          v-for="book in books"
          :key="book.id"
          :book="book"
          removable
          :finished="book.id != null && isFinished(finishedMap, book.id)"
          :link-to="`/book/${book.id}`"
          @remove="removeBook"
        />
      </div>
    </section>
  </AppShell>
</template>