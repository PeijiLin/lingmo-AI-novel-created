<script setup lang="ts">
/**
 * 整书创作工作室（统一顶栏壳层）：
 * - 取消顶栏「规划与生成 / 设定集 / 导演」三页签切分，整页始终留在单一工作区；
 * - 顶部 48px 栏位集中承载作品标题、任务状态徽标、「全景驾驶舱 | 章节审阅」模式切换
 *   （活动任务与非确认版规划并存时切换为「返回当前任务 #N」）、以及懒加载「设定集 / 导演记录」抽屉入口；
 * - 页面级 provideWholeBook 与 provideStudioShell 共享唯一 store 与 UI 壳层状态，
 *   设定集与导演记录改为互斥右侧 <Sheet> 抽屉，内部面板以 v-if 按需挂载，后台不轮询；
 * - 支持 `?chapter=N`（合法章号直达审阅模式）与 `?authorRequest=<id>`（留在工作区展开副驾待办，
 *   非确认版规划下先切回 run.planId，切换失败则打开导演记录抽屉兜底）。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookMarked, Feather, Gavel } from 'lucide-vue-next'
import {
  Badge,
  Button,
  SegmentedControl,
  Sheet,
  type BadgeVariant,
  type SegmentedOption,
} from '@/components/ui'
import { getBookInfo } from '@/api/books'
import type { BookInfoVo } from '@/api/types'
import WholeBookStudio from '@/components/wholebook/WholeBookStudio.vue'
import StoryBiblePanel from '@/components/base/StoryBiblePanel.vue'
import DirectorBoard from '@/components/wholebook/DirectorBoard.vue'
import { provideStudioShell, type StudioWorkspaceMode } from '@/components/wholebook/studioShell'
import { RUN_STATUS_LABEL, provideWholeBook } from '@/composables/useWholeBookStore'
import { useToast } from '@/composables/useToast'

const props = defineProps<{ id: string }>()

const bookId = Number(props.id)
const router = useRouter()
const route = useRoute()
const toast = useToast()

const store = provideWholeBook(bookId)

const workspaceMode = ref<StudioWorkspaceMode>('cockpit')
const bibleOpen = ref(false)
const directorOpen = ref(false)
const todoOpenTick = ref(0)
/** 仅在 ?authorRequest 切换规划失败兜底打开导演抽屉时透传，关闭抽屉即清空避免重复弹窗 */
const directorFallbackFocusId = ref<string | undefined>(undefined)

watch(directorOpen, (open) => {
  if (!open) directorFallbackFocusId.value = undefined
})

function openCockpit() {
  workspaceMode.value = 'cockpit'
}

function openReader() {
  workspaceMode.value = 'reader'
}

function openBible() {
  directorOpen.value = false
  bibleOpen.value = true
}

function openDirector() {
  bibleOpen.value = false
  directorOpen.value = true
}

function requestTodoOpen() {
  todoOpenTick.value += 1
}

provideStudioShell({
  workspaceMode,
  openCockpit,
  openReader,
  openBible,
  openDirector,
  todoOpenTick,
  requestTodoOpen,
})

/** 通知深链携带的卡点标识（T7）：直达副驾待办或在切换规划失败时透传导演抽屉核对 */
const focusRequestId = computed(() =>
  typeof route.query.authorRequest === 'string' && route.query.authorRequest
    ? route.query.authorRequest
    : undefined,
)

const book = ref<BookInfoVo | null>(null)

const showModeSwitcher = computed(() => Boolean(store.confirmedPlan.value && store.run.value))
const showReturnToRun = computed(() => Boolean(store.run.value && !store.confirmedPlan.value))
const hasPendingDirectorItem = computed(() =>
  Boolean(store.pendingRequest.value || store.pendingProposal.value),
)

const activeRunStatusLabel = computed(() => {
  const status = store.run.value?.run.status
  return status ? (RUN_STATUS_LABEL[status] ?? status) : ''
})

const runBadgeVariant = computed<BadgeVariant>(() => {
  const status = store.run.value?.run.status
  if (status === 'NEEDS_ATTENTION' || status === 'WAITING_CONFIRMATION') return 'warning'
  if (status === 'READY') return 'success'
  if (status === 'RUNNING' || status === 'QUEUED' || status === 'PAUSING') return 'default'
  return 'outline'
})

const modeOptions: SegmentedOption[] = [
  { label: '全景驾驶舱', value: 'cockpit', attrs: { 'data-workspace-mode-cockpit': '' } },
  { label: '章节审阅', value: 'reader', attrs: { 'data-workspace-mode-reader': '' } },
]

function setWorkspaceMode(value: string) {
  if (value === 'cockpit' || value === 'reader') workspaceMode.value = value
}

async function returnToActiveRun() {
  const currentRun = store.run.value?.run
  if (!currentRun) return
  await store.switchPlanVersion(currentRun.planId)
}

let disposed = false

onBeforeUnmount(() => {
  disposed = true
})

onMounted(() => {
  // 作品信息与整书状态并行加载
  void getBookInfo(bookId)
    .then((info) => {
      if (disposed) return
      book.value = info
    })
    .catch((err) => {
      if (disposed) return
      toast.error('作品加载失败', err instanceof Error ? err.message : undefined)
    })
  void store.init().then(async () => {
    if (disposed || store.unavailable.value) return
    const authorRequestId = focusRequestId.value
    if (authorRequestId) {
      if (store.run.value && !store.confirmedPlan.value) {
        try {
          await store.switchPlanVersion(store.run.value.run.planId)
        } catch {
          if (disposed) return
          directorFallbackFocusId.value = authorRequestId
          openDirector()
          return
        }
        if (disposed) return
        // store.switchPlanVersion 内部吞掉异常并提示：以 confirmedPlan 是否就绪为准做抽屉兜底
        if (!store.confirmedPlan.value) {
          directorFallbackFocusId.value = authorRequestId
          openDirector()
          return
        }
      }
      await nextTick()
      if (disposed) return
      requestTodoOpen()
      if (store.pendingRequest.value?.requestId !== authorRequestId) {
        toast.warning('该卡点已处理或已失效', '当前任务已无该待处理卡点，请核对最新状态')
      }
      return
    }
    // ?chapter=N 深链：合法章号切至章节审阅模式；非法值忽略并停留全景驾驶舱
    const deepLinked = route.query.chapter != null && store.applyDeepLinkChapter(route.query.chapter)
    workspaceMode.value = deepLinked ? 'reader' : 'cockpit'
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
    <header class="flex min-h-12 shrink-0 flex-wrap items-center gap-x-2 border-b border-mist-line bg-paper-surface px-3 sm:gap-x-3 sm:px-4 lg:h-12 lg:flex-nowrap">
      <div class="order-1 flex h-12 min-w-0 flex-1 items-center gap-2 lg:h-auto lg:flex-initial">
        <button
          type="button"
          class="inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          aria-label="返回工作台"
          title="返回工作台"
          @click="router.push('/workbench')"
        >
          <span aria-hidden="true">←</span>
          <span class="hidden sm:inline">工作台</span>
        </button>
        <h1 class="truncate font-book text-sm font-semibold text-ink">{{ book?.bookName || '整书创作' }}</h1>
        <Badge
          v-if="store.run.value"
          :variant="runBadgeVariant"
          size="sm"
          class="hidden shrink-0 tabular-nums sm:inline-flex"
          data-run-status-badge
        >
          #{{ store.run.value.run.id }} · {{ activeRunStatusLabel }}
        </Badge>
      </div>

      <div
        v-if="showModeSwitcher || (showReturnToRun && store.run.value)"
        class="order-3 -mx-3 flex basis-full items-center justify-center border-t border-mist-line/70 px-3 py-1.5 sm:-mx-4 sm:px-4 lg:order-2 lg:mx-0 lg:min-w-0 lg:flex-1 lg:basis-auto lg:border-t-0 lg:px-0 lg:py-0"
      >
        <SegmentedControl
          v-if="showModeSwitcher"
          class="mx-auto shrink-0"
          :model-value="workspaceMode"
          :options="modeOptions"
          aria-label="整书工作模式"
          size="sm"
          @update:model-value="setWorkspaceMode"
        />
        <Button
          v-else-if="showReturnToRun && store.run.value"
          class="mx-auto shrink-0"
          variant="outline"
          size="sm"
          data-return-active-run
          @click="returnToActiveRun"
        >
          <span aria-hidden="true">←</span>
          <span>返回当前任务 <span class="tabular-nums">#{{ store.run.value.run.id }}</span></span>
        </Button>
      </div>

      <div class="order-2 ml-auto flex h-12 shrink-0 items-center gap-1 lg:order-3 lg:h-auto">
        <Button
          v-if="!store.unavailable.value"
          variant="ghost"
          size="sm"
          aria-label="打开设定集"
          title="设定集"
          data-open-bible
          @click="openBible"
        >
          <BookMarked class="size-3.5" />
          <span class="hidden md:inline">设定集</span>
        </Button>
        <Button
          v-if="!store.unavailable.value"
          variant="ghost"
          size="sm"
          :aria-label="hasPendingDirectorItem ? '打开导演记录（有待处理卡点或提案）' : '打开导演记录'"
          title="导演记录"
          data-open-director
          @click="openDirector"
        >
          <Gavel class="size-3.5" />
          <span class="hidden md:inline">导演记录</span>
          <span
            v-if="hasPendingDirectorItem"
            class="size-1.5 rounded-full bg-cinnabar"
            aria-hidden="true"
            data-director-pending-dot
          />
        </Button>
        <RouterLink :to="`/creator/${bookId}`" class="shrink-0">
          <Button variant="ghost" size="sm" aria-label="打开章节创作台" title="章节创作台">
            <Feather class="size-3.5 text-cinnabar" />
            <span class="hidden md:inline">章节创作台</span>
          </Button>
        </RouterLink>
      </div>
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

    <template v-else>
      <main aria-label="规划与生成" class="flex min-h-0 flex-1 flex-col overflow-hidden px-3 pb-3 pt-2 xl:px-4">
        <WholeBookStudio
          :book-id="bookId"
          :book-desc="book?.bookDesc"
          :book-name="book?.bookName"
        />
      </main>

      <!-- 懒加载互斥右侧抽屉：关闭即卸载内部面板，避免后台轮询 -->
      <Sheet
        v-model:open="bibleOpen"
        title="设定集"
        description="人物、世界观与设定词条，应用后实时同步到知识库。"
        width-class="max-w-3xl w-[min(94vw,48rem)]"
      >
        <StoryBiblePanel v-if="bibleOpen" :book-id="bookId" @error="onBibleError" @applied="onBibleApplied" />
      </Sheet>

      <Sheet
        v-model:open="directorOpen"
        title="导演记录"
        description="导演决策台账、待答卡点与规划变更提案。"
        width-class="max-w-3xl w-[min(94vw,48rem)]"
      >
        <DirectorBoard v-if="directorOpen" :book-id="bookId" :focus-request-id="directorFallbackFocusId" />
      </Sheet>
    </template>
  </div>
</template>
