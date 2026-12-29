<script setup lang="ts">
/**
 * 导演工作区（重构版，原 DirectorConsole）：当前任务的待处理卡点、决策时间线与执行章卡版本。
 * 任务/卡点状态复用页面级 useWholeBook store（不再独立轮询）；
 * 组件激活时 store 轮询 tick 会顺带刷新决策列表，卸载时停止跟随。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { RefreshCw } from 'lucide-vue-next'
import { Badge, Button } from '@/components/ui'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { RUN_STATUS_LABEL, useWholeBook } from '@/composables/useWholeBookStore'
import { toast } from '@/composables/useToast'
import { useRunDialogue } from '@/composables/useRunDialogue'
import type { DecisionSubmitPayload, ProposalResolvePayload } from '@/composables/dialogueTypes'
import DialoguePanel from './DialoguePanel.vue'

const props = withDefaults(defineProps<{ bookId: number; focusRequestId?: string }>(), {
  focusRequestId: undefined,
})

const store = useWholeBook()
const { run, decisions, pendingRequest, cards, cardsChapterKey } = store

/** 对话时间线（消息 / 决策卡 / 回执）：与导演账本同源轮询，卡点处理走 store */
const {
  items: dialogueItems,
  pendingRequest: dialoguePendingRequest,
  pendingProposal: dialoguePendingProposal,
  loading: dialogueLoading,
  error: dialogueError,
  sending: dialogueSending,
  refresh: refreshDialogue,
  sendMessage: sendDialogueMessage,
} = useRunDialogue(props.bookId, () => run.value?.run.id ?? null, {
  shouldPoll: () => {
    if (store.streamState.value === 'connected') return false
    const status = run.value?.run.status
    return !!status && !['READY', 'CANCELLED'].includes(status)
  },
  refreshSignal: store.dialogueRefreshTick,
})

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

const directorBusy = ref(false)
const loadFailed = ref<string | null>(null)

async function loadDirectorBoard(checkFocus = false) {
  loadFailed.value = null
  directorBusy.value = true
  try {
    await store.loadDirector()
    // 通知深链：加载后卡点不一致说明已被处理/失效，明确提示而不是静默落到当前状态
    if (checkFocus && props.focusRequestId && pendingRequest.value?.requestId !== props.focusRequestId) {
      toast.warning('该卡点已处理或已失效', '当前显示的是最新待处理状态（如有），请核对后再答复')
    }
  } catch (err) {
    loadFailed.value = err instanceof Error ? err.message : '请稍后重试'
  } finally {
    directorBusy.value = false
  }
}

onMounted(() => {
  store.setDirectorActive(true)
  void loadDirectorBoard(true)
})
onBeforeUnmount(() => store.setDirectorActive(false))

/** 深链直达本页签时 init 仍在途：任务就绪后补拉一次导演账本 */
watch(
  () => store.run.value?.run.id,
  (id) => {
    if (id != null && !loadFailed.value) void loadDirectorBoard(false)
  },
)

const actionLabel: Record<string, string> = {
  REFINE_CHAPTER: '细化章卡', GENERATE_NEXT: '生成下一章', REWRITE_CHAPTER: '定向重写',
  REVIEW_RANGE: '范围检查', PROPOSE_PLAN_CHANGE: '规划变更', ASK_AUTHOR: '请求作者',
  FINISH: '完成', UNKNOWN: '未知动作',
}

const decisionStatusLabel: Record<string, string> = {
  DISPATCHED: '已派发', FINISH_VERIFIED: '完成已核', APPLIED: '已应用',
  WAITING_CONFIRMATION: '等待处理', OBSOLETE: '依据过期', REJECTED: '已拒绝', FAILED: '失败',
}

const chapterOptions = computed(() =>
  (run.value?.chapters ?? []).map((chapter) => ({
    key: chapter.chapterKey,
    label: `第 ${chapter.ordinal} 章 · ${RUN_STATUS_LABEL[chapter.status] ?? chapter.status}`,
  })),
)
const selectedChapter = ref('')

async function openCards() {
  if (!selectedChapter.value) return
  directorBusy.value = true
  try {
    await store.loadCards(selectedChapter.value)
  } catch (err) {
    toast.error('章卡版本加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    directorBusy.value = false
  }
}

function pretty(json: string | null | undefined): string {
  if (!json) return ''
  try {
    return JSON.stringify(JSON.parse(json), null, 2)
  } catch {
    return json
  }
}
</script>

<template>
  <section class="space-y-4" aria-label="导演工作区" data-director-console>
    <header class="flex flex-wrap items-center gap-2">
      <h2 class="font-book text-base font-semibold text-ink">导演工作区</h2>
      <Badge v-if="run" variant="outline">任务 #{{ run.run.id }}</Badge>
      <Badge v-if="run">{{ RUN_STATUS_LABEL[run.run.status] ?? run.run.status }}</Badge>
      <span v-if="run" class="text-xs text-ink-secondary">
        第 {{ run.run.startOrdinal }}–{{ run.run.endOrdinal }} 章 · {{ run.usage.usedTokens }} tokens
      </span>
      <Button variant="ghost" size="sm" class="ml-auto" :loading="directorBusy" aria-label="刷新导演账本" @click="loadDirectorBoard(false)">
        <RefreshCw class="size-3.5" />
        刷新
      </Button>
    </header>

    <InkError
      v-if="loadFailed"
      title="导演账本加载失败"
      :description="loadFailed"
      @retry="loadDirectorBoard(false)"
    />

    <template v-else>
      <InkEmpty
        v-if="!run"
        title="尚无整书任务"
        description="请先在「规划与生成」工作区确认规划并启动任务。"
      />

      <!-- 对话与决策卡：多方案选择 / 补充说明 / 消息时间线（HITL） -->
      <section
        class="flex h-[30rem] flex-col overflow-hidden rounded-lg border border-mist-line bg-paper-surface"
        aria-label="对话与决策卡"
      >
        <DialoguePanel
          :items="dialogueItems"
          :pending-request="dialoguePendingRequest"
          :pending-proposal="dialoguePendingProposal"
          :loading="dialogueLoading"
          :error="dialogueError"
          :busy="store.runBusy.value === 'pending'"
          :sending="dialogueSending"
          :submit="submitDecision"
          :resolve="resolveProposal"
          :send="sendMessage"
          @retry="refreshDialogue"
        />
      </section>

      <!-- 决策时间线 -->
      <section aria-label="决策时间线">
        <h3 class="text-xs font-semibold text-ink-secondary">决策记录（{{ decisions.length }}）</h3>
        <ol v-if="decisions.length" class="mt-2 space-y-1.5">
          <li v-for="decision in decisions" :key="decision.id" class="rounded border border-mist-line bg-paper/60 px-3 py-2">
            <div class="flex flex-wrap items-center gap-2">
              <span class="font-book text-xs font-semibold text-cinnabar">第 {{ decision.round }} 拍</span>
              <Badge variant="outline">{{ actionLabel[decision.action] ?? decision.action }}</Badge>
              <Badge>{{ decisionStatusLabel[decision.status] ?? decision.status }}</Badge>
              <span v-if="decision.targetChapterKey" class="text-caption text-ink-tertiary">
                目标 {{ decision.targetChapterKey.slice(0, 8) }}
              </span>
              <span class="ml-auto text-caption text-ink-tertiary">
                <template v-if="decision.totalTokens">{{ decision.totalTokens }} tokens · </template>
                {{ decision.createdAt?.slice(0, 16).replace('T', ' ') }}
              </span>
            </div>
            <p class="mt-1 text-xs leading-5 text-ink-secondary">{{ decision.reason }}</p>
            <p v-if="decision.detail" class="mt-0.5 text-caption text-cinnabar">{{ decision.detail }}</p>
          </li>
        </ol>
        <InkEmpty v-else class="mt-2" text="暂无决策记录。" />
      </section>

      <!-- 执行章卡版本 -->
      <section v-if="run" aria-label="执行章卡版本">
        <h3 class="text-xs font-semibold text-ink-secondary">执行章卡版本</h3>
        <div class="mt-2 flex flex-wrap items-center gap-2">
          <label class="text-xs text-ink-secondary" for="director-card-chapter">章节</label>
          <select
            id="director-card-chapter"
            v-model="selectedChapter"
            class="h-8 rounded-sm border border-mist-line bg-paper-surface px-2 text-xs text-ink"
            data-card-chapter
          >
            <option value="">选择章节</option>
            <option v-for="option in chapterOptions" :key="option.key" :value="option.key">{{ option.label }}</option>
          </select>
          <Button variant="outline" size="sm" :disabled="!selectedChapter" data-card-load @click="openCards">
            查看版本
          </Button>
        </div>
        <ul v-if="cards.length" class="mt-2 space-y-1.5" data-card-list>
          <li v-for="card in cards" :key="card.revision" class="rounded border border-mist-line bg-paper px-3 py-2">
            <span class="text-caption font-semibold text-cinnabar">v{{ card.revision }}</span>
            <pre class="mt-1 max-h-40 overflow-auto whitespace-pre-wrap text-caption leading-5 text-ink-secondary">{{ pretty(card.card) }}</pre>
          </li>
        </ul>
        <p v-else-if="cardsChapterKey" class="mt-2 text-xs text-ink-secondary">该章暂无细化版本。</p>
      </section>
    </template>
  </section>
</template>
