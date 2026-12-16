<script setup lang="ts">
/**
 * 整书创作工作室（A6）：独立页面承载双模式规划、生成、审阅与导演控制台。
 *
 * 与章节创作台分离：/creator/:id 只保留入口按钮；本页负责整书任务全生命周期。
 * 左右布局：主区 Tab（规划与生成 / 导演），右栏为模式说明与快捷入口（xl+）。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Feather, Gavel, ScrollText, BookMarked } from 'lucide-vue-next'
import { Badge, Button } from '@/components/ui'
import { getBookInfo } from '@/api/books'
import { isWholeBookUnavailable, listBookRuns } from '@/api/wholeBook'
import type { BookInfoVo } from '@/api/types'
import WholeBookPanel from '@/components/base/WholeBookPanel.vue'
import StoryBiblePanel from '@/components/base/StoryBiblePanel.vue'
import DirectorConsole from '@/components/creation/DirectorConsole.vue'
import { useToast } from '@/composables/useToast'

const props = defineProps<{ id: string }>()

const bookId = Number(props.id)
const router = useRouter()
const route = useRoute()

/** 通知深链携带的卡点标识（T7 通知点击落点）：存在时直达导演页签并由导演台核对有效性 */
const focusRequestId = computed(() =>
  typeof route.query.authorRequest === 'string' && route.query.authorRequest
    ? route.query.authorRequest
    : undefined,
)
const toast = useToast()
const book = ref<BookInfoVo | null>(null)
const wholeBookDisabled = ref(false)
const activeTab = ref<'workspace' | 'bible' | 'director'>('workspace')

const tabs = computed(() => [
  { key: 'workspace' as const, label: '规划与生成', icon: ScrollText },
  { key: 'bible' as const, label: '设定集', icon: BookMarked },
  { key: 'director' as const, label: '导演', icon: Gavel },
])

onMounted(async () => {
  if (focusRequestId.value) activeTab.value = 'director'
  try {
    book.value = await getBookInfo(bookId)
  } catch (err) {
    toast.error('作品加载失败', err instanceof Error ? err.message : undefined)
  }
  // 整书功能关闭时控制器不装配：统一信封返回 code 40400（旧版为裸 HTTP 404）。
  // 两部识别：避免用户填完意图表单点生成才报错（BUG-18 回归修复）。
  try {
    const runs = await listBookRuns(bookId, 1)
    // 已有整书任务时默认落导演页签（任务上下文优先），避免空白规划表单误导为「还没开始」
    if (runs.length > 0) activeTab.value = 'director'
  } catch (err) {
    if (isWholeBookUnavailable(err) || (err as { status?: number })?.status === 404) {
      wholeBookDisabled.value = true
    }
  }
})

function onWholeBookError(err: unknown) {
  // 未启用（40400 信封）由整页横幅接管：探测竞态期间面板/导演台的报错不再重复 toast
  if (isWholeBookUnavailable(err)) {
    wholeBookDisabled.value = true
    return
  }
  if (err instanceof Error && err.message.includes('已变化')) {
    toast.warning('版本已变化', '请刷新后基于最新版本重试')
    return
  }
  toast.error('整书操作失败', err instanceof Error ? err.message : undefined)
}

function onWholeBookAdopted(ordinals: number[]) {
  toast.success(`已采用 ${ordinals.length} 章`, '正式结算将在后台自动推进摘要/状态/RAG/Wiki')
}

function onBibleError(err: unknown) {
  if (isWholeBookUnavailable(err)) {
    wholeBookDisabled.value = true
    return
  }
  toast.error('设定集操作失败', err instanceof Error ? err.message : undefined)
}

function onBibleApplied() {
  toast.success('设定集已应用', '人物与设定已同步到知识库，可继续整书规划')
}

function onWholeBookConfirmed() {
  toast.success('整书规划已确认', '可在下方启动整书任务')
}

function onDirectorError(err: unknown) {
  // 未启用（40400 信封）由整页横幅接管：探测竞态期间导演台的报错不再重复 toast
  if (isWholeBookUnavailable(err)) {
    wholeBookDisabled.value = true
    return
  }
  toast.error('导演操作失败', err instanceof Error ? err.message : undefined)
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
      v-if="wholeBookDisabled"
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
        <div role="tablist" aria-label="整书创作工作区" class="flex gap-1 border-b border-mist-line">
          <button
            v-for="tab in tabs"
            :key="tab.key"
            type="button"
            role="tab"
            :aria-selected="activeTab === tab.key"
            :data-tab="tab.key"
            :class="[
              'inline-flex items-center gap-1.5 border-b-2 px-3 py-2 text-xs font-semibold transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
              activeTab === tab.key
                ? 'border-cinnabar text-cinnabar'
                : 'border-transparent text-ink-secondary hover:text-ink',
            ]"
            @click="activeTab = tab.key"
          >
            <component :is="tab.icon" class="size-3.5" />
            {{ tab.label }}
          </button>
        </div>

        <div v-show="activeTab === 'workspace'" role="tabpanel" aria-label="规划与生成" class="mt-4">
          <WholeBookPanel
            :book-id="bookId"
            :book-name="book?.bookName"
            :book-desc="book?.bookDesc"
            @confirmed="onWholeBookConfirmed"
            @error="onWholeBookError"
            @adopted="onWholeBookAdopted"
          />
        </div>
        <div v-show="activeTab === 'bible'" role="tabpanel" aria-label="设定集" class="mt-4">
          <StoryBiblePanel :book-id="bookId" @error="onBibleError" @applied="onBibleApplied" />
        </div>
        <div v-show="activeTab === 'director'" role="tabpanel" aria-label="导演" class="mt-4">
          <DirectorConsole :book-id="bookId" :focus-request-id="focusRequestId" @error="onDirectorError" />
        </div>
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
