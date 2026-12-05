<script setup lang="ts">
/**
 * 创作工作台聚合页（规范 4.1：登录后第一落点）
 * 我的作品陈列 + 新建作品引导；无作品时首屏即引导新建。
 */
import { onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Feather, Plus, RefreshCw } from 'lucide-vue-next'
import AppShell from '@/layouts/AppShell.vue'
import { Button, Card, Combobox, Dialog, Input, Textarea, Skeleton } from '@/components/ui'
import BookScrollCard from '@/components/base/BookScrollCard.vue'
import { useToast } from '@/composables/useToast'
import { useAuth } from '@/composables/useAuth'
import { createBook, listAuthorBooks, listCategories } from '@/api/books'
import { toCategoryOptions } from '@/utils/categoryOptions'
import { isServiceUnavailable } from '@/utils/serviceStatus'
import type { ComboboxOption } from '@/components/ui'
import type { BookInfoVo } from '@/api/types'

const router = useRouter()
const toast = useToast()
const { store } = useAuth()

const books = ref<BookInfoVo[]>([])
const loading = ref(false)
const creating = ref(false)
const directionOptions = ref<ComboboxOption[]>([])

/* ---------------- 服务连接态（后端未就绪/代理 500 时退避重试） ---------------- */

const serviceUnavailable = ref(false)
const serviceRetryExhausted = ref(false)
const retryAttempt = ref(0)
const RETRY_DELAYS = [1000, 2000, 4000]
let retryTimer: ReturnType<typeof setTimeout> | null = null

function clearRetry() {
  if (retryTimer !== null) {
    clearTimeout(retryTimer)
    retryTimer = null
  }
}

function scheduleRetry() {
  if (retryAttempt.value >= RETRY_DELAYS.length) {
    // 退避耗尽：不再假装「正在自动重试」，给出终态与手动入口
    serviceRetryExhausted.value = true
    return
  }
  retryTimer = setTimeout(() => {
    retryTimer = null
    void loadBooks()
  }, RETRY_DELAYS[retryAttempt.value])
  retryAttempt.value += 1
}

/** 手动重试：重置退避预算，重新进入连接态 */
function retryNow() {
  retryAttempt.value = 0
  serviceRetryExhausted.value = false
  void loadBooks()
}

onBeforeUnmount(clearRetry)

/* ---------------- 新建作品 ---------------- */

const createOpen = ref(false)
const createForm = reactive({
  bookName: '',
  bookDesc: '',
  workDirection: '',
  // M12：创建后直接进入整书规划（意图表单在创作台整书面板中填写）
  planAfterCreate: false,
})

async function loadCategories() {
  try {
    directionOptions.value = toCategoryOptions(await listCategories())
  } catch (err) {
    directionOptions.value = []
    if (!isServiceUnavailable(err)) {
      toast.warning('分类列表加载失败，可手动输入方向', err instanceof Error ? err.message : undefined)
    }
  }
}

async function loadBooks() {
  if (!store.userId) return
  clearRetry()
  loading.value = true
  try {
    const list = await listAuthorBooks(store.userId)
    await loadCategories()
    books.value = list ?? []
    serviceUnavailable.value = false
    serviceRetryExhausted.value = false
    retryAttempt.value = 0
  } catch (err) {
    books.value = []
    if (isServiceUnavailable(err)) {
      // 后端还没起来/代理 500：不弹技术黑话，给连接态并自动退避重试
      serviceUnavailable.value = true
      scheduleRetry()
    } else {
      serviceUnavailable.value = false
      toast.error('作品列表加载失败', err instanceof Error ? err.message : undefined)
    }
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void loadBooks()
})

async function handleCreate() {
  const name = createForm.bookName.trim()
  if (!name) {
    toast.warning('请填写书名')
    return
  }
  creating.value = true
  try {
    // 后端 POST /book/create 已就绪：authorId 缺省时后端从登录态自动解析/创建作者档案
    const book = await createBook({
      bookName: name,
      bookDesc: createForm.bookDesc.trim(),
      workDirection: createForm.workDirection.trim() || null,
    })
    toast.success('作品已创建，进入创作台')
    createOpen.value = false
    createForm.bookName = ''
    createForm.bookDesc = ''
    const planAfterCreate = createForm.planAfterCreate
    createForm.planAfterCreate = false
    if (book?.id) {
      // 勾选「一并规划整书」时通过 query 直达创作台整书面板
      router.push(planAfterCreate ? `/creator/${book.id}?wholebook=1` : `/creator/${book.id}`)
    } else {
      await loadBooks()
    }
  } catch (err) {
    toast.error('创建作品失败', err instanceof Error ? err.message : undefined)
  } finally {
    creating.value = false
  }
}

function openCreator(book: BookInfoVo) {
  if (!book.id) return
  router.push(`/creator/${book.id}`)
}
</script>

<template>
  <AppShell>
    <div class="flex items-center justify-between gap-3">
      <div>
        <h1 class="font-book text-xl font-semibold text-ink">创作工作台</h1>
        <p class="mt-1 text-xs text-ink-secondary">从一支笔、一叠稿纸开始——你的下一部作品。</p>
      </div>
      <div class="flex items-center gap-2">
        <Button variant="ghost" size="sm" :loading="loading" @click="loadBooks">
          <RefreshCw class="size-3.5" />
          刷新
        </Button>
        <Button variant="cinnabar" size="sm" @click="createOpen = true">
          <Plus class="size-3.5" />
          新建作品
        </Button>
      </div>
    </div>

    <div
      v-if="serviceUnavailable"
      data-service-unavailable
      class="mt-4 flex items-center gap-2 rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-xs text-ink-secondary"
    >
      <RefreshCw :class="['size-3.5 text-cinnabar', serviceRetryExhausted ? '' : 'animate-spin']" />
      <span v-if="serviceRetryExhausted">仍无法连接服务，请确认后端已启动后再试。</span>
      <span v-else>服务连接中，请稍候…正在自动重试。</span>
      <Button variant="ghost" size="sm" class="ml-auto" @click="retryNow">立即重试</Button>
    </div>

    <!-- 作品陈列 -->
    <section class="mt-6" aria-label="我的作品">
      <div v-if="loading" class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4">
        <div v-for="i in 4" :key="i" class="space-y-2">
          <Skeleton class="aspect-[3/4] w-full rounded-lg" />
          <Skeleton class="h-4 w-3/4" />
        </div>
      </div>

      <div v-else-if="books.length > 0" class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4">
        <BookScrollCard
          v-for="book in books"
          :key="book.id"
          :book="book"
          @open="openCreator"
        />
      </div>

      <!-- 空态：首屏即创作 -->
      <Card v-else variant="plain" class="mt-2 border border-dashed border-mist-line bg-paper-surface/60">
        <div class="flex flex-col items-center gap-4 py-14 text-center">
          <span class="flex size-12 items-center justify-center rounded-md bg-cinnabar-wash text-cinnabar">
            <Feather class="size-6" />
          </span>
          <div>
            <p class="font-book text-base font-semibold text-ink">还没有作品</p>
            <p class="mt-1 text-xs leading-relaxed text-ink-secondary">
              立起第一叠稿纸：创建作品后即可用四档流水线与朱批旁注协作成书。
            </p>
          </div>
          <Button variant="cinnabar" @click="createOpen = true">
            <Feather class="size-4" />
            新建作品
          </Button>
        </div>
      </Card>
    </section>

    <!-- 新建作品对话框（文房表单） -->
    <Dialog
      v-model:open="createOpen"
      title="新建作品"
      description="一部作品的开始：一个书名，与一段想说的话。"
      width="md"
    >
      <form class="space-y-4" @submit.prevent="handleCreate">
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">书名</span>
          <Input v-model="createForm.bookName" placeholder="例：悬浮之城" maxlength="30" />
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">作品方向</span>
          <Combobox
            v-model="createForm.workDirection"
            :options="directionOptions"
            placeholder="选择或输入自定义方向（可留空）"
            maxlength="20"
          />
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">一句话简介</span>
          <Textarea v-model="createForm.bookDesc" :rows="3" placeholder="这本书讲什么？（可留空，之后在知识库完善世界观）" maxlength="200" />
        </label>
        <label class="flex items-start gap-2 rounded border border-mist-line bg-paper-surface/60 px-3 py-2">
          <input v-model="createForm.planAfterCreate" type="checkbox" class="mt-0.5" data-plan-after-create />
          <span class="text-xs leading-5 text-ink-secondary">
            一并规划整书
            <span class="block text-[10px] text-mist">创建后直接打开「整书创作」面板，填写意图后 AI 生成章节卡规划（中篇默认 12 章）</span>
          </span>
        </label>
        <p class="text-[11px] leading-4 text-mist">
          创建后进入创作台：左侧章节树、中央稿纸、右侧四档 AI 流水线（FAST / STANDARD / REFINED / PRECISE）。
        </p>
      </form>
      <template #footer>
        <Button variant="ghost" @click="createOpen = false">取消</Button>
        <Button variant="cinnabar" :loading="creating" @click="handleCreate">立卷开笔</Button>
      </template>
    </Dialog>
  </AppShell>
</template>
