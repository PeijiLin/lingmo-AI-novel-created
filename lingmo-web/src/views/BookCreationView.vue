<script setup lang="ts">
/**
 * 整书创作工作室（重构版）：独立页面承载规划、生成、审阅与导演。
 *
 * 重构要点：
 * - 页面级 provideWholeBook 唯一 store：三个 Tab 共享任务/卡点数据，不再各自轮询；
 *   挂载即 init()（规划恢复 + 任务恢复 + 能力上限并行拉取，原先 10+ 串行请求）。
 * - Tab 用 v-if 按需挂载：后台 Tab 不渲染、不跟随轮询；store 数据跨 Tab 复用，切回不重拉。
 * - 页面占满视口不整体滚动：工作区左右两栏各自滚动，设定集/导演页签内容区独立滚动。
 * - 支持 `?chapter=N` 深链定位章节（非法值忽略并走默认页签规则）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookMarked, Feather, Gavel, ScrollText } from 'lucide-vue-next'
import { Button, Tabs, TabsList, TabsTrigger } from '@/components/ui'
import { getBookInfo } from '@/api/books'
import type { BookInfoVo } from '@/api/types'
import WholeBookStudio from '@/components/wholebook/WholeBookStudio.vue'
import StoryBiblePanel from '@/components/base/StoryBiblePanel.vue'
import DirectorBoard from '@/components/wholebook/DirectorBoard.vue'
import { provideWholeBook } from '@/composables/useWholeBookStore'
import { useToast } from '@/composables/useToast'

const props = defineProps<{ id: string }>()

const bookId = Number(props.id)
const router = useRouter()
const route = useRoute()
const toast = useToast()

const store = provideWholeBook(bookId)

/** 通知深链携带的卡点标识（T7）：存在时直达导演页签并由导演台核对有效性 */
const focusRequestId = computed(() =>
  typeof route.query.authorRequest === 'string' && route.query.authorRequest
    ? route.query.authorRequest
    : undefined,
)

const book = ref<BookInfoVo | null>(null)
const activeTab = ref(focusRequestId.value ? 'director' : 'workspace')

const tabs = [
  { key: 'workspace' as const, label: '规划与生成', icon: ScrollText },
  { key: 'bible' as const, label: '设定集', icon: BookMarked },
  { key: 'director' as const, label: '导演', icon: Gavel },
]

function setActiveTab(value: string | undefined) {
  if (value === 'workspace' || value === 'bible' || value === 'director') activeTab.value = value
}

onMounted(() => {
  // 作品信息与整书状态并行加载（原先串行 getBookInfo → listBookRuns → …瀑布）
  if (focusRequestId.value) activeTab.value = 'director'
  void getBookInfo(bookId)
    .then((info) => {
      book.value = info
    })
    .catch((err) => {
      toast.error('作品加载失败', err instanceof Error ? err.message : undefined)
    })
  void store.init().then(() => {
    if (focusRequestId.value) {
      activeTab.value = 'director'
      return
    }
    // ?chapter=N 深链：合法章号定位并直达规划与生成工作区；非法值忽略
    const deepLinked = route.query.chapter != null && store.applyDeepLinkChapter(route.query.chapter)
    if (deepLinked) {
      activeTab.value = 'workspace'
      return
    }
    // 已有整书任务时默认落导演页签（任务上下文优先），避免空规划表单误导
    if (store.run.value && activeTab.value === 'workspace') activeTab.value = 'director'
  })
})

function onBibleError(err: unknown) {
  toast.error('设定集操作失败', err instanceof Error ? err.message : undefined)
}

function onBibleApplied() {
  toast.success('设定集已应用', '人物与设定已同步到知识库，可继续整书规划')
}
</script>

<template>
  <div class="flex h-dvh min-h-0 flex-col overflow-hidden bg-paper" data-book-creation-view>
    <Tabs
      :model-value="activeTab"
      class="flex min-h-0 flex-1 flex-col"
      @update:model-value="setActiveTab"
    >
      <header class="flex h-12 shrink-0 items-center gap-2 border-b border-mist-line bg-paper-surface px-3 sm:gap-3 sm:px-4">
        <button
          type="button"
          class="inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          aria-label="返回工作台"
          @click="router.push('/workbench')"
        >
          <span aria-hidden="true">←</span>
          <span class="hidden sm:inline">工作台</span>
        </button>
        <div class="hidden min-w-0 shrink items-baseline gap-2 md:flex">
          <h1 class="truncate font-book text-sm font-semibold text-ink">{{ book?.bookName || '整书创作' }}</h1>
          <span class="shrink-0 text-caption text-ink-tertiary">整书创作</span>
        </div>

        <div class="min-w-0 flex-1 overflow-x-auto">
          <TabsList aria-label="整书创作工作区" class="mx-auto">
            <TabsTrigger v-for="tab in tabs" :key="tab.key" :value="tab.key" :data-tab="tab.key">
              <component :is="tab.icon" class="size-3.5" />
              {{ tab.label }}
            </TabsTrigger>
          </TabsList>
        </div>

        <RouterLink :to="`/creator/${bookId}`" class="shrink-0">
          <Button variant="ghost" size="sm" aria-label="打开章节创作台">
            <Feather class="size-3.5 text-cinnabar" />
            <span class="hidden sm:inline">章节创作台</span>
          </Button>
        </RouterLink>
      </header>

      <div
        v-if="store.unavailable.value"
        class="min-h-0 flex-1 overflow-y-auto px-3 py-10"
        role="status"
      >
        <div class="mx-auto w-full max-w-3xl rounded-lg border border-mist-line bg-paper-surface p-6 text-center">
          <h2 class="font-book text-base font-semibold text-ink">整书创作功能尚未启用</h2>
          <p class="mt-2 text-sm leading-6 text-ink-secondary">
            当前部署未开启整书创作（后端配置 <code>novel.book-creation.enabled=false</code>），
            规划与导演功能不可用。可以先使用章节创作台进行单章创作，待管理员开启后本页会自动恢复。
          </p>
          <RouterLink :to="`/creator/${bookId}`" class="mt-4 inline-block">
            <Button variant="outline" size="sm">
              <Feather class="size-3.5" />
              打开章节创作台
            </Button>
          </RouterLink>
        </div>
      </div>

      <div v-else class="flex min-h-0 flex-1 flex-col px-3 pb-3 pt-2 xl:px-4">
        <!-- v-if 按需挂载：后台 Tab 不渲染不轮询；store 保持数据，切回即时呈现 -->
        <div v-if="activeTab === 'workspace'" aria-label="规划与生成" class="min-h-0 flex-1 overflow-hidden">
          <WholeBookStudio
            :book-id="bookId"
            :book-desc="book?.bookDesc"
            :book-name="book?.bookName"
          />
        </div>
        <div v-else-if="activeTab === 'bible'" aria-label="设定集" class="min-h-0 flex-1 overflow-y-auto pb-4">
          <StoryBiblePanel :book-id="bookId" @error="onBibleError" @applied="onBibleApplied" />
        </div>
        <div v-else aria-label="导演" class="min-h-0 flex-1 overflow-y-auto pb-4">
          <DirectorBoard :book-id="bookId" :focus-request-id="focusRequestId" />
        </div>
      </div>
    </Tabs>
  </div>
</template>
