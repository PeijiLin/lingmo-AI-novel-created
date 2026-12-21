<script setup lang="ts">
/**
 * 通用决策卡（HITL）：
 * - 作者问询：多选项单选（radiogroup）+「其他…」+ 可选补充；旧式无选项卡保持自由文本；
 * - 重写授权：同意 / 拒绝 + 可选备注；
 * - 规划变更提案：差异 + 理由 + 备注，接受 / 拒绝；
 * - 已提交 / 已失效均渲染只读回执。
 */
import { computed, nextTick, ref, watch } from 'vue'
import { Check, PenLine, X } from 'lucide-vue-next'
import { Badge, Button, Textarea } from '@/components/ui'
import type { PlanProposal } from '@/api/wholeBook'
import type { AuthorOption, DecisionRequest, DecisionSubmitPayload, ProposalResolvePayload } from '@/composables/dialogueTypes'

const props = withDefaults(
  defineProps<{
    request?: DecisionRequest | null
    proposal?: PlanProposal | null
    busy?: boolean
    actorLabel?: string
  }>(),
  { request: null, proposal: null, busy: false, actorLabel: '导演' },
)

const emit = defineEmits<{
  submit: [payload: DecisionSubmitPayload]
  resolve: [payload: ProposalResolvePayload]
}>()

const selectedOptionId = ref<string | null>(null)
const supplement = ref('')
const freeText = ref('')
const rewriteNote = ref('')
const proposalNote = ref('')
const supplementField = ref<{ $el?: HTMLElement } | null>(null)

// 同一 requestId 可能刷新出新的审校问题（章节审校 HITL）：问题变化同样视为一张新卡，
// 清空上一轮的选项与补充，避免旧文本被误带进新决定；提交失败时卡不变，草稿仍保留。
watch(
  () => [props.request?.requestId, props.request?.question] as const,
  () => {
    selectedOptionId.value = null
    supplement.value = ''
    freeText.value = ''
    rewriteNote.value = ''
  },
)
watch(
  () => props.proposal?.proposalId,
  () => {
    proposalNote.value = ''
  },
)

const requestStatus = computed(() => props.request?.status ?? '')
const requestPending = computed(() => !!props.request && requestStatus.value === 'PENDING')
const requestExpired = computed(() => ['OBSOLETE', 'CANCELLED', 'EXPIRED'].includes(requestStatus.value))
const options = computed<AuthorOption[]>(() => props.request?.options ?? [])
const hasOptions = computed(
  () => props.request?.requestType === 'QUESTION' && options.value.length > 0,
)
const allowOther = computed(() => props.request?.allowOther !== false)

const selectedOption = computed<AuthorOption | null>(
  () => options.value.find((option) => option.id === selectedOptionId.value) ?? null,
)
const otherSelected = computed(() => selectedOptionId.value === 'other')
const canSubmitOption = computed(() => {
  if (!requestPending.value || !selectedOptionId.value) return false
  if (otherSelected.value) return supplement.value.trim().length > 0
  return true
})

function selectOption(id: string) {
  if (!requestPending.value || props.busy) return
  selectedOptionId.value = id
  if (id === 'other') {
    void nextTick(() => {
      const el = supplementField.value?.$el
      el?.focus?.()
    })
  }
}

function submitOptions() {
  if (!canSubmitOption.value || props.busy) return
  const text = supplement.value.trim()
  emit('submit', {
    replyType: 'ANSWER',
    text: text || null,
    optionId: otherSelected.value ? null : selectedOptionId.value,
  })
}

function submitFreeText() {
  const text = freeText.value.trim()
  if (!requestPending.value || !text || props.busy) return
  emit('submit', { replyType: 'ANSWER', text, optionId: null })
}

function submitDecision(replyType: 'APPROVE' | 'REJECT') {
  if (!requestPending.value || props.busy) return
  emit('submit', { replyType, text: rewriteNote.value.trim() || null, optionId: null })
}

const requestReceipt = computed(() => {
  const request = props.request
  if (!request) return { title: '', text: null as string | null }
  if (requestExpired.value) return { title: '已失效', text: null }
  let title = '已提交'
  if (request.replyType === 'APPROVE') title = '已提交：同意重写'
  else if (request.replyType === 'REJECT') title = '已提交：拒绝重写'
  else if (request.replyType === 'ANSWER') {
    const option = (request.options ?? []).find((item) => item.id === request.replyOptionId)
    title = option ? `已提交：${option.label}` : request.replyOptionId ? `已提交：${request.replyOptionId}` : '已提交答复'
  }
  return {
    title,
    text: request.replyText ? request.replyText : null,
  }
})

const proposalPending = computed(() => props.proposal?.status === 'PENDING')
const proposalReceiptTitle = computed(() => {
  switch (props.proposal?.status) {
    case 'ACCEPTED':
      return '已接受'
    case 'REJECTED':
      return '已拒绝'
    case 'OBSOLETE':
    case 'CANCELLED':
    case 'EXPIRED':
      return '已失效'
    default:
      return props.proposal?.status ?? ''
  }
})

function submitProposal(accept: boolean) {
  if (!proposalPending.value || props.busy) return
  emit('resolve', { accept, note: proposalNote.value.trim() || null })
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
  <div class="space-y-4">
    <!-- 作者卡点 / 重写授权 -->
    <article
      v-if="request"
      class="rounded-md border border-cinnabar-line/70 bg-paper-surface p-3.5 shadow-card"
      aria-label="作者卡点决策卡"
      :aria-busy="busy ? 'true' : undefined"
      data-pending-request
    >
      <header class="flex flex-wrap items-center gap-2">
        <Badge>{{ request.requestType === 'REWRITE_AUTHORIZATION' ? '重写授权' : '作者问询' }}</Badge>
        <span class="text-caption text-ink-tertiary">
          请求 {{ request.requestId.slice(0, 8) }} · 版本 {{ request.version }}
          <template v-if="request.candidateId"> · 候选 {{ request.candidateId }}</template>
        </span>
      </header>
      <p v-if="request.intro" class="mt-2 text-caption leading-5 text-ink-secondary">{{ request.intro }}</p>
      <p class="mt-1.5 text-sm font-medium leading-6 text-ink">{{ request.question }}</p>

      <!-- 已提交 / 已失效：只读回执 -->
      <div
        v-if="!requestPending"
        class="mt-3 rounded-md border border-mist-line bg-paper px-3 py-2 text-xs leading-5"
        data-decision-receipt
      >
        <p class="font-semibold" :class="requestExpired ? 'text-ink-tertiary' : 'text-ink'">
          {{ requestReceipt.title }}
        </p>
        <p v-if="requestReceipt.text" class="mt-1 whitespace-pre-wrap text-ink-secondary">{{ requestReceipt.text }}</p>
      </div>

      <!-- 多选项模式 -->
      <template v-else-if="hasOptions">
        <div
          role="radiogroup"
          :aria-label="request.question"
          class="mt-3 space-y-2"
          :aria-busy="busy ? 'true' : undefined"
        >
          <button
            v-for="option in options"
            :key="option.id"
            type="button"
            role="radio"
            :aria-checked="selectedOptionId === option.id ? 'true' : 'false'"
            :disabled="busy"
            :data-option-id="option.id"
            class="flex w-full items-start gap-2.5 rounded-md border px-3 py-2 text-left transition-colors duration-150 ease-[var(--ease-paper)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed disabled:opacity-60"
            :class="
              selectedOptionId === option.id
                ? 'border-ink-indigo bg-paper shadow-card'
                : 'border-mist-line bg-paper-surface hover:border-ink-indigo/40'
            "
            @click="selectOption(option.id)"
          >
            <span
              class="mt-0.5 flex size-4 shrink-0 items-center justify-center rounded-full border"
              :class="selectedOptionId === option.id ? 'border-ink-indigo bg-ink-indigo text-paper-surface' : 'border-mist'"
              aria-hidden="true"
            >
              <Check v-if="selectedOptionId === option.id" class="size-2.5" />
            </span>
            <span class="min-w-0 flex-1">
              <span class="flex flex-wrap items-center gap-1.5">
                <span class="text-sm font-medium leading-5 text-ink">{{ option.label }}</span>
                <Badge v-if="option.recommended" variant="outline" class="border-cinnabar-line text-cinnabar">推荐</Badge>
              </span>
              <span v-if="option.description" class="mt-0.5 block text-caption leading-5 text-ink-secondary">
                {{ option.description }}
              </span>
            </span>
          </button>

          <button
            v-if="allowOther"
            type="button"
            role="radio"
            :aria-checked="otherSelected ? 'true' : 'false'"
            :disabled="busy"
            data-option-id="other"
            class="flex w-full items-center gap-2.5 rounded-md border px-3 py-2 text-left transition-colors duration-150 ease-[var(--ease-paper)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed disabled:opacity-60"
            :class="
              otherSelected
                ? 'border-ink-indigo bg-paper shadow-card'
                : 'border-mist-line bg-paper-surface hover:border-ink-indigo/40'
            "
            @click="selectOption('other')"
          >
            <span
              class="flex size-4 shrink-0 items-center justify-center rounded-full border"
              :class="otherSelected ? 'border-ink-indigo bg-ink-indigo text-paper-surface' : 'border-mist'"
              aria-hidden="true"
            >
              <Check v-if="otherSelected" class="size-2.5" />
            </span>
            <PenLine class="size-3.5 text-ink-tertiary" aria-hidden="true" />
            <span class="text-sm leading-5 text-ink">其他…</span>
          </button>
        </div>

        <label class="mt-3 block text-xs font-semibold text-ink" :for="`decision-supplement-${request.requestId}`">
          补充说明<template v-if="otherSelected">（必填）</template>
          <template v-else-if="selectedOption">（可选）</template>
        </label>
        <Textarea
          :id="`decision-supplement-${request.requestId}`"
          ref="supplementField"
          v-model="supplement"
          class="mt-1"
          :rows="2"
          :disabled="busy"
          :placeholder="otherSelected ? '写下你的改法或补充决定' : `可补充细节，随选择一起交给${actorLabel}`"
          data-decision-supplement
        />
        <div class="mt-2.5 flex justify-end">
          <Button
            variant="default"
            size="sm"
            :loading="busy"
            :disabled="!canSubmitOption || busy"
            data-decision-submit
            @click="submitOptions"
          >
            <Check class="size-3.5" />
            提交决定
          </Button>
        </div>
      </template>

      <!-- 旧式无选项问询：自由文本 -->
      <template v-else-if="request.requestType === 'QUESTION'">
        <label class="mt-3 block text-xs font-semibold text-ink" :for="`answer-${request.requestId}`">答复</label>
        <Textarea
          :id="`answer-${request.requestId}`"
          v-model="freeText"
          class="mt-1"
          :rows="3"
          :disabled="busy"
          :placeholder="`补充信息或决定，交给${actorLabel}下一回合`"
          data-author-answer
        />
        <div class="mt-2 flex justify-end">
          <Button
            variant="default"
            size="sm"
            :loading="busy"
            :disabled="!freeText.trim() || busy"
            data-author-answer-submit
            @click="submitFreeText"
          >
            提交答复
          </Button>
        </div>
      </template>

      <!-- 重写授权：同意 / 拒绝 -->
      <template v-else>
        <label class="mt-3 block text-xs font-semibold text-ink" :for="`rewrite-note-${request.requestId}`">备注（可选）</label>
        <Textarea
          :id="`rewrite-note-${request.requestId}`"
          v-model="rewriteNote"
          class="mt-1"
          :rows="2"
          :disabled="busy"
          placeholder="可说明重写范围或拒绝原因"
          data-rewrite-note
        />
        <div class="mt-2 flex flex-wrap justify-end gap-2">
          <Button
            variant="ghost"
            size="sm"
            :loading="busy"
            :disabled="busy"
            data-author-reject
            @click="submitDecision('REJECT')"
          >
            <X class="size-3.5" />
            拒绝
          </Button>
          <Button
            variant="default"
            size="sm"
            :loading="busy"
            :disabled="busy"
            data-author-approve
            @click="submitDecision('APPROVE')"
          >
            <Check class="size-3.5" />
            同意重写
          </Button>
        </div>
      </template>
    </article>

    <!-- 规划变更提案 -->
    <article
      v-if="proposal"
      class="rounded-md border border-cinnabar-line/70 bg-paper-surface p-3.5 shadow-card"
      aria-label="规划变更提案决策卡"
      :aria-busy="busy ? 'true' : undefined"
      data-pending-proposal
    >
      <header class="flex flex-wrap items-center gap-2">
        <Badge>规划变更提案</Badge>
        <span class="text-caption text-ink-tertiary">
          提案 {{ proposal.proposalId.slice(0, 8) }} · 版本 {{ proposal.version }}
          · 基于规划 v{{ proposal.basePlanVersion }}
        </span>
      </header>
      <p class="mt-2 text-sm leading-6 text-ink">理由：{{ proposal.reason }}</p>
      <pre
        v-if="proposal.diff"
        class="mt-2 max-h-56 overflow-auto whitespace-pre-wrap rounded bg-paper px-3 py-2 text-caption leading-5 text-ink-secondary"
        data-proposal-diff
      >{{ pretty(proposal.diff) }}</pre>
      <p v-if="proposal.impact" class="mt-1 text-caption text-ink-secondary">影响：{{ proposal.impact }}</p>

      <div
        v-if="!proposalPending"
        class="mt-3 rounded-md border border-mist-line bg-paper px-3 py-2 text-xs leading-5"
        data-proposal-receipt
      >
        <p class="font-semibold text-ink">{{ proposalReceiptTitle }}</p>
        <p v-if="proposal.resolutionNote" class="mt-1 whitespace-pre-wrap text-ink-secondary">
          备注：{{ proposal.resolutionNote }}
        </p>
      </div>
      <template v-else>
        <label class="mt-3 block text-xs font-semibold text-ink" :for="`proposal-note-${proposal.proposalId}`">备注（可选）</label>
        <Textarea
          :id="`proposal-note-${proposal.proposalId}`"
          v-model="proposalNote"
          class="mt-1"
          :rows="2"
          :disabled="busy"
          placeholder="说明接受或拒绝的理由"
          data-proposal-note
        />
        <div class="mt-2 flex flex-wrap justify-end gap-2">
          <Button
            variant="ghost"
            size="sm"
            :loading="busy"
            :disabled="busy"
            data-proposal-reject
            @click="submitProposal(false)"
          >
            拒绝（保持原规划）
          </Button>
          <Button
            variant="outline"
            size="sm"
            :loading="busy"
            :disabled="busy"
            data-proposal-accept
            @click="submitProposal(true)"
          >
            接受（派生确认版与后继任务）
          </Button>
        </div>
      </template>
    </article>
  </div>
</template>

