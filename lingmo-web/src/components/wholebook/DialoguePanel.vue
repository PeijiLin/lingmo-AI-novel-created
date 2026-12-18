<script setup lang="ts">
/**
 * 右栏「对话」页签：状态条 + 时间线（消息/决策卡/回执）+ 输入框。
 * 无待处理卡时输入框禁用；pending 以服务端 pendingRequest/pendingProposal 为准。
 */
import { computed } from 'vue'
import InkError from '@/components/base/InkError.vue'
import DialogueTimeline from './DialogueTimeline.vue'
import DialogueComposer from './DialogueComposer.vue'
import type {
  AuthorRequest,
  DialogueItem,
  PlanProposal,
} from '@/api/wholeBook'
import type {
  DecisionSubmitPayload,
  ProposalResolvePayload,
} from '@/composables/dialogueTypes'

const props = withDefaults(
  defineProps<{
    items?: DialogueItem[]
    pendingRequest?: AuthorRequest | null
    pendingProposal?: PlanProposal | null
    loading?: boolean
    error?: string | null
    busy?: boolean
    sending?: boolean
    submit?: (payload: DecisionSubmitPayload) => Promise<boolean | void> | boolean | void
    resolve?: (payload: ProposalResolvePayload) => Promise<boolean | void> | boolean | void
    send?: (text: string) => Promise<boolean> | boolean
  }>(),
  {
    items: () => [],
    pendingRequest: null,
    pendingProposal: null,
    loading: false,
    error: null,
    busy: false,
    sending: false,
  },
)

const emit = defineEmits<{ retry: [] }>()

const hasPending = computed(() => !!props.pendingRequest || !!props.pendingProposal)
const canCompose = computed(() => hasPending.value)

/** 聚合展示条目：服务端时间线 + 兜底补齐尚未出现在时间线里的待处理卡 */
const displayItems = computed<DialogueItem[]>(() => {
  const list = [...(props.items ?? [])]
  if (
    props.pendingRequest &&
    !list.some(
      (item) =>
        item.kind === 'AUTHOR_REQUEST' && item.request?.requestId === props.pendingRequest?.requestId,
    )
  ) {
    list.push({
      kind: 'AUTHOR_REQUEST',
      id: `pending-request-${props.pendingRequest.requestId}`,
      createdAt: props.pendingRequest.createdAt,
      request: props.pendingRequest,
    })
  }
  if (
    props.pendingProposal &&
    !list.some(
      (item) =>
        item.kind === 'PLAN_PROPOSAL' && item.proposal?.proposalId === props.pendingProposal?.proposalId,
    )
  ) {
    list.push({
      kind: 'PLAN_PROPOSAL',
      id: `pending-proposal-${props.pendingProposal.proposalId}`,
      createdAt: props.pendingProposal.createdAt,
      proposal: props.pendingProposal,
    })
  }
  return list.sort((a, b) => (a.createdAt || '').localeCompare(b.createdAt || ''))
})

const errorDescription = computed(() => {
  if (!props.error) return ''
  return props.error.includes('已保留上次数据')
    ? props.error
    : `${props.error}，已保留上次数据`
})

function forwardSubmit(payload: DecisionSubmitPayload) {
  return props.submit?.(payload)
}

function forwardResolve(payload: ProposalResolvePayload) {
  return props.resolve?.(payload)
}

async function handleSend(text: string): Promise<boolean> {
  if (!props.send) return false
  try {
    const ok = await props.send(text)
    return ok !== false
  } catch {
    return false
  }
}
</script>

<template>
  <section
    class="flex h-full min-h-0 flex-col bg-paper-surface"
    aria-label="对话与决策卡"
    data-dialogue-panel
  >
    <!-- 状态条 -->
    <header
      class="flex shrink-0 items-center justify-between gap-2 border-b border-mist-line bg-paper-surface px-3 py-2"
      :data-dialogue-status="hasPending ? 'pending' : 'idle'"
    >
      <div class="flex min-w-0 items-center gap-1.5 text-xs">
        <span
          class="size-1.5 shrink-0 rounded-full"
          :class="
            hasPending
              ? 'motion-safe:animate-pulse bg-cinnabar'
              : 'bg-mist'
          "
          aria-hidden="true"
        />
        <span class="truncate font-medium text-ink">
          {{ hasPending ? '导演正在等你决定' : '暂无待处理卡点' }}
        </span>
      </div>
      <span class="shrink-0 text-caption text-ink-tertiary">
        {{ hasPending ? (pendingRequest ? '待答复' : '待裁定') : '仅供查看' }}
      </span>
    </header>

    <!-- 刷新失败内联错误条（保留上次数据） -->
    <InkError
      v-if="error"
      compact
      class="mx-2 mt-2"
      title="对话刷新失败"
      :description="errorDescription"
      @retry="emit('retry')"
    />

    <DialogueTimeline
      :items="displayItems"
      :loading="loading"
      :busy="busy"
      @submit="forwardSubmit"
      @resolve="forwardResolve"
    />

    <DialogueComposer
      class="shrink-0"
      :disabled="!canCompose"
      :sending="sending"
      :send="handleSend"
    />
  </section>
</template>

