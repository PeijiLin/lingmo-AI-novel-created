<script setup lang="ts">
/**
 * 整书意图表单（M12 空态两栏引导向导 / 弹窗 compact 单栏模式）：
 * 一次输入，确认后锁定。支持从工作台带入预填（书名简介/章数/总字数/每章字数/视角/文风），
 * 用户已输入的内容不被覆盖；非 compact 模式右侧提供实时规划结构预览与设定集前置联动入口。
 */
import { computed, reactive, watch } from 'vue'
import {
  AlertTriangle,
  BookOpen,
  CheckCircle2,
  Layers,
  Library,
  Lock,
} from 'lucide-vue-next'
import { Button, Input, Textarea } from '@/components/ui'
import type { BookPlanIntent } from '@/api/wholeBook'
import type { WholeBookIntentPrefill } from '@/utils/wholeBookPrefill'
import { estimateWholeBookWords } from '@/utils/wholeBookWords'

type PresetKey = 'short' | 'medium' | 'long'

interface ScalePreset {
  key: PresetKey
  label: string
  meta: string
  chapterCount: string
  targetTotalWords: string
  targetChapterWords: string
  volumeChapterCounts: string
}

interface VolumePreviewBar {
  key: string
  label: string
  chapters: number
  percent: number
  words: number | null
}

const SCALE_PRESETS: readonly ScalePreset[] = [
  {
    key: 'short',
    label: '短篇',
    meta: '6 章 · 1.2 万字 · 单卷',
    chapterCount: '6',
    targetTotalWords: '12000',
    targetChapterWords: '2000',
    volumeChapterCounts: '',
  },
  {
    key: 'medium',
    label: '中篇',
    meta: '12 章 · 3 万字 · 2 卷',
    chapterCount: '12',
    targetTotalWords: '30000',
    targetChapterWords: '2500',
    volumeChapterCounts: '6,6',
  },
  {
    key: 'long',
    label: '长篇',
    meta: '24 章 · 6 万字 · 2 卷',
    chapterCount: '24',
    targetTotalWords: '60000',
    targetChapterWords: '2500',
    volumeChapterCounts: '12,12',
  },
]

const props = withDefaults(defineProps<{
  bookDesc?: string
  prefill?: WholeBookIntentPrefill | null
  submitting?: boolean
  /** 完整意图底稿（新建版本弹窗）：所有字段按此初始化，作者仍可修改 */
  initialIntent?: BookPlanIntent | null
  submitLabel?: string
  /** 紧凑单栏模式（弹窗内使用）：隐藏右侧预览栏与设定集联动卡 */
  compact?: boolean
}>(), {
  submitLabel: '生成整书规划',
  compact: false,
})

const emit = defineEmits<{
  generate: [intent: BookPlanIntent]
  'update:intent': [intent: BookPlanIntent]
  'open-bible': []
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

function normalizeVolumeText(text: string): string {
  return text
    .split(/[,;\s]+/)
    .map((part) => part.trim())
    .filter(Boolean)
    .join(',')
}

const activePresetKey = computed<PresetKey | null>(() => {
  const chapterCount = intentForm.chapterCount.trim()
  const totalWords = intentForm.targetTotalWords.trim()
  const chapterWords = intentForm.targetChapterWords.trim()
  const normalizedVolumes = normalizeVolumeText(intentForm.volumeChapterCounts)
  const matched = SCALE_PRESETS.find((preset) =>
    preset.chapterCount === chapterCount
    && preset.targetTotalWords === totalWords
    && preset.targetChapterWords === chapterWords
    && preset.volumeChapterCounts === normalizedVolumes,
  )
  return matched?.key ?? null
})

function applyPreset(key: PresetKey) {
  const preset = SCALE_PRESETS.find((item) => item.key === key)
  if (!preset) return
  intentForm.chapterCount = preset.chapterCount
  intentForm.targetTotalWords = preset.targetTotalWords
  intentForm.targetChapterWords = preset.targetChapterWords
  intentForm.volumeChapterCounts = preset.volumeChapterCounts
}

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

const parsedChapterCount = computed(() =>
  isPositiveInt(intentForm.chapterCount) ? Number(intentForm.chapterCount) : 0,
)

const parsedTotalWords = computed(() =>
  isPositiveInt(intentForm.targetTotalWords) ? Number(intentForm.targetTotalWords) : 0,
)

const parsedPerChapterWords = computed(() =>
  isPositiveInt(intentForm.targetChapterWords) ? Number(intentForm.targetChapterWords) : null,
)

const previewVolumeCount = computed(() => {
  const counts = volumeCounts.value
  if (!counts) return parsedChapterCount.value > 0 ? 1 : 0
  return counts.length
})

const previewVolumeInvalid = computed(() => volumeCounts.value != null && !volumesValid.value)

const previewVolumeSum = computed(() => {
  const counts = volumeCounts.value
  if (!counts || counts.some((n) => !Number.isInteger(n) || n <= 0)) return null
  return counts.reduce((sum, n) => sum + n, 0)
})

const volumeBreakdown = computed<VolumePreviewBar[]>(() => {
  const counts = volumeCounts.value
  const perChapter = parsedPerChapterWords.value
  if (!counts) {
    if (parsedChapterCount.value <= 0) return []
    return [{
      key: 'single',
      label: '全书单卷',
      chapters: parsedChapterCount.value,
      percent: 100,
      words: perChapter ? parsedChapterCount.value * perChapter : null,
    }]
  }
  if (counts.some((n) => !Number.isInteger(n) || n <= 0)) return []
  const sum = counts.reduce((acc, n) => acc + n, 0)
  // 分卷合计大于章数时按两者较大值缩放，防止预览条溢出容器
  const denom = Math.max(parsedChapterCount.value, sum, 1)
  return counts.map((chapters, index) => ({
    key: `vol-${index + 1}`,
    label: `第 ${index + 1} 卷`,
    chapters,
    percent: Math.min(100, Math.round((chapters / denom) * 100)),
    words: perChapter ? chapters * perChapter : null,
  }))
})

const characterCount = computed(() => lines(intentForm.mainCharacters).length)
const constraintCount = computed(() => lines(intentForm.lockedConstraints).length)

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
  <section
    aria-label="整书意图"
    :class="compact ? '' : 'mx-auto grid max-w-5xl grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]'"
  >
    <div :class="compact ? '' : 'rounded-lg border border-mist-line bg-paper-surface p-5 shadow-card'">
      <p class="text-sm leading-6 text-ink-secondary">
        描述整书故事与目标，AI 将生成
        <strong class="font-semibold text-ink tabular-nums">{{ intentForm.chapterCount }}</strong>
        章的章节卡规划；确认后即可按规划连续生成。
      </p>

      <div class="mt-3" role="group" aria-label="规模预设">
        <span class="mb-1.5 block text-xs font-medium text-ink-secondary">规模预设</span>
        <div class="grid grid-cols-1 gap-2 sm:grid-cols-3">
          <button
            v-for="preset in SCALE_PRESETS"
            :key="preset.key"
            type="button"
            :data-intent-preset="preset.key"
            :aria-pressed="activePresetKey === preset.key"
            class="rounded-md border px-3 py-2 text-left transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            :class="activePresetKey === preset.key
              ? 'border-ink-indigo bg-ink-indigo/10'
              : 'border-mist-line bg-paper hover:border-ink-indigo/40'"
            @click="applyPreset(preset.key)"
          >
            <span
              class="block text-xs font-semibold transition-colors"
              :class="activePresetKey === preset.key ? 'text-ink-indigo' : 'text-ink'"
            >{{ preset.label }}</span>
            <span class="mt-0.5 block text-caption tabular-nums text-ink-tertiary">{{ preset.meta }}</span>
          </button>
        </div>
      </div>

      <div class="mt-4 space-y-3">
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
        <p
          v-if="wordEstimate"
          class="text-caption leading-4 tabular-nums"
          :class="wordEstimate.mismatch ? 'text-cinnabar' : 'text-ink-tertiary'"
          data-intent-word-estimate
        >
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
    </div>

    <aside v-if="!compact" aria-label="规划结构预览与设定联动" class="space-y-4 lg:sticky lg:top-4">
      <div class="rounded-lg border border-mist-line bg-paper-surface p-5 shadow-card" data-intent-preview>
        <div class="flex items-start justify-between gap-2">
          <div class="flex items-center gap-2">
            <span class="inline-flex size-7 items-center justify-center rounded-md bg-ink-indigo/10 text-ink-indigo">
              <Layers class="size-4" />
            </span>
            <div>
              <h3 class="text-sm font-semibold text-ink">实时规划结构预览</h3>
              <p class="text-caption tabular-nums text-ink-tertiary">
                {{ previewVolumeCount }} 卷 · {{ parsedChapterCount }} 章
              </p>
            </div>
          </div>
          <span
            v-if="previewVolumeInvalid"
            class="inline-flex items-center gap-1 rounded-sm bg-cinnabar-wash px-1.5 py-0.5 text-caption font-medium text-cinnabar"
          >
            分卷待调整
          </span>
          <span
            v-else-if="wordEstimate?.mismatch"
            class="inline-flex items-center gap-1 rounded-sm bg-warning-wash px-1.5 py-0.5 text-caption font-medium text-warning"
          >
            字数待对齐
          </span>
          <span
            v-else-if="parsedChapterCount > 0 && parsedTotalWords > 0"
            class="inline-flex items-center gap-1 rounded-sm bg-success-wash px-1.5 py-0.5 text-caption font-medium text-success"
          >
            结构就绪
          </span>
        </div>

        <div class="mt-4 grid grid-cols-3 gap-2">
          <div class="rounded-md border border-mist-line bg-paper px-3 py-2">
            <span class="block text-caption text-ink-tertiary">卷数</span>
            <strong class="mt-0.5 block text-sm font-semibold tabular-nums text-ink">
              {{ previewVolumeCount }}
            </strong>
          </div>
          <div class="rounded-md border border-mist-line bg-paper px-3 py-2">
            <span class="block text-caption text-ink-tertiary">章节数</span>
            <strong class="mt-0.5 block text-sm font-semibold tabular-nums text-ink">
              {{ parsedChapterCount }}
            </strong>
          </div>
          <div class="rounded-md border border-mist-line bg-paper px-3 py-2">
            <span class="block text-caption text-ink-tertiary">目标总字数</span>
            <strong class="mt-0.5 block text-sm font-semibold tabular-nums text-ink">
              {{ parsedTotalWords > 0 ? parsedTotalWords.toLocaleString() : '-' }}
            </strong>
          </div>
        </div>

        <div class="mt-4 space-y-2.5">
          <div class="flex items-center justify-between text-caption text-ink-tertiary">
            <span>分卷篇幅分布</span>
            <span class="tabular-nums">
              {{ parsedPerChapterWords ? `约 ${parsedPerChapterWords.toLocaleString()} 字/章` : '未设定每章字数' }}
            </span>
          </div>

          <div v-if="volumeBreakdown.length" class="space-y-2">
            <div v-for="bar in volumeBreakdown" :key="bar.key" data-intent-volume-bar class="space-y-1">
              <div class="flex items-center justify-between gap-2 text-xs">
                <span class="font-medium text-ink">{{ bar.label }}</span>
                <span class="tabular-nums text-ink-secondary">
                  {{ bar.chapters }} 章
                  <template v-if="bar.words != null"> · {{ bar.words.toLocaleString() }} 字</template>
                </span>
              </div>
              <div
                role="progressbar"
                :aria-label="`${bar.label}章数占比`"
                :aria-valuenow="bar.percent"
                aria-valuemin="0"
                aria-valuemax="100"
                class="h-2 w-full overflow-hidden rounded-full border border-mist-line/60 bg-paper"
              >
                <div
                  class="h-full rounded-full transition-all duration-200"
                  :class="previewVolumeInvalid ? 'bg-cinnabar' : 'bg-ink-indigo'"
                  :style="{ width: `${bar.percent}%` }"
                />
              </div>
            </div>
          </div>
          <p v-else class="rounded-md border border-mist-line bg-paper px-3 py-2 text-caption text-ink-tertiary">
            请输入有效的正整数章数与分卷分布以预览结构。
          </p>
        </div>

        <div
          v-if="previewVolumeInvalid"
          class="mt-4 flex items-start gap-2 rounded-md bg-cinnabar-wash px-3 py-2.5 text-caption leading-5 text-cinnabar"
        >
          <AlertTriangle class="mt-0.5 size-3.5 shrink-0" />
          <span class="tabular-nums">
            分卷章数须为 1–30 的整数且合计需等于章数（目标 {{ parsedChapterCount }} 章<template v-if="previewVolumeSum != null">，当前合计 {{ previewVolumeSum }} 章</template>）。
          </span>
        </div>

        <div
          v-if="wordEstimate?.mismatch"
          class="mt-3 rounded-md bg-warning-wash px-3 py-2.5 text-caption text-warning"
        >
          <div class="flex items-start gap-2 leading-5">
            <AlertTriangle class="mt-0.5 size-3.5 shrink-0" />
            <span class="tabular-nums">
              按每章字数预计约 {{ wordEstimate.estimate.toLocaleString() }} 字，与目标总字数（{{ parsedTotalWords.toLocaleString() }} 字）不一致。
            </span>
          </div>
          <div class="mt-2">
            <Button
              variant="outline"
              size="sm"
              data-intent-preview-align-words
              @click="alignTotalWords"
            >
              一键对齐总字数
            </Button>
          </div>
        </div>
        <div
          v-else-if="wordEstimate && parsedTotalWords > 0"
          class="mt-3 flex items-center gap-2 rounded-md bg-success-wash px-3 py-2 text-caption text-success"
        >
          <CheckCircle2 class="size-3.5 shrink-0" />
          <span class="tabular-nums">预计约 {{ wordEstimate.estimate.toLocaleString() }} 字，与总字数目标一致。</span>
        </div>

        <div class="mt-4 flex flex-wrap gap-x-4 gap-y-1 border-t border-mist-line pt-3 text-caption tabular-nums text-ink-tertiary">
          <span>视角：{{ intentForm.pov.trim() || '-' }}</span>
          <span>主要人物：{{ characterCount }} 位</span>
          <span>锁定约束：{{ constraintCount }} 条</span>
        </div>
      </div>

      <div class="rounded-lg border border-mist-line bg-paper-surface p-5 shadow-card">
        <div class="flex items-start gap-2.5">
          <span class="inline-flex size-7 shrink-0 items-center justify-center rounded-md bg-paper text-ink-indigo border border-mist-line">
            <Library class="size-4" />
          </span>
          <div class="min-w-0 flex-1">
            <h3 class="text-sm font-semibold text-ink">设定集前置联动</h3>
            <p class="mt-1 text-xs leading-5 text-ink-secondary">
              生成整书规划前，可先在设定集中补全角色卡、世界观规则与专有名词，减少后续章节的人物与设定漂移。
            </p>
            <div class="mt-3">
              <Button
                variant="outline"
                size="sm"
                data-intent-open-bible
                @click="emit('open-bible')"
              >
                <Library class="size-3.5" />
                打开设定集
              </Button>
            </div>
          </div>
        </div>
      </div>
    </aside>
  </section>
</template>
