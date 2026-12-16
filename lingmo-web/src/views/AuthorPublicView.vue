<script setup lang="ts">
/**
 * 作者公开主页（C3）：笔名/创作方向 + 已发布作品；未开档或无公开作品给出空态。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import BookScrollCard from '@/components/base/BookScrollCard.vue'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { Button, Skeleton } from '@/components/ui'
import { useToast } from '@/composables/useToast'
import { useAuth } from '@/composables/useAuth'
import { followAuthor, getAuthorFollowStatus, getAuthorPublic, unfollowAuthor } from '@/api/user'
import type { AuthorFollowStatusVo, AuthorPublicVo } from '@/api/types'
import { formatVisitCount } from '@/utils/ranking'

const route = useRoute()
const toast = useToast()
const { store } = useAuth()

const authorId = Number(route.params.authorId)
const profile = ref<AuthorPublicVo | null>(null)
const loading = ref(true)
const loadFailed = ref(false)
const errorMessage = ref<string | null>(null)

/* ---------------- T11 统计条与关注 ---------------- */

const followStatus = ref<AuthorFollowStatusVo | null>(null)
const followBusy = ref(false)

const isSelf = computed(
  () => profile.value?.userId != null && store.userId != null && profile.value.userId === store.userId,
)
const showFollowButton = computed(() => !!profile.value && store.isLoggedIn && !isSelf.value)
const followerCount = computed(() => followStatus.value?.followerCount ?? profile.value?.followerCount ?? 0)
const totalWords = computed(
  () => profile.value?.totalWordCount ?? (profile.value?.books ?? []).reduce((s, b) => s + (b.wordCount ?? 0), 0),
)
const totalVisits = computed(
  () => profile.value?.totalVisits ?? (profile.value?.books ?? []).reduce((s, b) => s + (b.visitCount ?? 0), 0),
)

function formatWordCount(value: number): string {
  if (value >= 10000) return `${(value / 10000).toFixed(1).replace(/\.0$/, '')}万字`
  return `${value}字`
}

async function loadFollowStatus() {
  if (!showFollowButton.value) return
  try {
    followStatus.value = await getAuthorFollowStatus(authorId)
  } catch {
    followStatus.value = null
  }
}

async function toggleFollow() {
  if (followBusy.value || !followStatus.value) return
  followBusy.value = true
  try {
    followStatus.value = followStatus.value.following
      ? await unfollowAuthor(authorId)
      : await followAuthor(authorId)
  } catch (err) {
    toast.error('操作失败', err instanceof Error ? err.message : undefined)
  } finally {
    followBusy.value = false
  }
}

/** 作者主页不存在（404/40400 或后端「不存在」文案）：空态而非加载失败 */
function isAuthorNotFound(err: unknown): boolean {
  const status = (err as { status?: number } | null)?.status
  const code = (err as { code?: number } | null)?.code
  return status === 404 || code === 40400 || (err instanceof Error && /不存在|not\s*found/i.test(err.message))
}

async function load() {
  loading.value = true
  loadFailed.value = false
  errorMessage.value = null
  try {
    profile.value = await getAuthorPublic(authorId)
    if (!profile.value) loadFailed.value = true
    void loadFollowStatus()
  } catch (err) {
    loadFailed.value = true
    // 作者不存在是正常空态；其余失败（网络/服务端）才展示错误与重试，不伪装成「没有作品」
    if (isAuthorNotFound(err)) return
    errorMessage.value = err instanceof Error ? err.message : '请稍后重试'
    toast.error('作者主页加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div>
    <div v-if="loading" class="space-y-4">
      <Skeleton class="h-28 w-full rounded-lg" />
      <Skeleton class="h-40 w-1/2 rounded-lg" />
    </div>

    <template v-else-if="profile">
      <header class="flex items-center gap-4">
        <span class="flex size-14 shrink-0 items-center justify-center rounded-full bg-ink-indigo/10 font-book text-title font-semibold text-ink-indigo">
          {{ (profile.penName || '佚').slice(0, 1) }}
        </span>
        <div class="min-w-0">
          <h1 class="font-book text-h1 font-semibold text-ink">{{ profile.penName || '佚名作者' }}</h1>
          <p class="mt-1 text-body-sm text-ink-secondary">
            {{ profile.workDirection?.trim() ? `创作方向：${profile.workDirection.trim()}` : '方向未设' }}
          </p>
          <p class="mt-1.5 text-caption text-ink-tertiary">
            {{ profile.books?.length ?? 0 }} 部作品 · {{ formatWordCount(totalWords) }} ·
            {{ formatVisitCount(totalVisits) }} 阅读 · {{ followerCount }} 位关注者
          </p>
        </div>
        <Button
          v-if="showFollowButton && followStatus"
          variant="default"
          size="sm"
          class="ml-auto shrink-0"
          :loading="followBusy"
          :data-follow-author="authorId"
          @click="toggleFollow"
        >
          {{ followStatus.following ? '已关注' : '关注' }}
        </Button>
      </header>

      <section class="mt-8" aria-label="已发布作品">
        <h2 class="font-book text-body-lg font-semibold text-ink">已发布作品</h2>
        <InkEmpty
          v-if="!profile.books?.length"
          class="mt-4"
          title="暂无公开作品，这位作者还没有发布章节。"
        />
        <div v-else class="mt-4 grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4 xl:grid-cols-6">
          <BookScrollCard v-for="book in profile.books" :key="book.id" :book="book" :link-to="`/book/${book.id}`" />
        </div>
      </section>
    </template>

    <InkError
      v-else-if="errorMessage"
      title="作者主页加载失败"
      :description="errorMessage"
      @retry="load"
    />

    <InkEmpty v-else-if="loadFailed" title="作者不存在或尚未公开发表作品。" />
  </div>
</template>
