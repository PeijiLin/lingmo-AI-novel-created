<script setup lang="ts">
/**
 * 对话时间线：合并渲染消息 / 决策卡 / 已决回执；自动滚到底部（仅当接近底部）。
 * 仅作为视觉容器与事件转发，数据由 DialoguePanel 聚合。
 */
import { computed, nextTick, ref, watch } from 'vue'
import { Skeleton } from '@/components/ui'
import DecisionCard from './DecisionCard.vue'
import type { DialogueItem } from '@/api/wholeBook'
import type {
  DecisionSubmitPayload,
  ProposalResolvePayload,
} from '@/composables/dialogueTypes'

const props = withDefaults(
  defineProps<{
    items?: DialogueItem[]
    loading?: boolean
    busy?: boolean
  }>(),
  { items: () => [], loading: false, busy: false },
)

const emit = defineEmits<{
  submit: [payload: DecisionSubmitPayload]
  resolve: [payload: ProposalResolvePayload]
}>()

const scrollEl = ref<HTMLElement | null>(null)
const itemCount = computed(() => props.items.length)

watch(itemCount, async () => {
  await nextTick()
  const el = scrollEl.value
  if (!el) return
  const distanceToBottom = el.scrollHeight - el.scrollTop - el.clientHeight
  if (distanceToBottom < 140 && typeof el.scrollTo === 'function') {
    el.scrollTo({ top: el.scrollHeight, behavior: 'smooth' })
  }
})

function senderLabel(sender?: string | null): string {
  if (sender === 'AUTHOR') return '作者'
  if (sender === 'DIRECTOR') return '导演'
  return sender || '系统'
}

function formatTime(iso?: string | null): string {
  if (!iso) return ''
  const time = iso.includes('T') ? iso.slice(11, 16) : ''
  const date = iso.slice(0, 10)
  return time ? `${date.slice(5)} ${time}` : date
}
</script>

<template>
  <div
    ref="scrollEl"
    class="min-h-0 flex-1 overflow-y-auto px-3 py-3"
    aria-live="polite"
    aria-label="对话时间线"
    data-dialogue-timeline
  >
    <!-- 首次加载骨架，不闪空态 -->
    <div v-if="loading && !items.length" class="space-y-3" data-dialogue-skeleton>
      <div class="flex gap-2">
        <Skeleton class="size-6 shrink-0 rounded-full" />
        <div class="flex-1 space-y-1.5">
          <Skeleton class="h-3 w-16" />
          <Skeleton class="h-12 w-4/5" />
        </div>
      </div>
      <Skeleton class="h-24 w-full" />
      <Skeleton class="h-16 w-3/5" />
    </div>

    <!-- 空态引导 -->
    <div v-else-if="!items.length" class="px-2 py-10 text-center" data-dialogue-empty>
      <p class="text-body-sm font-medium text-ink-secondary">暂无对话与决策卡</p>
      <p class="mt-1 text-caption leading-relaxed text-ink-tertiary">
        导演需要你决定时，这里会出现决策卡；你的选择与补充会进入下一回合。
      </p>
    </div>

    <ol v-else class="space-y-3">
      <li v-for="item in items" :key="`${item.kind}-${item.id}`" :data-dialogue-item="item.kind">
        <!-- 消息气泡 -->
        <template v-if="item.kind === 'MESSAGE'">
          <div
            class="flex gap-2"
            :class="item.sender === 'AUTHOR' ? 'flex-row-reverse' : ''"
            data-dialogue-message
            :data-sender="item.sender ?? ''"
          >
            <span
              class="mt-0.5 flex size-6 shrink-0 items-center justify-center rounded-full text-caption font-semibold"
              :class="
                item.sender === 'AUTHOR'
                  ? 'bg-ink-indigo/10 text-ink-indigo'
                  : 'bg-cinnabar-wash text-cinnabar'
              "
              aria-hidden="true"
            >
              {{ senderLabel(item.sender).slice(0, 1) }}
            </span>
            <div class="min-w-0 max-w-[85%]" :class="item.sender === 'AUTHOR' ? 'text-right' : ''">
              <div class="text-caption text-ink-tertiary">
                {{ senderLabel(item.sender) }} · {{ formatTime(item.createdAt) }}
              </div>
              <p
                class="mt-0.5 inline-block whitespace-pre-wrap rounded-md px-3 py-2 text-left text-sm leading-6"
                :class="
                  item.sender === 'AUTHOR'
                    ? 'bg-ink-indigo/10 text-ink'
                    : 'border border-mist-line bg-paper text-ink'
                "
              >{{ item.content }}</p>
            </div>
          </div>
        </template>

        <!-- 作者决策卡 / 已决回执 -->
        <DecisionCard
          v-else-if="item.kind === 'AUTHOR_REQUEST' && item.request"
          :request="item.request"
          :busy="busy && item.request.status === 'PENDING'"
          @submit="emit('submit', $event)"
        />

        <!-- 规划变更提案 / 已裁定回执 -->
        <DecisionCard
          v-else-if="item.kind === 'PLAN_PROPOSAL' && item.proposal"
          :proposal="item.proposal"
          :busy="busy && item.proposal.status === 'PENDING'"
          @resolve="emit('resolve', $event)"
        />
      </li>
    </ol>
  </div>
</template>

