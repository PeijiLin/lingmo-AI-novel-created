<script setup lang="ts">
/**
 * 待处理卡点（作者问询 / 重写授权 / 规划变更提案）：
 * 导演工作区与整书任务面板共用，数据由调用方从 useBookDirector / 运行详情传入，
 * 提交时携带期望版本，冲突/失败由调用方提示并返回 false（保留输入）。
 */
import { ref, watch } from 'vue'
import { Check, X } from 'lucide-vue-next'
import { Badge, Button, Textarea } from '@/components/ui'
import type { AuthorRequest, PlanProposal } from '@/api/wholeBook'

const props = withDefaults(
  defineProps<{
    request?: AuthorRequest | null
    proposal?: PlanProposal | null
    busy?: boolean
    /** 提交答复/裁定；返回 false 表示失败（保留输入） */
    answer?: (text: string) => Promise<boolean | void> | boolean | void
    decision?: (replyType: 'APPROVE' | 'REJECT') => Promise<boolean | void> | boolean | void
    resolveProposal?: (accept: boolean) => Promise<boolean | void> | boolean | void
  }>(),
  { request: null, proposal: null, busy: false },
)

const answerText = ref('')

watch(
  () => props.request?.requestId,
  () => {
    answerText.value = ''
  },
)

async function submitAnswer() {
  if (!props.request || !answerText.value.trim() || !props.answer) return
  try {
    const result = await props.answer(answerText.value)
    if (result !== false) answerText.value = ''
  } catch {
    /* 调用方已提示错误，保留输入 */
  }
}

async function submitDecision(replyType: 'APPROVE' | 'REJECT') {
  if (!props.decision) return
  try {
    await props.decision(replyType)
  } catch {
    /* 调用方已提示错误 */
  }
}

async function submitProposal(accept: boolean) {
  if (!props.resolveProposal) return
  try {
    await props.resolveProposal(accept)
  } catch {
    /* 调用方已提示错误 */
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
  <div class="space-y-4">
    <!-- 待处理：作者卡点 -->
    <article
      v-if="request"
      class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3"
      aria-label="待处理作者卡点"
      data-pending-request
    >
      <div class="flex flex-wrap items-center gap-2">
        <Badge>{{ request.requestType === 'REWRITE_AUTHORIZATION' ? '重写授权' : '作者问询' }}</Badge>
        <span class="text-caption text-ink-tertiary">
          请求 {{ request.requestId.slice(0, 8) }} · 版本 {{ request.version }}
          <template v-if="request.candidateId"> · 候选 {{ request.candidateId }}</template>
        </span>
      </div>
      <p class="mt-2 text-sm leading-6 text-ink">{{ request.question }}</p>
      <template v-if="request.requestType === 'QUESTION'">
        <label class="mt-3 block text-xs font-semibold text-ink" :for="`answer-${request.requestId}`">答复</label>
        <Textarea
          :id="`answer-${request.requestId}`"
          v-model="answerText"
          class="mt-1"
          :rows="3"
          placeholder="补充信息或决定，交给导演下一回合"
          data-author-answer
        />
        <div class="mt-2 flex justify-end">
          <Button
            variant="default"
            size="sm"
            :loading="busy"
            :disabled="!answerText.trim()"
            data-author-answer-submit
            @click="submitAnswer"
          >
            提交答复
          </Button>
        </div>
      </template>
      <div v-else class="mt-3 flex flex-wrap justify-end gap-2">
        <Button variant="ghost" size="sm" :loading="busy" data-author-reject @click="submitDecision('REJECT')">
          <X class="size-3.5" />
          拒绝
        </Button>
        <Button variant="default" size="sm" :loading="busy" data-author-approve @click="submitDecision('APPROVE')">
          <Check class="size-3.5" />
          同意重写
        </Button>
      </div>
    </article>

    <!-- 待处理：规划变更提案 -->
    <article
      v-if="proposal"
      class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3"
      aria-label="待处理规划提案"
      data-pending-proposal
    >
      <div class="flex flex-wrap items-center gap-2">
        <Badge>规划变更提案</Badge>
        <span class="text-caption text-ink-tertiary">
          提案 {{ proposal.proposalId.slice(0, 8) }} · 版本 {{ proposal.version }}
          · 基于规划 v{{ proposal.basePlanVersion }}
        </span>
      </div>
      <p class="mt-2 text-sm leading-6 text-ink">理由：{{ proposal.reason }}</p>
      <pre
        v-if="proposal.diff"
        class="mt-2 max-h-56 overflow-auto whitespace-pre-wrap rounded bg-paper px-3 py-2 text-caption leading-5 text-ink-secondary"
        data-proposal-diff
      >{{ pretty(proposal.diff) }}</pre>
      <p v-if="proposal.impact" class="mt-1 text-caption text-ink-secondary">影响：{{ proposal.impact }}</p>
      <div class="mt-3 flex flex-wrap justify-end gap-2">
        <Button variant="ghost" size="sm" :loading="busy" data-proposal-reject @click="submitProposal(false)">
          拒绝（保持原规划）
        </Button>
        <Button variant="outline" size="sm" :loading="busy" data-proposal-accept @click="submitProposal(true)">
          接受（派生确认版与后继任务）
        </Button>
      </div>
    </article>
  </div>
</template>
