<script setup lang="ts">
/**
 * 整书意图表单（M12 空态）：一次输入，确认后锁定。
 * 支持从工作台带入预填（书名简介/章数/总字数/每章字数/视角/文风），用户已输入的内容不被覆盖。
 */
import { computed, reactive, watch } from 'vue'
import { BookOpen, Lock } from 'lucide-vue-next'
import { Button, Input, Textarea } from '@/components/ui'
import type { BookPlanIntent } from '@/api/wholeBook'
import type { WholeBookIntentPrefill } from '@/utils/wholeBookPrefill'
import { estimateWholeBookWords } from '@/utils/wholeBookWords'

const props = withDefaults(defineProps<{
  bookDesc?: string
  prefill?: WholeBookIntentPrefill | null
  submitting?: boolean
  /** 完整意图底稿（新建版本弹窗）：所有字段按此初始化，作者仍可修改 */
  initialIntent?: BookPlanIntent | null
  submitLabel?: string
}>(), { submitLabel: '生成整书规划' })

const emit = defineEmits<{
  generate: [intent: BookPlanIntent]
  'update:intent': [intent: BookPlanIntent]
}>()

/** Input 仅支持文本：数字字段按字符串收集，校验与提交时转换 */
const DEFAULTS = {
  synopsis: '',
  chapterCount: '12',
  targetTotalWords: '30000',
  targetChapterWords: '2500',
  pov: '第三人称',
  style: '',
  mainCharacters: '',
  lockedConstraints: '',
  volumeChapterCounts: '',
}

const intentForm = reactive({ ...DEFAULTS })

/**
 * 带入值预填：只填空字段或仍停留在默认值的字段，作者已输入内容时不覆盖。
 * 本面板与作品信息并行加载——bookDesc 通常延迟到达，改为跟随补齐。
 */
function applyPrefill(prefill?: WholeBookIntentPrefill | null) {
  if (!prefill) return
  if (!intentForm.synopsis.trim() && prefill.synopsis?.trim()) intentForm.synopsis = prefill.synopsis.trim()
  if (prefill.chapterCount?.trim() && intentForm.chapterCount === DEFAULTS.chapterCount) {
    intentForm.chapterCount = prefill.chapterCount.trim()
  }
  if (prefill.targetTotalWords?.trim() && intentForm.targetTotalWords === DEFAULTS.targetTotalWords) {
    intentForm.targetTotalWords = prefill.targetTotalWords.trim()
  }
  if (prefill.targetChapterWords?.trim() && intentForm.targetChapterWords === DEFAULTS.targetChapterWords) {
    intentForm.targetChapterWords = prefill.targetChapterWords.trim()
  }
  if (!intentForm.pov.trim() || intentForm.pov === DEFAULTS.pov) {
    if (prefill.pov?.trim()) intentForm.pov = prefill.pov.trim()
  }
  if (!intentForm.style.trim() && prefill.style?.trim()) intentForm.style = prefill.style.trim()
}

watch(
  () => props.bookDesc,
  (desc) => {
    const fromBook = (desc ?? '').trim()
    if (fromBook && !intentForm.synopsis.trim()) intentForm.synopsis = fromBook
  },
  { immediate: true },
)

watch(
  () => props.prefill,
  (prefill) => applyPrefill(prefill),
  { immediate: true, deep: true },
)

/**
 * 完整意图底稿（新建版本弹窗）：所有字段按底稿初始化，包括分卷章数/人物/约束。
 * 声明在 prefill 之后，确保底稿优先；弹窗每次打开重新挂载，不与作者输入冲突。
 */
function applyInitialIntent(input?: BookPlanIntent | null) {
  if (!input) return
  intentForm.synopsis = input.synopsis ?? ''
  intentForm.chapterCount = String(input.chapterCount ?? DEFAULTS.chapterCount)
  intentForm.targetTotalWords = String(input.targetTotalWords ?? DEFAULTS.targetTotalWords)
  intentForm.targetChapterWords = input.targetChapterWords != null ? String(input.targetChapterWords) : ''
  intentForm.pov = input.pov ?? ''
  intentForm.style = input.style ?? ''
  intentForm.mainCharacters = (input.mainCharacters ?? []).join('\n')
  intentForm.lockedConstraints = (input.lockedConstraints ?? []).join('\n')
  intentForm.volumeChapterCounts = (input.volumeChapterCounts ?? []).join(',')
}

watch(
  () => props.initialIntent,
  (value) => applyInitialIntent(value),
  { immediate: true },
)

const isPositiveInt = (value: unknown) => Number.isInteger(Number(value)) && Number(value) > 0

/** "6,6" → [6,6]；空串 = 不分卷（单卷） */
function parseVolumeCounts(text: string): number[] | null {
  const parts = text.split(/[,;\s]+/).map((part) => part.trim()).filter(Boolean)
  if (parts.length === 0) return null
  return parts.map(Number)
}

const volumeCounts = computed(() => parseVolumeCounts(intentForm.volumeChapterCounts))

/** 分卷章数：每卷 1–30，合计等于章数（服务端同样校验） */
const volumesValid = computed(() => {
  const counts = volumeCounts.value
  if (!counts) return true
  const total = counts.reduce((sum, n) => sum + n, 0)
  return counts.every((n) => Number.isInteger(n) && n >= 1 && n <= 30)
    && total === (Number(intentForm.chapterCount) || 0)
})

const intentValid = computed(
  () => intentForm.synopsis.trim().length > 0 && isPositiveInt(intentForm.chapterCount)
    && isPositiveInt(intentForm.targetTotalWords) && volumesValid.value,
)

/** T18 字数联动：预估 = 章数×每章字数，与总字数不一致时可一键对齐 */
const wordEstimate = computed(() => estimateWholeBookWords(
  intentForm.chapterCount,
  intentForm.targetChapterWords,
  intentForm.targetTotalWords,
))

function alignTotalWords() {
  if (wordEstimate.value) intentForm.targetTotalWords = wordEstimate.value.alignedTotal
}

function lines(text: string): string[] {
  return text
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
}

function toIntent(): BookPlanIntent {
  return {
    synopsis: intentForm.synopsis.trim(),
    targetTotalWords: Number(intentForm.targetTotalWords),
    chapterCount: Number(intentForm.chapterCount),
    targetChapterWords: isPositiveInt(intentForm.targetChapterWords) ? Number(intentForm.targetChapterWords) : null,
    pov: intentForm.pov.trim() || null,
    style: intentForm.style.trim() || null,
    mainCharacters: lines(intentForm.mainCharacters),
    lockedConstraints: lines(intentForm.lockedConstraints),
    volumeChapterCounts: volumeCounts.value,
  }
}

watch(
  intentForm,
  () => emit('update:intent', toIntent()),
  { immediate: true, deep: true },
)

function handleGenerate() {
  emit('generate', toIntent())
}
</script>

<template>
  <section aria-label="整书意图">
    <p class="text-sm leading-6 text-ink-secondary">
      描述整书故事与目标，AI 将生成
      <strong class="text-ink">{{ intentForm.chapterCount }}</strong> 章的章节卡规划；确认后即可按规划连续生成。
    </p>
    <div class="mt-3 space-y-3">
      <label class="block">
        <span class="mb-1 block text-xs font-medium text-ink-secondary">故事简介（必填）</span>
        <Textarea
          v-model="intentForm.synopsis"
          :rows="3"
          :placeholder="bookDesc ? '已带入作品简介，可按需改写' : '例：雨夜小城的旧邮差，替人保管了二十年前的最后一封信……'"
          data-intent-synopsis
        />
      </label>
      <div class="grid grid-cols-3 gap-2">
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink-secondary">章数</span>
          <Input v-model="intentForm.chapterCount" inputmode="numeric" placeholder="12" data-intent-chapter-count />
        </label>
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink-secondary">总字数</span>
          <Input v-model="intentForm.targetTotalWords" inputmode="numeric" placeholder="30000" data-intent-total-words />
        </label>
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink-secondary">每章字数</span>
          <Input v-model="intentForm.targetChapterWords" inputmode="numeric" placeholder="2500" data-intent-chapter-words />
        </label>
      </div>
      <p v-if="wordEstimate" class="text-caption leading-4" :class="wordEstimate.mismatch ? 'text-cinnabar' : 'text-ink-tertiary'" data-intent-word-estimate>
        预计约 {{ wordEstimate.estimate.toLocaleString() }} 字
        <template v-if="wordEstimate.mismatch">
          ，与总字数目标不一致
          <button
            type="button"
            class="ml-1 underline underline-offset-2 transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            data-intent-align-words
            @click="alignTotalWords"
          >按预估对齐总字数</button>
        </template>
      </p>
      <label class="block">
        <span class="mb-1 block text-xs font-medium text-ink-secondary">分卷章数（逗号分隔，可空 = 单卷）</span>
        <Input v-model="intentForm.volumeChapterCounts" placeholder="例：6,6（每卷 1–30，合计等于章数）" data-intent-volumes />
        <span v-if="!volumesValid" class="mt-1 block text-caption text-cinnabar">各卷章数须为 1–30 且合计等于章数</span>
      </label>
      <div class="grid grid-cols-2 gap-2">
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink-secondary">叙事视角</span>
          <Input v-model="intentForm.pov" placeholder="第三人称" data-intent-pov />
        </label>
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink-secondary">文风</span>
          <Input v-model="intentForm.style" placeholder="简洁、克制" data-intent-style />
        </label>
      </div>
      <label class="block">
        <span class="mb-1 block text-xs font-medium text-ink-secondary">主要人物（每行一个）</span>
        <Textarea v-model="intentForm.mainCharacters" :rows="2" data-intent-characters />
      </label>
      <label class="block">
        <span class="mb-1 flex items-center gap-1 text-xs font-medium text-ink-secondary">
          <Lock class="size-3" />锁定约束（每行一条，确认后不可修改）
        </span>
        <Textarea
          v-model="intentForm.lockedConstraints"
          :rows="2"
          placeholder="例：寄信人身份第 8 章方可揭晓"
          data-intent-constraints
        />
      </label>
    </div>
    <Button
      class="mt-4 w-full"
      variant="default"
      :disabled="!intentValid"
      :loading="submitting"
      data-generate-plan
      @click="handleGenerate"
    >
      <BookOpen class="size-4" />
      {{ submitLabel }}
    </Button>
  </section>
</template>
