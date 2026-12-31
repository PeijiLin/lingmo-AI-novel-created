<script setup lang="ts">
/**
 * 全局任务胶囊条（原中栏 sticky 任务条合并升级）：
 * - 单行 42px：状态点＋状态词＋任务号/章范围｜迷你进度｜卡点徽章｜tokens｜主操作｜⋯ 更多；
 * - 低频 / 危险操作（重试失败章、切换模式、取消任务）收进 「⋯」菜单，取消与切换以 Dialog 二次确认；
 * - 卡点计数点击定位首个卡点章（事件交给 StudioWorkspace 选中并聚焦章标题）。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Ban, PanelRightClose, PanelRightOpen, Pause, Play, RefreshCw, RotateCcw, ScrollText, WifiOff, Wrench } from 'lucide-vue-next'
import { Badge, Button, Dialog } from '@/components/ui'
import {
  RUN_STATUS_LABEL,
  RUN_WAITING_LABEL,
  useWholeBook,
} from '@/composables/useWholeBookStore'
import type { BookExecutionMode } from '@/api/wholeBook'

const props = withDefaults(defineProps<{
  railCollapsed?: boolean
  showRailToggle?: boolean
}>(), {
  railCollapsed: false,
  showRailToggle: false,
})

const emit = defineEmits<{
  (e: 'select-chapter', ordinal: number): void
  (e: 'toggle-rail'): void
}>()

const store = useWholeBook()
const {
  run, runBusy, runActions, progress, progressPercent, selectedOrdinal,
  reconnecting, streamState, awaitingTrial, conflicts,
} = store
const autonomousEnabled = computed(() => store.autonomousEnabled?.value ?? true)

const busy = (name: typeof runBusy.value) => runBusy.value === name
const can = (action: string) => runActions.value.includes(action)

const blockedChapters = computed(() =>
  (run.value?.chapters ?? [])
    .filter((chapter) => chapter.status === 'NEEDS_ATTENTION')
    .sort((a, b) => a.ordinal - b.ordinal),
)
const blockedCount = computed(() => blockedChapters.value.length)
const firstBlocked = computed(() => blockedChapters.value[0] ?? null)
const attentionChapter = firstBlocked
const canSwitchRun = computed(() => {
  const current = run.value?.run
  return !!current && (current.status === 'READY' || current.status === 'PAUSED') && !current.successorRunId
})
const currentOrdinal = computed(() => selectedOrdinal.value ?? run.value?.run.startOrdinal ?? null)

/** 前缀过期/快照失效（不可原地恢复）：提供一键基于最新正文重建任务 */
const STALE_CONFLICT_TYPES = new Set(['SNAPSHOT_CHANGED', 'BASELINE_CHANGED'])
const canRebuild = computed(() => {
  const current = run.value?.run
  if (!current || current.status === 'CANCELLED') return false
  if (conflicts.value.some((item) => STALE_CONFLICT_TYPES.has(item.type))) return true
  return Boolean(current.detail) && /已绑定|候选输入|续写基线|前文正文/.test(current.detail ?? '')
})

const statusDotClass = computed(() => {
  const status = run.value?.run.status
  if (status === 'NEEDS_ATTENTION') return 'bg-warning'
  if (['RUNNING', 'QUEUED', 'PAUSING', 'WAITING_CONFIRMATION'].includes(status ?? '')) {
    return 'bg-ink-indigo motion-safe:animate-pulse'
  }
  return 'bg-mist'
})

function formatNumber(value: number | null | undefined): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '0'
  return value.toLocaleString('en-US')
}

function locateBlocked() {
  const target = firstBlocked.value
  if (target) emit('select-chapter', target.ordinal)
}

/* ---------------- ⋯ 更多菜单 ---------------- */

const menuOpen = ref(false)
const hasMenu = computed(
  () => (can('retry-step') && !!attentionChapter.value) || canSwitchRun.value || can('cancel'),
)

function onWindowKeydown(event: KeyboardEvent) {
  if (event.key === 'Escape' && menuOpen.value) {
    event.stopPropagation()
    menuOpen.value = false
  }
}

onMounted(() => window.addEventListener('keydown', onWindowKeydown))
onBeforeUnmount(() => window.removeEventListener('keydown', onWindowKeydown))

/* ---------------- 取消确认（Dialog） ---------------- */

const cancelConfirmOpen = ref(false)

function openCancel() {
  menuOpen.value = false
  cancelConfirmOpen.value = true
}

function confirmCancel() {
  void store.cancelRun().then(() => {
    cancelConfirmOpen.value = false
  })
}

/* ---------------- 模式切换（Dialog） ---------------- */

const switchOpen = ref(false)
const switchMode = ref<BookExecutionMode>('AUTONOMOUS')

function openSwitchRun() {
  menuOpen.value = false
  const current = run.value?.run.policy?.executionMode as BookExecutionMode | undefined
  switchMode.value = current === 'AUTONOMOUS' || !autonomousEnabled.value ? 'WORKFLOW' : 'AUTONOMOUS'
  switchOpen.value = true
}

function confirmSwitch() {
  void store.switchRunMode(switchMode.value).then(() => {
    switchOpen.value = false
  })
}

function retryStep() {
  menuOpen.value = false
  const chapter = attentionChapter.value
  if (chapter) void store.retryStep(chapter)
}

/* ---------------- 基于最新正文重建任务（Dialog） ---------------- */

const rebuildConfirmOpen = ref(false)

function openRebuild() {
  rebuildConfirmOpen.value = true
}

function confirmRebuild() {
  void store.rebuildRun().then((ok) => {
    if (ok) rebuildConfirmOpen.value = false
  })
}
</script>

<template>
  <div v-if="run">
    <section
      class="flex min-h-[42px] flex-wrap items-center gap-x-2.5 gap-y-1 border-b border-mist-line bg-paper-surface px-4 py-1.5"
      aria-label="任务状态"
      data-run-strip
      data-run-header
    >
      <span class="size-2 shrink-0 rounded-full" :class="statusDotClass" aria-hidden="true" />
      <h3 class="shrink-0 whitespace-nowrap text-xs font-semibold text-ink">任务 #{{ run.run.id }}</h3>
      <Badge variant="outline" class="shrink-0" data-run-status>
        {{ RUN_STATUS_LABEL[run.run.status] ?? run.run.status }}
      </Badge>
      <span
        v-if="run.run.waitingReason"
        class="shrink-0 whitespace-nowrap text-caption text-ink-secondary"
        data-run-waiting
      >
        {{ RUN_WAITING_LABEL[run.run.waitingReason] ?? run.run.waitingReason }}
      </span>
      <span
        class="hidden shrink-0 whitespace-nowrap text-caption tabular-nums text-ink-tertiary lg:inline"
        data-run-meta
      >
        第 {{ run.run.startOrdinal }}–{{ run.run.endOrdinal }} 章 · 当前第 {{ currentOrdinal ?? '—' }} 章
      </span>
      <span
        v-if="reconnecting && streamState !== 'reconnecting'"
        class="inline-flex shrink-0 items-center gap-1 whitespace-nowrap text-caption text-warning"
        data-run-reconnecting
      >
        <RefreshCw class="size-3 motion-safe:animate-spin" aria-hidden="true" />
        自动重连中
      </span>
      <span
        v-if="streamState === 'reconnecting'"
        role="status"
        class="inline-flex shrink-0 items-center gap-1 whitespace-nowrap rounded-full border border-warning/35 bg-warning-wash px-2 py-0.5 text-caption font-medium text-warning"
        data-stream-status="reconnecting"
      >
        <RefreshCw class="size-3 motion-safe:animate-spin" aria-hidden="true" />
        实时重连中
      </span>
      <span
        v-else-if="streamState === 'fallback'"
        role="status"
        class="inline-flex shrink-0 items-center gap-1 whitespace-nowrap rounded-full border border-warning/35 bg-warning-wash px-2 py-0.5 text-caption font-medium text-warning"
        data-stream-status="fallback"
      >
        <WifiOff class="size-3" aria-hidden="true" />
        轮询模式
      </span>
      <button
        v-if="blockedCount > 0 && firstBlocked"
        type="button"
        class="inline-flex shrink-0 items-center gap-1 whitespace-nowrap rounded-full border border-warning/40 bg-warning-wash px-2 py-0.5 text-caption font-semibold text-warning transition-colors hover:border-warning focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        :aria-label="`有 ${blockedCount} 个卡点待处理，定位到第 ${firstBlocked.ordinal} 章`"
        data-run-blocked-count
        @click="locateBlocked"
      >
        ! {{ blockedCount }} 个卡点
      </button>
      <span class="hidden shrink-0 items-center gap-1.5 sm:flex">
        <span class="whitespace-nowrap text-caption tabular-nums text-ink-secondary" data-run-progress-count>
          已采用 {{ progress.adopted }} / {{ progress.total }}
        </span>
        <span
          class="block h-1.5 w-16 overflow-hidden rounded-full bg-mist-line/60"
          role="progressbar"
          aria-label="整书任务采用进度"
          aria-valuemin="0"
          aria-valuemax="100"
          :aria-valuenow="progressPercent"
          data-run-progress-bar
        >
          <span
            class="block h-full rounded-full bg-cinnabar transition-[width]"
            :style="{ width: `${progressPercent}%` }"
          />
        </span>
      </span>

      <span class="min-w-2 flex-1" />

      <span class="hidden whitespace-nowrap text-caption tabular-nums text-ink-tertiary xl:inline" data-run-tokens>
        已用 {{ formatNumber(run.usage.usedTokens) }} tokens
      </span>
      <div class="flex shrink-0 items-center gap-1.5" data-run-actions>
        <Button
          v-if="can('pause')"
          variant="outline"
          size="sm"
          :loading="busy('pausing')"
          data-run-pause
          @click="store.pauseRun()"
        >
          <Pause class="size-3.5" />
          <span class="hidden sm:inline">暂停</span>
        </Button>
        <Button
          v-if="can('resume') && !awaitingTrial"
          variant="outline"
          size="sm"
          :loading="busy('resuming')"
          data-run-resume
          @click="store.resumeRun()"
        >
          <Play class="size-3.5" />
          <span class="hidden sm:inline">继续</span>
        </Button>
        <div v-if="hasMenu" class="relative">
          <button
            type="button"
            class="inline-flex size-7 items-center justify-center rounded-md border border-transparent text-ink-secondary transition-colors hover:border-mist-line hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            aria-label="更多任务操作"
            aria-haspopup="menu"
            :aria-expanded="menuOpen"
            data-run-more
            @click="menuOpen = !menuOpen"
          >
            ⋯
          </button>
          <button
            v-if="menuOpen"
            type="button"
            class="fixed inset-0 z-20 cursor-default"
            aria-label="关闭任务菜单"
            tabindex="-1"
            @click="menuOpen = false"
          />
          <div
            v-if="menuOpen"
            role="menu"
            aria-label="更多任务操作"
            class="absolute right-0 top-full z-30 mt-1 w-48 rounded-md border border-mist-line bg-paper-surface p-1 shadow-overlay"
            data-run-menu
          >
            <button
              v-if="can('retry-step') && attentionChapter"
              type="button"
              role="menuitem"
              class="flex w-full items-center gap-2 rounded-sm px-2 py-1.5 text-left text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink disabled:opacity-60 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              :disabled="busy('retrying')"
              data-run-retry-step
              @click="retryStep"
            >
              <RotateCcw class="size-3.5" aria-hidden="true" />
              重试失败章（第 {{ attentionChapter.ordinal }} 章）
            </button>
            <button
              v-if="canSwitchRun"
              type="button"
              role="menuitem"
              class="flex w-full items-center gap-2 rounded-sm px-2 py-1.5 text-left text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              data-switch-open
              @click="openSwitchRun"
            >
              <ScrollText class="size-3.5" aria-hidden="true" />
              切换模式继续
            </button>
            <button
              v-if="can('cancel')"
              type="button"
              role="menuitem"
              class="flex w-full items-center gap-2 rounded-sm px-2 py-1.5 text-left text-xs text-cinnabar transition-colors hover:bg-cinnabar-wash focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              data-run-cancel
              @click="openCancel"
            >
              <Ban class="size-3.5" aria-hidden="true" />
              取消任务…
            </button>
          </div>
        </div>
        <Button
          v-if="props.showRailToggle"
          variant="ghost"
          size="sm"
          :aria-label="props.railCollapsed ? '展开副驾' : '收起副驾'"
          :aria-expanded="!props.railCollapsed"
          data-strip-rail-toggle
          @click="emit('toggle-rail')"
        >
          <PanelRightOpen v-if="props.railCollapsed" class="size-4" aria-hidden="true" />
          <PanelRightClose v-else class="size-4" aria-hidden="true" />
        </Button>
      </div>
      <div v-if="run.run.detail || canRebuild" class="flex basis-full flex-wrap items-center gap-2" data-run-detail-row>
        <p v-if="run.run.detail" class="text-caption text-cinnabar">{{ run.run.detail }}</p>
        <Button
          v-if="canRebuild"
          variant="outline"
          size="sm"
          :loading="busy('rebuilding')"
          data-run-rebuild
          @click="openRebuild"
        >
          <Wrench class="size-3.5" aria-hidden="true" />
          基于最新正文重建任务
        </Button>
      </div>
    </section>

    <!-- 取消确认：终结操作，未确认不调接口 -->
    <Dialog
      v-model:open="cancelConfirmOpen"
      title="确认取消整书任务？"
      description="取消后不可恢复：未交付与未就绪的章节会作废，已采用的正文保留。之后可在当前确认规划上重新启动。"
      width="sm"
    >
      <div data-cancel-dialog class="text-xs leading-5 text-ink-secondary">
        取消为终结操作，确认后立即终止当前任务。
      </div>
      <template #footer>
        <Button variant="ghost" size="sm" data-cancel-dismiss @click="cancelConfirmOpen = false">继续任务</Button>
        <Button
          variant="default"
          size="sm"
          :loading="busy('cancelling')"
          data-cancel-confirm
          @click="confirmCancel"
        >
          确认取消
        </Button>
      </template>
    </Dialog>

    <!-- 基于最新正文重建任务：前缀过期/快照失效后的恢复出口 -->
    <Dialog
      v-model:open="rebuildConfirmOpen"
      title="基于最新正文重建任务？"
      description="将取消当前任务（已采用正文保留），按当前正文重算续写基线并派生新的确认版规划，再从首个未写章重新生成。现有未采用候选基于旧前文，会一并作废。"
      width="sm"
    >
      <div data-rebuild-dialog class="text-xs leading-5 text-ink-secondary">
        重建后会新建一个任务并自动开始生成剩余章节，期间会产生模型用量。
      </div>
      <template #footer>
        <Button variant="ghost" size="sm" @click="rebuildConfirmOpen = false">先不重建</Button>
        <Button
          variant="default"
          size="sm"
          :loading="busy('rebuilding')"
          data-rebuild-confirm
          @click="confirmRebuild"
        >
          确认重建
        </Button>
      </template>
    </Dialog>

    <!-- 模式切换：创建后继并复用已采用前缀 -->
    <Dialog
      v-model:open="switchOpen"
      title="切换模式继续"
      description="为剩余章节创建后继任务：已采用章节复用，新起点由后端按正文前缀重算；来源任务将归档为已取代。"
      width="sm"
    >
      <div data-switch-run class="space-y-2.5">
        <label class="flex items-start gap-1.5 text-xs leading-5 text-ink-secondary">
          <input v-model="switchMode" type="radio" value="WORKFLOW" class="mt-1" data-switch-mode-workflow />
          <span>工作流<span class="block text-caption text-ink-tertiary">固定流程按章推进，稳定可预期</span></span>
        </label>
        <label
          class="flex items-start gap-1.5 text-xs leading-5 text-ink-secondary"
          :class="!autonomousEnabled && 'cursor-not-allowed opacity-70'"
        >
          <input
            v-model="switchMode"
            type="radio"
            value="AUTONOMOUS"
            :disabled="!autonomousEnabled"
            class="mt-1"
            data-switch-mode-autonomous
          />
          <span>
            自主导演
            <span class="block text-caption text-ink-tertiary">
              {{ autonomousEnabled ? '导演按任务黑板选择动作（问询 / 提案 / 重写）' : '当前环境未开启自主导演' }}
            </span>
          </span>
        </label>
      </div>
      <template #footer>
        <Button size="sm" variant="ghost" @click="switchOpen = false">取消</Button>
        <Button
          size="sm"
          variant="default"
          :loading="busy('creating')"
          data-switch-confirm
          @click="confirmSwitch"
        >
          确认切换
        </Button>
      </template>
    </Dialog>
  </div>
</template>