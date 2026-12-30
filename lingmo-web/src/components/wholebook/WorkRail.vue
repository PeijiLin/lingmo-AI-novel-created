<script setup lang="ts">
/**
 * 整书工作台右栏 · 决策轨（三页签：待办 N / 对话 / 依据）：
 * - 待办：直接内联决策卡（作者问询 / 重写授权 / 规划提案），办完自动露出下一项，不再「去对话里选择」；
 * - 对话：完整时间线（消息 / 决策卡 / 回执）＋ 输入框；
 * - 依据：当前章审校理由与过程轨迹；
 * - ≥1280px：常驻右栏；1024–1279px：由 StudioWorkspace 以边缘抽屉承载（drawer 模式带关闭按钮与遮罩）；
 * - <1024px：底部 Sheet 承接对话与决策，另以浮动胶囊做入口提示。
 * 数据：对话时间线由本组件唯一的 useRunDialogue 轮询，两处面板只做展示；
 * 卡点状态以服务端 pending 为准，提交走页面级 useWholeBook store。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { PanelRightClose, X } from 'lucide-vue-next'
import { Badge, Button, Sheet, Tabs, TabsList, TabsPane, TabsTrigger } from '@/components/ui'
import { toast } from '@/composables/useToast'
import { useRunDialogue } from '@/composables/useRunDialogue'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { DecisionSubmitPayload, ProposalResolvePayload } from '@/composables/dialogueTypes'
import DecisionCard from './DecisionCard.vue'
import ConflictActionPanel, {
  getB1Checks,
  getB2HighIssues,
  getOtherPendingChecks,
  isChapterAdoptedState,
  resolveCurrentCandidate,
} from './ConflictActionPanel.vue'
import DialoguePanel from './DialoguePanel.vue'
import ProcessCard from './ProcessCard.vue'
import ReviewReasons from './ReviewReasons.vue'
import WorkRailIdleSummary from './WorkRailIdleSummary.vue'

const props = withDefaults(defineProps<{ drawer?: boolean; collapsible?: boolean }>(), {
  drawer: false,
  collapsible: false,
})
const emit = defineEmits<{
  (e: 'close'): void
  (e: 'collapse'): void
  (e: 'open-drawer'): void
  (e: 'locate-evidence', query: string): void
  (e: 'jump-chapter', ordinal: number): void
}>()

const store = useWholeBook()
const {
  bookId, run, runBusy, pendingRequest, pendingProposal,
  candidate, activity, selectedOrdinal, openOrdinal, planSpine,
  pendingChecks, streamState, dialogueRefreshTick, totalPendingContinuity,
} = store

type RailTab = 'todo' | 'dialogue' | 'evidence'
const activeTab = ref<RailTab>('todo')
const sheetOpen = ref(false)

const {
  items: dialogueItems,
  pendingRequest: dialoguePendingRequest,
  pendingProposal: dialoguePendingProposal,
  loading: dialogueLoading,
  error: dialogueError,
  sending: dialogueSending,
  refresh: refreshDialogue,
  sendMessage: sendDialogueMessage,
} = useRunDialogue(bookId, () => run.value?.run.id ?? null, {
  shouldPoll: () => {
    if (streamState.value === 'connected') return false
    const status = run.value?.run.status
    return !!status && !['READY', 'CANCELLED'].includes(status)
  },
  refreshSignal: dialogueRefreshTick,
})

const effectiveRequest = computed(() => dialoguePendingRequest.value ?? pendingRequest.value)
const effectiveProposal = computed(() => dialoguePendingProposal.value ?? pendingProposal.value)
const hasDecisions = computed(() => Boolean(effectiveRequest.value || effectiveProposal.value))
const pendingDecisions = computed(
  () => (effectiveRequest.value ? 1 : 0) + (effectiveProposal.value ? 1 : 0),
)
const pendingCount = computed(() => pendingDecisions.value + totalPendingContinuity.value)

const currentChapter = computed(() => {
  const ordinal = selectedOrdinal.value
  if (ordinal == null) return null
  return (run.value?.chapters ?? []).find((chapter) => chapter.ordinal === ordinal) ?? null
})
const resolvedCandidate = computed(() =>
  resolveCurrentCandidate(candidate.value, openOrdinal.value, selectedOrdinal.value),
)
const hasConflicts = computed(() => {
  const resolved = resolvedCandidate.value
  const adopted = isChapterAdoptedState(selectedOrdinal.value, planSpine.value, currentChapter.value)
  const b1 = getB1Checks(resolved)
  const b2 = getB2HighIssues(resolved, adopted)
  const other = getOtherPendingChecks(
    pendingChecks.value,
    currentChapter.value?.chapterKey ?? null,
    b1,
    resolved?.continuity?.report?.checks ?? [],
  )
  return b1.length > 0 || b2.length > 0 || other.length > 0
})

/* ---------------- 宽窄屏判定（宽 ≥1280 / 中 1024–1279 / 窄 <1024） ---------------- */

const viewportWidth = ref(typeof window !== 'undefined' ? window.innerWidth : 1280)
const wide = computed(() => viewportWidth.value >= 1280)
const narrow = computed(() => viewportWidth.value < 1024)

function updateWidth() {
  viewportWidth.value = window.innerWidth
}

onMounted(() => {
  updateWidth()
  window.addEventListener('resize', updateWidth)
})
onBeforeUnmount(() => window.removeEventListener('resize', updateWidth))

const rootClass = computed(() =>
  props.drawer
    ? 'flex h-full min-h-0 w-full flex-col bg-paper-surface'
    : 'hidden h-full min-h-0 w-full flex-col bg-paper-surface min-[1280px]:flex',
)

/** 注意力条「去答复 / 去裁定」入口：宽屏切到待办页签；中宽展开抽屉；窄屏打开底部 Sheet。 */
function openDialogue() {
  void refreshDialogue()
  if (narrow.value) {
    sheetOpen.value = true
    return
  }
  activeTab.value = 'todo'
  if (!props.drawer && !wide.value) emit('open-drawer')
}

/** 生成动态细条「查看过程」入口：切到依据页签（窄屏隐藏该入口，不处理）。 */
function openEvidence() {
  if (narrow.value) return
  activeTab.value = 'evidence'
  if (!props.drawer && !wide.value) emit('open-drawer')
}

/** 仅切换待办页签（抽屉已展开时由工作台调用）。 */
function openTodo() {
  activeTab.value = 'todo'
  void refreshDialogue()
}

function onSheetLocateEvidence(query: string) {
  sheetOpen.value = false
  emit('locate-evidence', query)
}

function onSheetJumpChapter(ordinal: number) {
  sheetOpen.value = false
  emit('jump-chapter', ordinal)
}

watch(() => store.rewrite.chapterKey, (key) => {
  if (key && sheetOpen.value) sheetOpen.value = false
})

let lastLoadedDirectorRunId: number | null = null
watch(
  () => run.value?.run.id,
  (runId, prevRunId) => {
    if (runId == null) {
      lastLoadedDirectorRunId = null
      if (prevRunId != null) store.decisions.value = []
      return
    }
    const switchedRun = prevRunId != null && prevRunId !== runId
    if (!switchedRun && lastLoadedDirectorRunId === runId) return
    if (switchedRun) {
      store.decisions.value = []
    } else if ((store.decisions.value?.length ?? 0) > 0) {
      lastLoadedDirectorRunId = runId
      return
    }
    lastLoadedDirectorRunId = runId
    void store.loadDirector().catch(() => {
      if (lastLoadedDirectorRunId === runId) lastLoadedDirectorRunId = null
    })
  },
  { immediate: true },
)

defineExpose({ openDialogue, openEvidence, openTodo })

/* ---------------- 依据页签：当前章审校理由 + 本章过程 ---------------- */

const processEvents = computed(() => {
  const all = activity.value?.events ?? []
  const currentOrdinal = selectedOrdinal.value
  const chapterKey = (run.value?.chapters ?? []).find((c) => c.ordinal === currentOrdinal)?.chapterKey
  const scoped = all.filter(
    (event) =>
      (currentOrdinal != null && event.chapterOrdinal === currentOrdinal)
      || (!!chapterKey && !!event.chapterKey && event.chapterKey === chapterKey),
  )
  if (scoped.length) return scoped
  return all.filter((event) => event.chapterOrdinal == null && !event.chapterKey)
})
const processRunning = computed(
  () => (run.value?.chapters ?? []).find((c) => c.ordinal === selectedOrdinal.value)?.status === 'RUNNING',
)

/* ---------------- 对话提交适配（与导演页签同一组 store 方法） ---------------- */

async function submitDecision(payload: DecisionSubmitPayload): Promise<boolean> {
  const ok =
    payload.replyType === 'ANSWER'
      ? await store.answerRequest(payload.text, payload.optionId)
      : await store.decideRequest(payload.replyType, payload.text)
  if (ok) await refreshDialogue()
  return ok
}

async function resolveProposal(payload: ProposalResolvePayload): Promise<boolean> {
  const ok = await store.resolveProposal(payload.accept, payload.note)
  if (ok) await refreshDialogue()
  return ok
}

async function sendMessage(text: string): Promise<boolean> {
  try {
    return await sendDialogueMessage(text)
  } catch (err) {
    toast.error('消息发送失败', err instanceof Error ? err.message : undefined)
    return false
  }
}

const tabs: Array<{ key: RailTab; label: string }> = [
  { key: 'todo', label: '待办' },
  { key: 'dialogue', label: '对话' },
  { key: 'evidence', label: '依据' },
]
</script>

<template>
  <aside :class="rootClass" aria-label="待办、对话与依据" data-work-rail>
    <Tabs v-model="activeTab" class="flex h-full min-h-0 flex-col">
      <!-- 页签条 -->
      <div class="flex shrink-0 items-center gap-1 border-b border-mist-line px-2 py-1.5" data-rail-tabs>
        <TabsList aria-label="工作台右栏页签" class="min-w-0 flex-1">
          <TabsTrigger
            v-for="tab in tabs"
            :key="tab.key"
            :value="tab.key"
            :data-rail-tab="tab.key"
          >
            <span class="inline-flex items-center gap-1.5">
              {{ tab.label }}
              <Badge
                v-if="tab.key === 'todo' && pendingCount > 0"
                variant="outline"
                class="border-cinnabar-line px-1 text-cinnabar"
                data-pending-count
              >{{ pendingCount }}</Badge>
            </span>
          </TabsTrigger>
        </TabsList>
        <button
          v-if="props.drawer"
          type="button"
          class="inline-flex size-7 shrink-0 items-center justify-center rounded-md text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          aria-label="关闭待办抽屉"
          data-rail-close
          @click="emit('close')"
        >
          <X class="size-4" aria-hidden="true" />
        </button>
        <button
          v-else-if="props.collapsible"
          type="button"
          class="inline-flex size-7 shrink-0 items-center justify-center rounded-md text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          aria-label="收起副驾"
          data-rail-collapse
          @click="emit('collapse')"
        >
          <PanelRightClose class="size-4" aria-hidden="true" />
        </button>
      </div>

      <!-- 待办页签：决策卡直接办理 + 零滚动冲突与重写行动区 -->
      <TabsPane value="todo" class="min-h-0 flex-1 overflow-y-auto">
        <section class="space-y-3 p-3.5" aria-label="待办决策" data-todo-tab>
          <DecisionCard
            v-if="hasDecisions"
            :request="effectiveRequest"
            :proposal="effectiveProposal"
            :busy="runBusy === 'pending'"
            @submit="submitDecision"
            @resolve="resolveProposal"
          />
          <ConflictActionPanel
            @locate-evidence="(query: string) => emit('locate-evidence', query)"
            @jump-chapter="(ordinal: number) => emit('jump-chapter', ordinal)"
          />
          <WorkRailIdleSummary v-if="!hasDecisions && !hasConflicts" />
          <div
            v-if="dialogueError"
            class="flex items-center justify-between gap-2 rounded-md border border-mist-line bg-paper px-2.5 py-2 text-caption text-ink-secondary"
          >
            <span class="min-w-0">对话刷新失败，已保留上次数据</span>
            <Button variant="ghost" size="sm" data-todo-retry @click="refreshDialogue">重试</Button>
          </div>
        </section>
      </TabsPane>

      <!-- 对话页签：完整时间线 + 输入框 -->
      <TabsPane value="dialogue" class="flex min-h-0 flex-1 flex-col">
        <section class="flex min-h-0 flex-1 flex-col" aria-label="对话与决策卡">
          <DialoguePanel
            :items="dialogueItems"
            :pending-request="dialoguePendingRequest"
            :pending-proposal="dialoguePendingProposal"
            :loading="dialogueLoading"
            :error="dialogueError"
            :busy="runBusy === 'pending'"
            :sending="dialogueSending"
            :submit="submitDecision"
            :resolve="resolveProposal"
            :send="sendMessage"
            @retry="refreshDialogue"
          />
        </section>
      </TabsPane>

      <!-- 依据页签：当前章审校理由与过程轨迹 -->
      <TabsPane value="evidence" class="min-h-0 flex-1 overflow-y-auto">
        <section class="space-y-3 p-3.5" aria-label="依据与理由" data-evidence-tab>
          <ReviewReasons
            v-if="resolvedCandidate"
            :review="resolvedCandidate.review"
            :continuity="resolvedCandidate.continuity ?? null"
          />
          <p v-else class="text-xs leading-5 text-ink-tertiary" data-evidence-empty>
            当前章暂无候选审校依据。生成候选稿后，这里会展示审校理由与连续性裁定。
          </p>
          <ProcessCard
            v-if="processEvents.length"
            :events="processEvents"
            :running="processRunning"
          />
        </section>
      </TabsPane>
    </Tabs>
  </aside>

  <!-- 窄屏（<1024px）：浮动待办胶囊（传送到页面级浮层，避开底部安全区） -->
  <Teleport to="body">
    <div
      v-if="pendingCount > 0 && narrow && !sheetOpen"
      class="fixed inset-x-4 bottom-[calc(1rem+env(safe-area-inset-bottom))] z-40"
    >
      <Button
        class="w-full shadow-overlay"
        data-rail-sheet-trigger
        @click="openDialogue"
      >
        待办 {{ pendingCount }} · 去处理
      </Button>
    </div>
  </Teleport>

  <!-- 窄屏底部 Sheet：冲突行动区置于对话面板上方，与右栏共享同一份数据 -->
  <Sheet
    v-model:open="sheetOpen"
    side="bottom"
    title="待办与对话"
    description="导演需要你决定时，这里会出现决策卡；提交后导演将在下一回合采纳。"
  >
    <div class="flex h-full min-h-[52dvh] flex-col gap-3">
      <div v-if="hasConflicts" class="max-h-[42dvh] shrink-0 overflow-y-auto" data-sheet-conflicts>
        <ConflictActionPanel
          @locate-evidence="onSheetLocateEvidence"
          @jump-chapter="onSheetJumpChapter"
        />
      </div>
      <DialoguePanel
        class="min-h-0 flex-1"
        :items="dialogueItems"
        :pending-request="dialoguePendingRequest"
        :pending-proposal="dialoguePendingProposal"
        :loading="dialogueLoading"
        :error="dialogueError"
        :busy="runBusy === 'pending'"
        :sending="dialogueSending"
        :submit="submitDecision"
        :resolve="resolveProposal"
        :send="sendMessage"
        @retry="refreshDialogue"
      />
    </div>
  </Sheet>
</template>