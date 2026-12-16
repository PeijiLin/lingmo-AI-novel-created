<script setup lang="ts">
/**
 * 任务进度卡：状态头 + 当前进度 + 待处理卡点（就地答复/裁定）+ 试写确认 + 任务操作。
 * 所有数据由 WholeBookRunPanel 传入，操作以事件 / 回调交回父级。
 */
import { computed, ref } from 'vue'
import { Ban, Pause, Play, RotateCcw } from 'lucide-vue-next'
import { Badge, Button, Input } from '@/components/ui'
import DirectorPendingCard from './DirectorPendingCard.vue'
import { RUN_STATUS_LABEL, RUN_WAITING_LABEL } from './runShared'
import type {
  AuthorRequest,
  BookRunChapter,
  BookRunDetail,
  PlanProposal,
  RunActivity,
  RunActivityEvent,
} from '@/api/wholeBook'

const props = defineProps<{
  detail: BookRunDetail
  currentLine: string
  activity: RunActivity | null
  activityLoading: boolean
  progress: { adopted: number; ready: number; running: number; pending: number; total: number }
  progressPercent: number
  recentEvent: RunActivityEvent | null
  planMatches: boolean
  confirmedPlanVersion?: number | null
  awaitingTrial: boolean
  actions: string[]
  busy: boolean
  creating: boolean
  retrying: boolean
  pendingRequest: AuthorRequest | null
  pendingProposal: PlanProposal | null
  pendingBusy: boolean
  answer?: (text: string) => Promise<boolean>
  decision?: (replyType: 'APPROVE' | 'REJECT') => Promise<boolean>
  resolveProposal?: (accept: boolean) => Promise<boolean>
}>()

const emit = defineEmits<{
  pause: []
  resume: [endOrdinal?: number]
  'retry-step': [chapter: BookRunChapter]
  cancel: []
}>()

const trialEnd = ref('')

const attentionChapter = computed(
  () => props.detail.chapters.find((chapter) => chapter.status === 'NEEDS_ATTENTION') ?? null,
)

function can(action: string): boolean {
  return props.actions.includes(action)
}

function confirmScope() {
  emit('resume', Number(trialEnd.value) || undefined)
}

function retryAttention() {
  if (attentionChapter.value) emit('retry-step', attentionChapter.value)
}
</script>

<template>
  <!-- 任务状态头 -->
  <header class="flex flex-wrap items-center gap-2" data-run-header>
    <Badge>{{ RUN_STATUS_LABEL[detail.run.status] ?? detail.run.status }}</Badge>
    <span v-if="detail.run.waitingReason" class="text-xs text-ink-secondary" data-run-waiting>
      {{ RUN_WAITING_LABEL[detail.run.waitingReason] ?? detail.run.waitingReason }}
    </span>
    <span class="text-xs text-ink-secondary">
      第 {{ detail.run.startOrdinal }}–{{ detail.run.endOrdinal }} 章 · 已用 {{ detail.usage.usedTokens }} tokens
    </span>
    <span v-if="!planMatches" class="text-caption text-cinnabar">规划已派生新版本，本任务基于旧确认版</span>
    <span v-if="detail.run.detail" class="w-full text-xs text-cinnabar">{{ detail.run.detail }}</span>
  </header>

  <!-- 当前进度：现在在做什么 + 已采用/规划 -->
  <section class="rounded border border-mist-line bg-paper/60 p-3" aria-label="当前进度" data-run-progress>
    <div class="flex flex-wrap items-center gap-2">
      <div class="min-w-0 flex-1">
        <p class="text-xs font-semibold text-ink">{{ currentLine }}</p>
        <p class="mt-0.5 text-caption text-ink-tertiary">
          <template v-if="activity?.current?.node">角色 {{ activity.current.node }} · </template>
          <template v-if="activity?.current?.activeModelCall">模型调用中 · </template>
          已用 {{ detail.usage.usedTokens }} tokens
        </p>
      </div>
      <span class="text-xs text-ink-secondary" data-run-progress-count>
        已采用 {{ progress.adopted }} / 规划 {{ progress.total }} 章
      </span>
    </div>
    <div class="mt-2 h-1.5 overflow-hidden rounded-full bg-mist-line/50" data-run-progress-bar>
      <div class="h-full rounded-full bg-cinnabar transition-[width]" :style="{ width: `${progressPercent}%` }" />
    </div>
    <p v-if="recentEvent" class="mt-1.5 truncate text-caption text-ink-secondary" data-run-last-action>
      最近动作：{{ recentEvent.label }}
      <template v-if="recentEvent.chapterOrdinal"> · 第 {{ recentEvent.chapterOrdinal }} 章</template>
    </p>
    <p v-else-if="activityLoading" class="mt-1.5 text-caption text-ink-tertiary">正在读取过程…</p>
  </section>

  <!-- 待处理卡点（就地答复/裁定，携带期望版本） -->
  <section
    v-if="pendingRequest || pendingProposal"
    class="space-y-2"
    aria-label="待处理卡点"
    data-run-pending
  >
    <h4 class="text-xs font-semibold text-ink">待处理卡点</h4>
    <DirectorPendingCard
      :request="pendingRequest"
      :proposal="pendingProposal"
      :busy="pendingBusy"
      :answer="answer"
      :decision="decision"
      :resolve-proposal="resolveProposal"
    />
  </section>

  <!-- 试写确认 -->
  <section
    v-if="awaitingTrial"
    class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3"
    aria-label="试写确认"
    data-trial-confirm
  >
    <h4 class="text-xs font-semibold text-ink">首章试写已生成，请确认后继续</h4>
    <p class="mt-1 text-xs leading-5 text-ink-secondary">
      可先在下方章节列表审阅首章候选；确认后按规划范围继续，或指定末章缩减任务。
    </p>
    <div class="mt-3 flex flex-wrap items-center gap-2">
      <div class="flex items-center gap-1">
        <Input v-model="trialEnd" class="h-7 w-20" inputmode="numeric" placeholder="末章" data-trial-end />
        <Button variant="outline" size="sm" :disabled="!trialEnd" :loading="busy" data-trial-confirm-scope @click="confirmScope">
          缩减到该章
        </Button>
      </div>
      <Button variant="default" size="sm" :loading="busy" data-trial-confirm-all @click="emit('resume')">
        <Play class="size-3.5" />
        确认继续全范围
      </Button>
      <Button variant="ghost" size="sm" :loading="busy" data-trial-pause @click="emit('pause')">
        <Pause class="size-3.5" />
        暂停
      </Button>
    </div>
  </section>

  <!-- 任务操作 -->
  <div v-if="can('pause') || can('resume') || can('cancel') || can('retry-step')" class="flex flex-wrap gap-2" data-run-actions>
    <Button v-if="can('pause')" variant="outline" size="sm" :loading="busy" data-run-pause @click="emit('pause')">
      <Pause class="size-3.5" />
      暂停任务
    </Button>
    <Button v-if="can('resume') && !awaitingTrial" variant="outline" size="sm" :loading="busy" data-run-resume @click="emit('resume', undefined)">
      <Play class="size-3.5" />
      继续任务
    </Button>
    <Button
      v-if="can('retry-step') && attentionChapter"
      variant="outline"
      size="sm"
      :loading="retrying"
      data-run-retry-step
      @click="retryAttention"
    >
      <RotateCcw class="size-3.5" />
      重试失败章
    </Button>
    <Button v-if="can('cancel')" variant="ghost" size="sm" :loading="busy" data-run-cancel @click="emit('cancel')">
      <Ban class="size-3.5" />
      取消任务
    </Button>
  </div>
</template>
