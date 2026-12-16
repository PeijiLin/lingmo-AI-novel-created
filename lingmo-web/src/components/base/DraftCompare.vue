<script setup lang="ts">
/** PRECISE 双稿对照：并排甲乙稿，墨条深浅表示 token 密度，点「用此稿」盖章采纳。 */
import { computed, ref } from 'vue'
import { Badge, Button } from '@/components/ui'

interface DraftView {
  variant?: number
  text?: string
  tokens?: number
  rejected?: boolean
}

const props = withDefaults(
  defineProps<{ drafts?: DraftView[]; winner?: string | null }>(),
  { drafts: () => [], winner: null },
)
const emit = defineEmits<{ adopt: [text: string] }>()

const chosen = ref<number | null>(null)
const maxTokens = computed(() => Math.max(1, ...props.drafts.map((d) => d.tokens ?? 0)))
const labelOf = (i: number) => (i === 0 ? '甲稿' : i === 1 ? '乙稿' : `第 ${i + 1} 稿`)
const winnerOf = (draft: DraftView, i: number) =>
  props.winner === (i === 0 ? 'A' : i === 1 ? 'B' : String(i + 1)) ||
  (props.winner == null && draft.rejected === false && i === 0 && props.drafts.length === 1)
const densityOf = (draft: DraftView) => `${Math.round(((draft.tokens ?? 0) / maxTokens.value) * 100)}%`
const previewOf = (draft: DraftView) => {
  const text = draft.text ?? ''
  return text.length > 120 ? `${text.slice(0, 120)}…` : text
}

function adopt(draft: DraftView, i: number) {
  if (!draft.text) return
  chosen.value = i
  emit('adopt', draft.text)
}
</script>

<template>
  <div data-draft-compare class="rounded-md border border-mist-line bg-paper-surface px-3 py-2.5">
    <div class="flex items-baseline gap-2">
      <h4 class="font-book text-xs font-semibold text-ink">双稿对照</h4>
      <span class="text-caption text-ink-tertiary">墨色深浅 = token 密度</span>
      <span v-if="winner" class="ml-auto text-caption text-cinnabar">{{ winner === 'A' ? '甲稿' : winner === 'B' ? '乙稿' : winner }}胜出</span>
    </div>

    <template v-if="drafts.length">
      <div class="mt-2 grid grid-cols-2 gap-2">
        <div
          v-for="(draft, i) in drafts.slice(0, 2)"
          :key="i"
          data-draft-card
          :data-winner="winnerOf(draft, i) ? 'true' : undefined"
          :data-chosen="chosen === i ? 'true' : undefined"
          class="relative flex min-h-28 flex-col rounded-sm border bg-paper px-2.5 py-2"
          :class="chosen === i ? 'border-cinnabar/60' : 'border-mist-line'"
        >
          <div class="flex items-center gap-1.5">
            <span class="font-book text-[12px] font-semibold text-ink">{{ labelOf(i) }}</span>
            <Badge v-if="winnerOf(draft, i)" variant="outline" class="border-cinnabar/40 text-caption text-cinnabar">择优</Badge>
            <span v-if="draft.rejected" class="text-caption text-ink-tertiary">未采纳</span>
          </div>
          <p class="mt-1 flex-1 whitespace-pre-wrap text-caption leading-4 text-ink-secondary">{{ previewOf(draft) || '（空稿）' }}</p>
          <span class="mt-1 block h-1 rounded-full bg-mist-line/60">
            <span
              data-ink-density
              class="block h-full rounded-full bg-ink-indigo/70"
              :style="{ width: densityOf(draft) }"
            />
          </span>
          <span class="mt-1 text-right text-caption text-ink-tertiary">{{ draft.tokens ?? 0 }} tokens</span>
          <span
            v-if="chosen === i"
            data-adopted-seal
            class="motion-seal absolute right-2 top-1.5 font-book text-sm font-bold text-cinnabar"
          >用</span>
          <Button variant="ghost" size="sm" data-adopt-draft class="mt-1 w-full text-caption" @click="adopt(draft, i)">
            用此稿
          </Button>
        </div>
      </div>
    </template>
    <p v-else class="mt-2 text-caption text-ink-tertiary">等待双稿落定后在此并排对照。</p>
  </div>
</template>
