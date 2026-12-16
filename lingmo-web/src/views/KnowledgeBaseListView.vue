<script setup lang="ts">
/**
 * 知识库入口（纸墨 2.0）：选择一部作品，进入它的知识库（角色 / 世界观 / 素材）。
 */
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { RefreshCw } from 'lucide-vue-next'
import { Button, PageHeader, Skeleton } from '@/components/ui'
import BookScrollCard from '@/components/base/BookScrollCard.vue'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useToast } from '@/composables/useToast'
import { useAuth } from '@/composables/useAuth'
import { listAuthorBooks } from '@/api/books'
import type { BookInfoVo } from '@/api/types'

const router = useRouter()
const toast = useToast()
const { store } = useAuth()

const books = ref<BookInfoVo[]>([])
const loading = ref(false)
const errorMessage = ref<string | null>(null)

async function load() {
  if (!store.userId) return
  loading.value = true
  errorMessage.value = null
  try {
    books.value = (await listAuthorBooks(store.userId)) ?? []
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : '请稍后重试'
    toast.error('加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    loading.value = false
  }
}

function openKb(book: BookInfoVo) {
  if (book.id) router.push(`/knowledgeBase/${book.id}`)
}

onMounted(load)
</script>

<template>
  <div>
    <PageHeader title="知识库" description="为每部作品积累角色卡与世界观素材，让 AI 续写不跑偏。">
      <template #actions>
        <Button variant="ghost" size="icon-sm" aria-label="刷新" title="刷新" :loading="loading" @click="load">
          <RefreshCw class="size-4" />
        </Button>
      </template>
    </PageHeader>

    <section class="mt-6" aria-label="作品知识库">
      <div v-if="loading" class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4">
        <div v-for="i in 4" :key="i" class="space-y-2">
          <Skeleton class="aspect-[4/5] w-full rounded-lg" />
          <Skeleton class="h-4 w-3/4" />
        </div>
      </div>

      <InkError
        v-else-if="errorMessage"
        title="作品列表加载失败"
        :description="errorMessage"
        @retry="load"
      />

      <InkEmpty
        v-else-if="books.length === 0"
        title="还没有作品"
        description="去创作台新建一部，再为它建立知识库。"
      >
        <template #action>
          <Button variant="outline" size="sm" @click="router.push('/workbench')">去创作台</Button>
        </template>
      </InkEmpty>

      <div v-else class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4">
        <BookScrollCard
          v-for="(book, index) in books"
          :key="book.id"
          :book="book"
          :style="{ '--stagger-index': Math.min(index, 8) }"
          class="motion-stagger"
          @open="openKb"
        />
      </div>
    </section>
  </div>
</template>
