<script setup lang="ts">
/**
 * 整书工作台右栏（方案 A 三栏）：卡点 / 对话（计数）/ 依据三页签。
 * - 宽屏（≥1120px）：常驻右栏，对话页签承载 DialoguePanel（决策卡唯一入口）；
 * - 窄屏（<1120px）：右栏隐藏，待决时底部触发条打开底部 Sheet 承载同一对话面板；
 * - 数据：对话时间线由本组件唯一的 useRunDialogue 轮询，两处面板只做展示；
 *   卡点状态以服务端 pending 为准，提交走页面级 useWholeBook store。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { Badge, Button, Sheet, Tabs, TabsList, TabsPane, TabsTrigger } from '@/components/ui'
import { toast } from '@/composables/useToast'
import { useRunDialogue } from '@/composables/useRunDialogue'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { DecisionSubmitPayload, ProposalResolvePayload } from '@/composables/dialogueTypes'
import DialoguePanel from './DialoguePanel.vue'
import ProcessCard from './ProcessCard.vue'
import ReviewReasons from './ReviewReasons.vue'

const store = useWholeBook()
const {
  bookId, run, runBusy, pendingRequest, pendingProposal,
  candidate, activity, selectedOrdinal,
} = store

type RailTab = 'gate' | 'dialogue' | 'evidence'
const activeTab = ref<RailTab>('gate')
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
    const status = run.value?.run.status
    return !!status && !['READY', 'CANCELLED'].includes(status)
  },
})

const effectiveRequest = computed(() => dialoguePendingRequest.value ?? pendingRequest.value)
const effectiveProposal = computed(() => dialoguePendingProposal.value ?? pendingProposal.value)
const pendingCount = computed(
  () => (effectiveRequest.value ? 1 : 0) + (effectiveProposal.value ? 1 : 0),
)

/* ---------------- 页签与宽窄屏 ---------------- */

const wide = ref(typeof window !== 'undefined' && window.innerWidth >= 1120)

function updateWide() {
  wide.value = window.innerWidth >= 1120
}

onMounted(() => {
  updateWide()
  window.addEventListener('resize', updateWide)
})
onBeforeUnmount(() => window.removeEventListener('resize', updateWide))

/** 主栏提示条入口：宽屏切到对话页签，窄屏打开底部 Sheet。 */
function openDialogue() {
  if (wide.value) {
    activeTab.value = 'dialogue'
  } else {
    sheetOpen.value = true
    void refreshDialogue()
  }
}

defineExpose({ openDialogue })

/* ---------------- 卡点页签统计与摘要 ---------------- */

const chapters = computed(() => run.value?.chapters ?? [])
const statReady = computed(() => chapters.value.filter((c) => c.status === 'READY').length)
const statRunning = computed(() => chapters.value.filter((c) => c.status === 'RUNNING').length)
const statAttention = computed(() => chapters.value.filter((c) => c.status === 'NEEDS_ATTENTION').length)
const statPending = computed(() => chapters.value.filter((c) => c.status === 'PENDING').length)

/* ---------------- 依据页签：当前章审校理由 + 本章过程 ---------------- */

const processEvents = computed(() => {
  const all = activity.value?.events ?? []
  const currentOrdinal = selectedOrdinal.value
  const chapterKey = chapters.value.find((c) => c.ordinal === currentOrdinal)?.chapterKey
  const scoped = all.filter(
    (event) =>
      (currentOrdinal != null && event.chapterOrdinal === currentOrdinal)
      || (!!chapterKey && !!event.chapterKey && event.chapterKey === chapterKey),
  )
  if (scoped.length) return scoped
  return all.filter((event) => event.chapterOrdinal == null && !event.chapterKey)
})
const processRunning = computed(
  () => chapters.value.find((c) => c.ordinal === selectedOrdinal.value)?.status === 'RUNNING',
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
  { key: 'gate', label: '卡点' },
  { key: 'dialogue', label: '对话' },
  { key: 'evidence', label: '依据' },
]
</script>

<template>
  <aside
    class="hidden h-full min-h-0 w-full flex-col bg-paper-surface min-[1120px]:flex"
    aria-label="卡点、对话与依据"
    data-work-rail
  >
    <Tabs v-model="activeTab" class="flex h-full min-h-0 flex-col">
      <!-- 页签条 -->
      <div class="shrink-0 border-b border-mist-line px-2 py-1.5" data-rail-tabs>
        <TabsList aria-label="工作台右栏页签">
          <TabsTrigger
            v-for="tab in tabs"
            :key="tab.key"
            :value="tab.key"
            :data-rail-tab="tab.key"
          >
            <span class="inline-flex items-center gap-1.5">
              {{ tab.label }}
              <Badge
                v-if="tab.key === 'dialogue' && pendingCount > 0"
                variant="outline"
                class="border-cinnabar-line px-1 text-cinnabar"
                data-pending-count
              >{{ pendingCount }}</Badge>
            </span>
          </TabsTrigger>
        </TabsList>
      </div>

      <!-- 卡点页签：待决摘要 + 章节统计 -->
      <TabsPane value="gate" class="min-h-0 flex-1 overflow-y-auto">
        <section class="space-y-4 p-3.5" aria-label="卡点概览" data-gate-tab>
      <template v-if="effectiveRequest || effectiveProposal">
        <div class="rounded-md border border-cinnabar-line/70 bg-paper p-3">
          <p v-if="effectiveRequest?.intro" class="text-caption leading-5 text-ink-secondary">
            {{ effectiveRequest.intro }}
          </p>
          <p v-if="effectiveRequest" class="text-sm font-medium leading-6 text-ink">
            {{ effectiveRequest.question }}
          </p>
          <template v-else-if="effectiveProposal">
            <p class="text-sm font-medium leading-6 text-ink">规划变更提案</p>
            <p class="mt-0.5 text-caption leading-5 text-ink-secondary">理由：{{ effectiveProposal.reason }}</p>
          </template>
          <Button class="mt-2.5 w-full" size="sm" data-gate-to-dialogue @click="activeTab = 'dialogue'">
            去对话里选择
          </Button>
        </div>
      </template>
      <p v-else class="text-xs leading-5 text-ink-tertiary" data-gate-empty>
        导演需要你决定时，这里会出现决策卡。
      </p>

      <div data-rail-stats>
        <h3 class="text-xs font-semibold text-ink-secondary">进度概览</h3>
        <div class="mt-2 grid grid-cols-4 gap-2 text-center">
          <div class="rounded-md border border-mist-line bg-paper px-1 py-2">
            <b class="block text-sm text-ink">{{ statReady }}</b>
            <span class="text-caption text-ink-tertiary">可审</span>
          </div>
          <div class="rounded-md border border-mist-line bg-paper px-1 py-2">
            <b class="block text-sm text-ink">{{ statRunning }}</b>
            <span class="text-caption text-ink-tertiary">生成中</span>
          </div>
          <div class="rounded-md border border-mist-line bg-paper px-1 py-2">
            <b class="block text-sm text-cinnabar">{{ statAttention }}</b>
            <span class="text-caption text-ink-tertiary">需处理</span>
          </div>
          <div class="rounded-md border border-mist-line bg-paper px-1 py-2">
            <b class="block text-sm text-ink">{{ statPending }}</b>
            <span class="text-caption text-ink-tertiary">待写</span>
          </div>
        </div>
        </div>
        </section>
      </TabsPane>

      <!-- 对话页签：时间线 + 决策卡（唯一入口） -->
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
            v-if="candidate"
            :review="candidate.review"
            :continuity="candidate.continuity ?? null"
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

  <!-- 窄屏：待决底部触发条（传送到页面级浮层，不受右栏隐藏影响） -->
  <Teleport to="body">
    <div
      v-if="pendingCount > 0 && !wide && !sheetOpen"
      class="fixed inset-x-4 bottom-4 z-40 min-[1120px]:hidden"
    >
      <Button
        class="w-full shadow-overlay"
        data-rail-sheet-trigger
        @click="openDialogue"
      >
        导演在等你决定 · 去处理
      </Button>
    </div>
  </Teleport>

  <!-- 窄屏底部 Sheet：与右栏对话页签同一份时间线数据 -->
  <Sheet
    v-model:open="sheetOpen"
    side="bottom"
    title="对话与决策卡"
    description="导演需要你决定时，这里会出现决策卡；提交后导演将在下一回合采纳。"
  >
    <div class="flex h-full min-h-[52dvh] flex-col">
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
    </div>
  </Sheet>
</template>
