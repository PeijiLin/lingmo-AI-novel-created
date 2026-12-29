<script setup lang="ts">
/**
 * 作品详情（纸墨 2.0）：封面 + 目录 + 单一主按钮（继续阅读第 N 章 / 开始阅读）
 * + 参与创作；加入书架降为描边。加载失败走 InkError，不再与「不存在」混淆。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookOpen, Check, Download, Feather, Plus, Star, Trash2 } from 'lucide-vue-next'
import { Button, Skeleton, Textarea } from '@/components/ui'
import BookCover from '@/components/base/BookCover.vue'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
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
  readProgressStorage,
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
const errorMessage = ref<string | null>(null)
const resumeChapterId = ref<number | undefined>(undefined)

async function load() {
  loading.value = true
  errorMessage.value = null
  try {
    book.value = await getBookInfo(bookId)
    chapters.value = await fetchAllPages((pageNum, pageSize) => pageChapters({ pageNum, pageSize, bookInfoId: bookId }))
    const ids = chapters.value.map((c) => c.id).filter((id): id is number => !!id)
    resumeChapterId.value = resolveChapterId(
      getLatestEntry(readProgressStorage(), bookId),
      ids,
    )
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : '请稍后重试'
    toast.error('作品加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    loading.value = false
  }
}

/** 有进度且不是首章（或仅非首章也算进度）：找出第几章，供主按钮文案使用 */
const resumeIndex = computed(() => {
  if (!resumeChapterId.value) return -1
  return chapters.value.findIndex((c) => c.id === resumeChapterId.value)
})

/** 主按钮的阅读起点：有进度优先进度章，否则首章 */
const readingTargetId = computed(() => {
  if (resumeIndex.value >= 0) return resumeChapterId.value
  return chapters.value[0]?.id
})

const primaryLabel = computed(() => {
  if (!chapters.value.length) return '尚无章节'
  if (resumeIndex.value >= 0) return `继续阅读第 ${resumeIndex.value + 1} 章`
  return '开始阅读'
})

function startReading(chapterId?: number) {
  router.push(chapterId ? `/reader/${bookId}?chapterId=${chapterId}` : `/reader/${bookId}`)
}

/* ---------------- 评论+评分（C2） ---------------- */

const comments = ref<BookCommentVo[]>([])
const commentsError = ref<string | null>(null)
const commentText = ref('')
const selectedScore = ref(0)
const submittingComment = ref(false)

async function loadComments() {
  commentsError.value = null
  try {
    const page = await listBookComments(bookId, 1, 20)
    comments.value = page.records ?? []
  } catch (err) {
    commentsError.value = err instanceof Error ? err.message : '请稍后重试'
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

const inShelf = ref(false)
const joiningShelf = ref(false)

async function joinShelf() {
  if (joiningShelf.value || inShelf.value) return
  joiningShelf.value = true
  try {
    await addToBookshelf({ bookId, userId: undefined })
    inShelf.value = true
    toast.success('已加入书架')
  } catch (err) {
    toast.error('加入书架失败', err instanceof Error ? err.message : undefined)
  } finally {
    joiningShelf.value = false
  }
}

onMounted(() => {
  void load()
  void loadComments()
})
</script>

<template>
  <div>
    <div v-if="loading" class="space-y-4">
      <Skeleton class="h-56 w-full rounded-lg" />
      <Skeleton class="h-8 w-1/3" />
      <Skeleton class="h-4 w-2/3" />
    </div>

    <InkError
      v-else-if="errorMessage"
      title="作品加载失败"
      :description="errorMessage"
      @retry="load"
    />

    <div v-else-if="book" class="flex flex-col gap-8 md:flex-row">
      <!-- 封面（4/5 统一书封） -->
      <div class="shrink-0">
        <BookCover
          :src="book.picUrl"
          :title="book.bookName"
          class="aspect-[4/5] w-44 rounded-lg border border-mist-line shadow-card md:w-52"
        />
      </div>

      <!-- 信息 -->
      <div class="min-w-0 flex-1">
        <h1 class="font-book text-h1 font-semibold text-ink">{{ book.bookName }}</h1>
        <p class="mt-1 text-body text-ink-secondary">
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
        <p class="mt-2 flex flex-wrap gap-x-3 gap-y-1 text-caption text-ink-tertiary">
          <span v-if="book.workDirection?.trim()">{{ book.workDirection.trim() }}</span>
          <span v-if="book.categoryName">{{ book.categoryName }}</span>
          <span v-if="book.wordCount">{{ book.wordCount }} 字</span>
          <span v-if="chapters.length">{{ chapters.length }} 章</span>
          <span v-if="book.visitCount">{{ book.visitCount }} 阅读</span>
          <span v-if="book.lastChapterUpdateTime">最近更新 {{ formatCommentTime(book.lastChapterUpdateTime) }}</span>
          <span v-if="book.bookStatus === 1">已完结</span>
        </p>
        <p v-if="book.bookDesc" class="mt-4 max-w-xl text-body leading-relaxed text-ink-secondary">{{ book.bookDesc }}</p>

        <div class="mt-6 flex flex-wrap items-center gap-3">
          <Button
            variant="default"
            size="lg"
            :disabled="!chapters.length"
            @click="startReading(readingTargetId)"
          >
            <BookOpen class="size-4" />
            {{ primaryLabel }}
          </Button>
          <Button
            v-if="store.isLoggedIn"
            variant="outline"
            :disabled="inShelf || joiningShelf"
            data-join-shelf
            @click="joinShelf"
          >
            <Check v-if="inShelf" class="size-4 text-success" />
            <Plus v-else class="size-4" />
            {{ inShelf ? '已在书架' : '加入书架' }}
          </Button>
          <!-- 创作类入口仅作者本人可见（访客点了只会撞归属校验，白白困惑） -->
          <RouterLink v-if="isOwnBook" :to="`/creator/${bookId}`">
            <Button variant="ghost">
              <Feather class="size-4 text-ink-secondary" />
              参与创作
            </Button>
          </RouterLink>
          <RouterLink v-if="isOwnBook" :to="`/creation/${bookId}`">
            <Button variant="ghost" data-book-creation-entry>
              <BookOpen class="size-4 text-ink-secondary" />
              整书创作
            </Button>
          </RouterLink>
        </div>

        <div v-if="isOwnBook" class="mt-4 flex flex-wrap items-center gap-3">
          <span class="text-caption text-ink-tertiary">导出全书（仅作者）：</span>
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

    <InkEmpty v-else title="作品不存在或已被下架。" />

    <!-- 目录 -->
    <section v-if="book && chapters.length" class="mt-10" aria-label="目录">
      <h2 class="font-book text-body-lg font-semibold text-ink">目录</h2>
      <ul class="mt-3 grid gap-px overflow-hidden rounded-lg border border-mist-line bg-mist-line">
        <li v-for="(ch, index) in chapters" :key="ch.id" class="bg-paper-surface">
          <button
            type="button"
            class="flex w-full items-center justify-between px-4 py-2.5 text-left transition-colors duration-150 ease-[var(--ease-paper)] hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ink-indigo/40"
            @click="startReading(ch.id)"
          >
            <span class="flex min-w-0 items-center gap-3">
              <span class="w-8 shrink-0 text-caption text-ink-tertiary tabular-nums">{{ index + 1 }}</span>
              <span class="truncate text-body text-ink">{{ ch.chapterName }}</span>
            </span>
            <span v-if="ch.wordCount" class="shrink-0 pl-3 text-caption text-ink-tertiary">{{ ch.wordCount }}字</span>
          </button>
        </li>
      </ul>
    </section>

    <!-- 评论+评分（C2）：score 为总分 10 制，真实均分 = score/2（五星） -->
    <section v-if="book" class="mt-10" aria-label="评论">
      <div class="flex flex-wrap items-baseline gap-3">
        <h2 class="font-book text-body-lg font-semibold text-ink">评论</h2>
        <span class="text-caption text-ink-tertiary">
          <template v-if="book.score">评分 {{ (book.score / 2).toFixed(1) }} / 5</template>
          <template v-else>暂无评分</template>
          · 共 {{ book.commentCount ?? comments.length }} 条评论
        </span>
      </div>

      <div class="mt-4 space-y-4">
        <p v-if="!store.isLoggedIn" class="text-body text-ink-secondary">
          登录后可以发表评论、给出评分并加入书架。
          <RouterLink
            :to="{ path: '/login', query: { redirect: route.fullPath } }"
            class="font-medium text-ink-indigo hover:text-ink"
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
                  :class="star <= selectedScore ? 'fill-cinnabar text-cinnabar' : 'text-ink-tertiary'"
                />
              </button>
              <span v-if="selectedScore" class="text-caption text-ink-tertiary">{{ selectedScore }} 星</span>
            </div>
            <Button variant="outline" size="sm" :loading="submittingComment" data-submit-comment @click="handleSubmitComment">
              发表评论
            </Button>
          </div>
        </div>

        <InkError
          v-if="commentsError"
          compact
          title="评论加载失败"
          :description="commentsError"
          @retry="loadComments"
        />
        <InkEmpty v-else-if="comments.length === 0" title="还没有评论，来写第一条。" />
        <ul v-else class="space-y-3">
          <li
            v-for="comment in comments"
            :key="comment.id"
            class="rounded-lg border border-mist-line bg-paper-surface px-4 py-3"
          >
            <div class="flex items-center gap-2 text-caption text-ink-tertiary">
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
                class="ml-auto inline-flex items-center gap-1 rounded-sm px-1.5 py-0.5 text-ink-tertiary transition-colors hover:text-cinnabar focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cinnabar/40"
                @click="handleDeleteComment(comment.id)"
              >
                <Trash2 class="size-3.5" />
                删除
              </button>
            </div>
            <p class="mt-1.5 whitespace-pre-wrap text-body leading-6 text-ink">{{ comment.content }}</p>
          </li>
        </ul>
      </div>
    </section>
  </div>
</template>
