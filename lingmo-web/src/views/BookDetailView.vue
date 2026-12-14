<script setup lang="ts">
/**
 * 作品详情（规范 4.2 阅读入口：封面 + 目录 + 开始阅读 + 参与创作）
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookOpen, Download, Feather, Plus, Star, Trash2 } from 'lucide-vue-next'
import AppShell from '@/layouts/AppShell.vue'
import { Button, Skeleton, Textarea } from '@/components/ui'
import { useToast } from '@/composables/useToast'
import { useAuth } from '@/composables/useAuth'
import { addToBookshelf } from '@/api/shelf'
import { addBookComment, deleteBookComment, listBookComments } from '@/api/comments'
import type { BookCommentAddRequest, BookCommentVo } from '@/api/types'
import { exportBook, getBookInfo, pageChapters } from '@/api/books'
import { downloadBlobFile } from '@/utils/download'
import type { BookChapterVo, BookInfoVo } from '@/api/types'
import {
  getLatestEntry,
  parseReadingProgress,
  READ_PROGRESS_KEY,
  resolveChapterId,
} from '@/utils/readingProgress'
import { fetchAllPages } from '@/utils/pagination'

const route = useRoute()
const router = useRouter()
const toast = useToast()
const { store } = useAuth()

/**
 * 仅作者本人可见创作/导出入口（服务端仍以归属校验为准，前端只是不给读者添乱）。
 * 以后端下发的 owned 标记为准：前端 store.authorId 没有任何流程填充，此前据此判断导致入口永远不显示。
 */
const isOwnBook = computed(() => !!book.value?.owned && store.isLoggedIn)
const exporting = ref(false)

async function handleExport(format: 'txt' | 'md', source: 'published' | 'draft') {
  if (!book.value?.id || exporting.value) return
  exporting.value = true
  try {
    const blob = await exportBook(book.value.id, format, source)
    downloadBlobFile(blob, `${book.value.bookName}-${source === 'draft' ? '草稿版' : '发布版'}.${format}`)
    toast.success('全书已导出')
  } catch (err) {
    toast.error('导出失败', err instanceof Error ? err.message : undefined)
  } finally {
    exporting.value = false
  }
}

const bookId = Number(route.params.id)
const book = ref<BookInfoVo | null>(null)
const chapters = ref<BookChapterVo[]>([])
const loading = ref(true)
const resumeChapterId = ref<number | undefined>(undefined)

function readProgress(): string | null {
  try {
    return localStorage.getItem(READ_PROGRESS_KEY)
  } catch {
    return null
  }
}

async function load() {
  loading.value = true
  try {
    book.value = await getBookInfo(bookId)
    chapters.value = await fetchAllPages((pageNum, pageSize) => pageChapters({ pageNum, pageSize, bookInfoId: bookId }))
    const ids = chapters.value.map((c) => c.id).filter((id): id is number => !!id)
    resumeChapterId.value = resolveChapterId(
      getLatestEntry(parseReadingProgress(readProgress()), bookId),
      ids,
    )
  } catch (err) {
    toast.error('作品加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    loading.value = false
  }
}

function startReading(chapterId?: number) {
  router.push(chapterId ? `/reader/${bookId}?chapterId=${chapterId}` : `/reader/${bookId}`)
}

/* ---------------- 评论+评分（C2） ---------------- */

const comments = ref<BookCommentVo[]>([])
const commentText = ref('')
const selectedScore = ref(0)
const submittingComment = ref(false)

async function loadComments() {
  try {
    const page = await listBookComments(bookId, 1, 20)
    comments.value = page.records ?? []
  } catch {
    comments.value = []
  }
}

function pickScore(value: number) {
  selectedScore.value = selectedScore.value === value ? 0 : value
}

async function handleSubmitComment() {
  const content = commentText.value.trim()
  if (!content) {
    toast.warning('请先写几句评论')
    return
  }
  if (submittingComment.value) return
  submittingComment.value = true
  try {
    const payload: BookCommentAddRequest = { content }
    if (selectedScore.value) payload.score = selectedScore.value
    await addBookComment(bookId, payload)
    commentText.value = ''
    selectedScore.value = 0
    toast.success('评论已发表')
    await Promise.all([loadComments(), load()])
  } catch (err) {
    toast.error('发表评论失败', err instanceof Error ? err.message : undefined)
  } finally {
    submittingComment.value = false
  }
}

async function handleDeleteComment(id?: number) {
  if (!id) return
  try {
    await deleteBookComment(id)
    toast.success('评论已删除')
    await Promise.all([loadComments(), load()])
  } catch (err) {
    toast.error('删除评论失败', err instanceof Error ? err.message : undefined)
  }
}

function formatCommentTime(v?: string | number): string {
  if (v == null) return ''
  return String(v).replace('T', ' ').slice(0, 16)
}

async function joinShelf() {
  try {
    await addToBookshelf({ bookId, userId: undefined })
    toast.success('已加入书架')
  } catch (err) {
    toast.error('加入书架失败', err instanceof Error ? err.message : undefined)
  }
}

onMounted(() => {
  void load()
  void loadComments()
})
</script>

<template>
  <AppShell>
    <div v-if="loading" class="space-y-4">
      <Skeleton class="h-56 w-full rounded-lg" />
      <Skeleton class="h-8 w-1/3" />
      <Skeleton class="h-4 w-2/3" />
    </div>

    <div v-else-if="book" class="flex flex-col gap-8 md:flex-row">
      <!-- 封面 -->
      <div class="shrink-0">
        <img
          v-if="book.picUrl"
          :src="book.picUrl"
          :alt="book.bookName"
          class="aspect-[3/4] w-44 rounded-lg border border-mist-line object-cover shadow-card md:w-52"
        />
        <div v-else class="flex aspect-[3/4] w-44 flex-col items-center justify-center gap-3 rounded-lg border border-mist-line bg-paper-surface shadow-card md:w-52">
          <span class="flex size-9 items-center justify-center rounded-sm bg-cinnabar/90 font-book text-sm font-bold text-paper-surface">书</span>
          <span class="vertical-title px-2 text-center font-book text-sm leading-5 font-semibold text-ink">{{ book.bookName }}</span>
        </div>
      </div>

      <!-- 信息 -->
      <div class="min-w-0 flex-1">
        <h1 class="font-book text-2xl font-semibold text-ink">{{ book.bookName }}</h1>
        <p class="mt-1 text-sm text-ink-secondary">
          <RouterLink
            v-if="book.authorId"
            :to="`/author/${book.authorId}`"
            data-author-public-link
            class="rounded-sm transition-colors hover:text-ink hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          >
            {{ book.authorName || '佚名' }}
          </RouterLink>
          <span v-else>{{ book.authorName || '佚名' }}</span>
        </p>
        <p class="mt-2 flex flex-wrap gap-x-3 gap-y-1 text-xs text-mist">
          <span v-if="book.workDirection?.trim()">{{ book.workDirection.trim() }}</span>
          <span v-if="book.categoryName">{{ book.categoryName }}</span>
          <span v-if="book.wordCount">{{ book.wordCount }} 字</span>
          <span v-if="chapters.length">{{ chapters.length }} 章</span>
          <span v-if="book.visitCount">{{ book.visitCount }} 阅读</span>
          <span v-if="book.lastChapterUpdateTime">最近更新 {{ formatCommentTime(book.lastChapterUpdateTime) }}</span>
          <span v-if="book.bookStatus === 1">已完结</span>
        </p>
        <p v-if="book.bookDesc" class="mt-4 max-w-xl text-sm leading-relaxed text-ink-secondary">{{ book.bookDesc }}</p>

        <div class="mt-6 flex flex-wrap items-center gap-3">
          <Button
            variant="cinnabar"
            size="lg"
            @click="startReading(resumeChapterId && resumeChapterId !== chapters[0]?.id ? resumeChapterId : chapters[0]?.id)"
          >
            <BookOpen class="size-4" />
            {{ chapters.length ? (resumeChapterId && resumeChapterId !== chapters[0]?.id ? '继续阅读' : '开始阅读') : '尚无章节' }}
          </Button>
          <Button v-if="store.isLoggedIn" variant="outline" @click="joinShelf">
            <Plus class="size-4" />
            加入书架
          </Button>
          <!-- 创作类入口仅作者本人可见（访客点了只会撞归属校验，白白困惑） -->
          <RouterLink v-if="isOwnBook" :to="`/creator/${bookId}`">
            <Button variant="ghost">
              <Feather class="size-4 text-cinnabar" />
              参与创作
            </Button>
          </RouterLink>
          <RouterLink v-if="isOwnBook" :to="`/creation/${bookId}`">
            <Button variant="ghost" data-book-creation-entry>
              <BookOpen class="size-4 text-cinnabar" />
              整书创作
            </Button>
          </RouterLink>
        </div>

        <div v-if="isOwnBook" class="mt-4 flex flex-wrap items-center gap-3">
          <span class="text-xs text-mist">导出全书（仅作者）：</span>
          <Button variant="outline" size="sm" :loading="exporting" data-export-published-txt @click="handleExport('txt', 'published')">
            <Download class="size-3.5" />
            发布版 TXT
          </Button>
          <Button variant="outline" size="sm" :loading="exporting" data-export-published-md @click="handleExport('md', 'published')">
            <Download class="size-3.5" />
            发布版 MD
          </Button>
          <Button variant="outline" size="sm" :loading="exporting" data-export-draft-txt @click="handleExport('txt', 'draft')">
            <Download class="size-3.5" />
            草稿版 TXT
          </Button>
          <Button variant="outline" size="sm" :loading="exporting" data-export-draft-md @click="handleExport('md', 'draft')">
            <Download class="size-3.5" />
            草稿版 MD
          </Button>
        </div>
      </div>
    </div>

    <div v-else class="py-16 text-center text-sm text-ink-secondary">作品不存在或已被下架。</div>

    <!-- 目录 -->
    <section v-if="chapters.length" class="mt-10" aria-label="目录">
      <h2 class="font-book text-base font-semibold text-ink">目录</h2>
      <ul class="mt-3 grid gap-px overflow-hidden rounded-lg border border-mist-line bg-mist-line">
        <li v-for="ch in chapters" :key="ch.id" class="bg-paper-surface">
          <button
            type="button"
            class="flex w-full items-center justify-between px-4 py-2.5 text-left transition-colors duration-150 ease-[var(--ease-paper)] hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ink-indigo/40"
            @click="startReading(ch.id)"
          >
            <span class="truncate text-[13px] text-ink">{{ ch.chapterName }}</span>
            <span v-if="ch.wordCount" class="shrink-0 pl-3 text-[10px] text-mist">{{ ch.wordCount }}字</span>
          </button>
        </li>
      </ul>
    </section>

    <!-- 评论+评分（C2）：score 为总分 10 制，真实均分 = score/2（五星） -->
    <section class="mt-10" aria-label="评论">
      <div class="flex flex-wrap items-baseline gap-3">
        <h2 class="font-book text-base font-semibold text-ink">评论</h2>
        <span v-if="book" class="text-xs text-mist">
          <template v-if="book.score">评分 {{ (book.score / 2).toFixed(1) }} / 5</template>
          <template v-else>暂无评分</template>
          · 共 {{ book.commentCount ?? comments.length }} 条评论
        </span>
      </div>

      <div class="mt-4 space-y-4">
        <p v-if="!store.isLoggedIn" class="text-sm text-ink-secondary">
          登录后可以发表评论、给出评分并加入书架。
          <RouterLink
            :to="{ path: '/login', query: { redirect: route.fullPath } }"
            class="font-medium text-ink-indigo hover:text-cinnabar"
          >去登录</RouterLink>
        </p>
        <div v-if="store.isLoggedIn">
          <Textarea
            v-model="commentText"
            :rows="3"
            maxlength="1000"
            placeholder="写下你的读后感（最多 1000 字）"
            data-comment-input
            aria-label="评论内容"
          />
          <div class="mt-2 flex flex-wrap items-center gap-3">
            <div class="flex items-center gap-1" aria-label="给本书评分">
              <button
                v-for="star in [1, 2, 3, 4, 5]"
                :key="star"
                type="button"
                :data-score-value="star"
                :aria-label="`评分为 ${star} 星`"
                class="rounded-sm p-0.5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                @click="pickScore(star)"
              >
                <Star
                  class="size-5"
                  :class="star <= selectedScore ? 'fill-cinnabar text-cinnabar' : 'text-mist'"
                />
              </button>
              <span v-if="selectedScore" class="text-xs text-mist">{{ selectedScore }} 星</span>
            </div>
            <Button variant="cinnabar" size="sm" :loading="submittingComment" data-submit-comment @click="handleSubmitComment">
              发表评论
            </Button>
          </div>
        </div>

        <p v-if="comments.length === 0" class="py-8 text-center text-sm text-ink-secondary">
          还没有评论，来写第一条。
        </p>
        <ul v-else class="space-y-3">
          <li
            v-for="comment in comments"
            :key="comment.id"
            class="rounded-lg border border-mist-line bg-paper-surface px-4 py-3"
          >
            <div class="flex items-center gap-2 text-xs text-mist">
              <span class="font-medium text-ink-secondary">{{ comment.authorName || '佚名' }}</span>
              <span v-if="comment.score" class="inline-flex items-center gap-0.5 text-cinnabar">
                <Star class="size-3 fill-cinnabar" />
                {{ comment.score }} 星
              </span>
              <span>{{ formatCommentTime(comment.createTime) }}</span>
              <button
                v-if="comment.mine && comment.id"
                type="button"
                :data-delete-comment="comment.id"
                :aria-label="`删除评论 ${comment.id}`"
                class="ml-auto inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-mist transition-colors hover:text-cinnabar focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cinnabar/40"
                @click="handleDeleteComment(comment.id)"
              >
                <Trash2 class="size-3.5" />
                删除
              </button>
            </div>
            <p class="mt-1.5 whitespace-pre-wrap text-sm leading-6 text-ink">{{ comment.content }}</p>
          </li>
        </ul>
      </div>
    </section>
  </AppShell>
</template>

<style scoped>
.vertical-title {
  writing-mode: vertical-rl;
  letter-spacing: 0.15em;
}
</style>