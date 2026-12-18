<script setup lang="ts">
/**
 * 整书创作工作室（重构版）：独立页面承载规划、生成、审阅与导演。
 *
 * 重构要点：
 * - 页面级 provideWholeBook 唯一 store：三个 Tab 共享任务/卡点数据，不再各自轮询；
 *   挂载即 init()（规划恢复 + 任务恢复 + 能力上限并行拉取，原先 10+ 串行请求）。
 * - Tab 用 v-if 按需挂载：后台 Tab 不渲染、不跟随轮询；store 数据跨 Tab 复用，切回不重拉。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookMarked, Feather, Gavel, ScrollText } from 'lucide-vue-next'
import { Badge, Button, Tabs, TabsList, TabsTrigger } from '@/components/ui'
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
    // 已有整书任务时默认落导演页签（任务上下文优先），避免空规划表单误导
    if (store.run.value && activeTab.value === 'workspace' && !focusRequestId.value) activeTab.value = 'director'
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
  <div class="flex min-h-screen flex-col bg-paper">
    <header class="flex h-12 shrink-0 items-center gap-3 border-b border-mist-line bg-paper-surface px-3 sm:px-4">
      <button
        type="button"
        class="inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        aria-label="返回工作台"
        @click="router.push('/workbench')"
      >
        <span aria-hidden="true">←</span>
        <span class="hidden sm:inline">工作台</span>
      </button>
      <div class="min-w-0 flex-1">
        <h1 class="truncate font-book text-sm font-semibold text-ink">{{ book?.bookName || '整书创作' }}</h1>
      </div>
      <Badge variant="outline" class="hidden sm:inline-flex">整书创作工作室</Badge>
      <RouterLink :to="`/creator/${bookId}`">
        <Button variant="ghost" size="sm" aria-label="打开章节创作台">
          <Feather class="size-3.5 text-cinnabar" />
          <span class="hidden sm:inline">章节创作台</span>
        </Button>
      </RouterLink>
    </header>

    <div
      v-if="store.unavailable.value"
      class="mx-auto w-full max-w-3xl flex-1 px-3 py-10"
      role="status"
    >
      <div class="rounded-lg border border-mist-line bg-paper-surface p-6 text-center">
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

    <div v-else class="mx-auto grid w-full max-w-7xl flex-1 items-start gap-4 px-3 py-4 xl:grid-cols-[minmax(0,1fr)_22rem] xl:px-6">
      <main class="min-w-0">
        <Tabs :model-value="activeTab" @update:model-value="setActiveTab">
          <TabsList aria-label="整书创作工作区" class="flex w-full">
            <TabsTrigger v-for="tab in tabs" :key="tab.key" :value="tab.key" :data-tab="tab.key">
              <component :is="tab.icon" class="size-3.5" />
              {{ tab.label }}
            </TabsTrigger>
          </TabsList>

          <!-- v-if 按需挂载：后台 Tab 不渲染不轮询；store 保持数据，切回即时呈现 -->
          <div v-if="activeTab === 'workspace'" aria-label="规划与生成" class="mt-4">
            <WholeBookStudio :book-id="bookId" :book-desc="book?.bookDesc" />
          </div>
          <div v-else-if="activeTab === 'bible'" aria-label="设定集" class="mt-4">
            <StoryBiblePanel :book-id="bookId" @error="onBibleError" @applied="onBibleApplied" />
          </div>
          <div v-else aria-label="导演" class="mt-4">
            <DirectorBoard :book-id="bookId" :focus-request-id="focusRequestId" />
          </div>
        </Tabs>
      </main>

      <aside class="hidden space-y-3 xl:block" aria-label="创作模式说明">
        <section class="rounded-lg border border-mist-line bg-paper-surface p-3">
          <h2 class="font-book text-sm font-semibold text-ink">两种执行模式</h2>
          <dl class="mt-2 space-y-2 text-xs leading-5 text-ink-secondary">
            <div>
              <dt class="font-semibold text-ink">工作流</dt>
              <dd>固定流程按章推进：生成 → 审查 → 重写，稳定可预期。</dd>
            </div>
            <div>
              <dt class="font-semibold text-ink">自主导演</dt>
              <dd>导演读取任务黑板，在细化章卡、生成、重写、检查、规划提案、作者问询之间选择动作；每一拍都有决策记录与用量。</dd>
            </div>
          </dl>
        </section>
        <section class="rounded-lg border border-mist-line bg-paper-surface p-3">
          <h2 class="font-book text-sm font-semibold text-ink">快捷入口</h2>
          <div class="mt-2 flex flex-wrap gap-2">
            <Button variant="outline" size="sm" @click="activeTab = 'director'">
              <Gavel class="size-3.5" />
              处理卡点 / 看决策
            </Button>
            <Button variant="ghost" size="sm" @click="router.push(`/creator/${bookId}`)">
              <Feather class="size-3.5 text-cinnabar" />
              章节创作台
            </Button>
          </div>
        </section>
        <p class="px-1 text-caption leading-4 text-ink-tertiary">
          采用与发布始终由作者主动操作；卡点答复与规划裁定携带版本校验，过期答复会被拒绝。
        </p>
      </aside>
    </div>
  </div>
</template>
