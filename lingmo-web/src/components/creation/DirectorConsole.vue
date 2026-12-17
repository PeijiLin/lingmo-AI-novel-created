<script setup lang="ts">
/**
 * A6 导演工作区：当前任务的待处理卡点（问询/重写授权/规划变更）、决策时间线与执行章卡版本。
 *
 * 卡点刷新后仍在（由 run 详情 pending 与专用列表共同恢复）；答复/裁定携带期望版本，
 * 冲突时提示刷新而不是静默覆盖。
 */
import { computed, onMounted, ref } from 'vue'
import { RefreshCw } from 'lucide-vue-next'
import { Badge, Button } from '@/components/ui'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useBookDirector } from '@/composables/useBookDirector'
import { useToast } from '@/composables/useToast'
import DirectorPendingCard from './DirectorPendingCard.vue'

const props = withDefaults(defineProps<{ bookId: number; focusRequestId?: string }>(), {
  focusRequestId: undefined,
})

const toast = useToast()

const emit = defineEmits<{ (e: 'error', err: unknown): void }>()

const {
  run,
  decisions,
  pendingRequest,
  pendingProposal,
  loading,
  busy,
  cards,
  cardsChapterKey,
  load,
  refresh,
  respond,
  resolve,
  loadCards,
} = useBookDirector(props.bookId)

const loadFailed = ref<string | null>(null)

async function loadConsole(checkFocus = false) {
  loadFailed.value = null
  try {
    await load()
    // 终审 Important-3：通知深链带卡点标识，加载后不一致说明该卡点已被处理/失效，
    // 明确提示而不是静默落到当前状态——过期答复的版本拒绝在卡点卡上本身仍生效。
    if (checkFocus && props.focusRequestId && pendingRequest.value?.requestId !== props.focusRequestId) {
      toast.warning('该卡点已处理或已失效', '当前显示的是最新待处理状态（如有），请核对后再答复')
    }
  } catch (err) {
    loadFailed.value = err instanceof Error ? err.message : '请稍后重试'
    emit('error', err)
  }
}

onMounted(() => loadConsole(true))

const actionLabel: Record<string, string> = {
  REFINE_CHAPTER: '细化章卡',
  GENERATE_NEXT: '生成下一章',
  REWRITE_CHAPTER: '定向重写',
  REVIEW_RANGE: '范围检查',
  PROPOSE_PLAN_CHANGE: '规划变更',
  ASK_AUTHOR: '请求作者',
  FINISH: '完成',
  UNKNOWN: '未知动作',
}

const decisionStatusLabel: Record<string, string> = {
  DISPATCHED: '已派发',
  FINISH_VERIFIED: '完成已核',
  APPLIED: '已应用',
  WAITING_CONFIRMATION: '等待处理',
  OBSOLETE: '依据过期',
  REJECTED: '已拒绝',
  FAILED: '失败',
}

async function submitAnswer(text: string): Promise<boolean> {
  try {
    await respond('ANSWER', text)
    return true
  } catch (err) {
    emit('error', err)
    return false
  }
}

async function submitDecision(replyType: 'APPROVE' | 'REJECT'): Promise<boolean> {
  try {
    await respond(replyType)
    return true
  } catch (err) {
    emit('error', err)
    return false
  }
}

async function submitProposal(accept: boolean): Promise<boolean> {
  try {
    await resolve(accept)
    return true
  } catch (err) {
    emit('error', err)
    return false
  }
}

const chapterOptions = computed(() =>
  (run.value?.chapters ?? []).map((chapter) => ({
    key: chapter.chapterKey,
    label: `第 ${chapter.ordinal} 章 · ${chapter.status}`,
  })),
)
const selectedChapter = ref('')

async function openCards() {
  if (!selectedChapter.value) return
  try {
    await loadCards(selectedChapter.value)
  } catch (err) {
    emit('error', err)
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
      <Badge v-if="run">{{ run.run.status }}</Badge>
      <span v-if="run" class="text-xs text-ink-secondary">
        第 {{ run.run.startOrdinal }}–{{ run.run.endOrdinal }} 章 · {{ run.usage.usedTokens }} tokens
      </span>
      <Button variant="ghost" size="sm" class="ml-auto" :loading="loading" aria-label="刷新导演账本" @click="refresh">
        <RefreshCw class="size-3.5" />
        刷新
      </Button>
    </header>

    <InkError
      v-if="loadFailed"
      title="导演账本加载失败"
      :description="loadFailed"
      @retry="loadConsole(false)"
    />

    <template v-else>
    <InkEmpty
      v-if="!run && !loading"
      title="尚无整书任务"
      description="请先在「规划与生成」工作区确认规划并启动任务。"
    />

    <!-- 待处理：作者卡点与规划变更提案（与整书任务面板共用） -->
    <DirectorPendingCard
      :request="pendingRequest"
      :proposal="pendingProposal"
      :busy="busy"
      :answer="submitAnswer"
      :decision="submitDecision"
      :resolve-proposal="submitProposal"
    />

    <!-- 决策时间线 -->
    <section aria-label="决策时间线">
      <h3 class="text-xs font-semibold text-ink-secondary">决策记录（{{ decisions.length }}）</h3>
      <ol v-if="decisions.length" class="mt-2 space-y-1.5">
        <li v-for="decision in decisions" :key="decision.id" class="rounded border border-mist-line bg-paper/60 px-3 py-2">
          <div class="flex flex-wrap items-center gap-2">
            <span class="font-book text-xs font-semibold text-cinnabar">第 {{ decision.round }} 拍</span>
            <Badge variant="outline">{{ actionLabel[decision.action] ?? decision.action }}</Badge>
            <Badge>{{ decisionStatusLabel[decision.status] ?? decision.status }}</Badge>
            <span v-if="decision.targetChapterKey" class="text-caption text-ink-tertiary">目标 {{ decision.targetChapterKey.slice(0, 8) }}</span>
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
