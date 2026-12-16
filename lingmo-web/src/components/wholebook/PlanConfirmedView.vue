<script setup lang="ts">
/**
 * 整书规划确认版（只读）：续写提示 + 分卷/章节卡 + 扩展/派生入口 + 整书任务面板。
 */
import { computed } from 'vue'
import { Plus, RefreshCw } from 'lucide-vue-next'
import { Badge, Button } from '@/components/ui'
import WholeBookRunPanel from '@/components/base/WholeBookRunPanel.vue'
import type { BookPlanVo, BookVolumeSummary } from '@/api/wholeBook'

const props = defineProps<{
  bookId: number
  confirmedPlan: BookPlanVo
  submitting?: boolean
  extending?: boolean
  refining?: boolean
}>()

const emit = defineEmits<{
  'extend-plan': []
  derive: [planId: number]
  'refine-volume': [volumeKey?: string | null]
  adopted: [ordinals: number[]]
  error: [err: unknown]
}>()

const nextOrdinal = computed(() => props.confirmedPlan.continuation?.startOrdinal ?? 1)

/** 当前卷 = 包含下一待写章序的卷（服务端同样校验） */
function isCurrentVolume(volume: BookVolumeSummary): boolean {
  return volume.startOrdinal != null && volume.endOrdinal != null
    && nextOrdinal.value >= volume.startOrdinal && nextOrdinal.value <= volume.endOrdinal
}

function handleRefineVolume(volumeKey?: string | null) {
  emit('refine-volume', volumeKey)
}

const continuationHint = computed(() => {
  const baseline = props.confirmedPlan.continuation
  if (!baseline) return ''
  const parts: string[] = []
  parts.push(`将从第 ${baseline.startOrdinal} 章开始续写`)
  if (baseline.prefix.length > 0) {
    parts.push(`已采用正文前缀 ${baseline.prefix.length} 章`)
  }
  if (baseline.placeholders.length > 0) {
    parts.push(`绑定空占位章 ${baseline.placeholders.length} 个（采用时保留原章）`)
  }
  return parts.join('；')
})
</script>

<template>
  <div data-plan-confirmed>
    <header class="flex items-center gap-2">
      <Badge>已确认 · 第 {{ confirmedPlan.revision }} 版</Badge>
      <span v-if="continuationHint" class="text-xs text-ink-secondary">{{ continuationHint }}</span>
    </header>
    <p v-if="confirmedPlan.content?.mainPlot" class="mt-3 text-sm leading-6 text-ink">{{ confirmedPlan.content.mainPlot }}</p>
    <ol v-if="confirmedPlan.content?.volumes?.length" class="mt-3 flex flex-wrap gap-1.5" aria-label="确认分卷" data-confirmed-volumes>
      <li
        v-for="volume in confirmedPlan.content.volumes"
        :key="volume.volumeKey ?? String(volume.volumeNo ?? volume.startOrdinal)"
        class="rounded border border-mist-line bg-paper px-2.5 py-1 text-xs text-ink-secondary"
      >
        <span class="font-book font-semibold text-cinnabar">第 {{ volume.volumeNo }} 卷</span>
        · 第 {{ volume.startOrdinal }}–{{ volume.endOrdinal }} 章
        <button
          v-if="isCurrentVolume(volume)"
          type="button"
          class="ml-1 text-cinnabar underline-offset-2 hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :disabled="refining"
          data-refine-volume
          @click="handleRefineVolume(volume.volumeKey)"
        >
          细化
        </button>
      </li>
    </ol>
    <ol class="mt-3 space-y-1.5" aria-label="确认章节卡">
      <li
        v-for="(card, index) in confirmedPlan.content?.chapters ?? []"
        :key="card.chapterKey ?? `confirmed-${index}`"
        class="rounded border border-mist-line bg-paper px-3 py-1.5 text-sm leading-6 text-ink"
        :data-confirmed-card="index"
      >
        <span class="font-book font-semibold text-cinnabar">第 {{ index + 1 }} 章 · {{ card.title }}</span>
        <span class="ml-2 text-xs text-ink-secondary">{{ card.objective }}（{{ card.targetWords }} 字）</span>
      </li>
    </ol>
    <p class="mt-4 text-xs leading-5 text-ink-secondary">
      规划确认版不可直接修改；如需调整剧情结构，可从本版派生新规划（原确认版保留）。
      确认后即可在下方启动整书任务。
    </p>
    <Button class="mt-2 w-full" variant="default" :loading="extending" data-extend-plan @click="emit('extend-plan')">
      <Plus class="size-4" />
      扩展规划（往后新增章数）
    </Button>
    <Button class="mt-2 w-full" variant="outline" :loading="submitting" data-derive-plan @click="emit('derive', confirmedPlan.id)">
      <RefreshCw class="size-4" />
      重新生成这一段
    </Button>

    <!-- M13：整书任务（创建 / 进度 / 审阅 / 批量采用） -->
    <div class="mt-6 border-t border-mist-line pt-4">
      <WholeBookRunPanel
        :book-id="bookId"
        :confirmed-plan-id="confirmedPlan.id"
        :confirmed-plan-version="confirmedPlan.version"
        @adopted="(ordinals) => emit('adopted', ordinals)"
        @error="(err) => emit('error', err)"
        @extend-plan="emit('extend-plan')"
      />
    </div>
  </div>
</template>
