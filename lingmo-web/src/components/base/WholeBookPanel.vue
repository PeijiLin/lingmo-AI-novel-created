<script setup lang="ts">
/**
 * 整书创作面板（M12 规划 + M13 任务挂载点）
 *
 * 分支渲染：空态（意图表单）→ GENERATING（轮询）→ DRAFT（章卡编辑 + 锁定约束 + 版本确认）
 * → CONFIRMED（只读确认版 + 续写提示 + 派生入口 + 整书任务面板）；FAILED 展示原因并允许重新生成。
 * 后端整书开关未开启（40400）时整体收起为不可用提示。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ArrowDown, ArrowUp, BookOpen, Check, Lock, Plus, RefreshCw, Trash2 } from 'lucide-vue-next'
import { Badge, Button, Dialog, Input, Textarea } from '@/components/ui'
import { useBookPlan } from '@/composables/useBookPlan'
import WholeBookRunPanel from './WholeBookRunPanel.vue'
import { isWholeBookUnavailable, type BookChapterCard, type BookPlanVo, type BookVolumeSummary } from '@/api/wholeBook'
import { estimateWholeBookWords } from '@/utils/wholeBookWords'

const props = defineProps<{
  bookId: number
  bookName?: string
  bookDesc?: string
}>()

const emit = defineEmits<{
  (e: 'confirmed', plan: BookPlanVo): void
  (e: 'error', err: unknown): void
  /** 任务采用完成（冒泡给创作台刷新章节树） */
  (e: 'adopted', ordinals: number[]): void
}>()

const { plan, loading, submitting, savingDraft, confirming, restore, generate, saveEdits, refineVolume, confirm, extend, extending, summaries, listLoading, loadPlans, switchPlan } =
  useBookPlan(props.bookId)

const available = ref(true)

onMounted(async () => {
  try {
    await restore()
  } catch (err) {
    if (isWholeBookUnavailable(err)) available.value = false
    else emit('error', err)
  }
})

/* ---------------- 空态：意图表单 ---------------- */

/** Input 仅支持文本：数字字段按字符串收集，校验与提交时转换 */
const intentForm = reactive({
  synopsis: '',
  chapterCount: '12',
  targetTotalWords: '30000',
  targetChapterWords: '2500',
  pov: '第三人称',
  style: '',
  mainCharacters: '',
  lockedConstraints: '',
  volumeChapterCounts: '',
})

/**
 * 意图默认值：作品简介预填。
 * 本面板与作品信息并行加载——挂载时 bookDesc 通常还没到（BookCreationView 的 getBookInfo 是异步的），
 * 只在 onMounted 取一次会让建书时填的简介丢失、作者被迫重填（回归修复）。
 * 改为跟随 bookDesc 补齐，且作者已输入内容时不覆盖。
 */
watch(
  () => props.bookDesc,
  (desc) => {
    const fromBook = (desc ?? '').trim()
    if (fromBook && !intentForm.synopsis.trim()) intentForm.synopsis = fromBook
  },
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

async function handleGenerate() {
  try {
    await generate({
      synopsis: intentForm.synopsis.trim(),
      targetTotalWords: Number(intentForm.targetTotalWords),
      chapterCount: Number(intentForm.chapterCount),
      targetChapterWords: isPositiveInt(intentForm.targetChapterWords) ? Number(intentForm.targetChapterWords) : null,
      pov: intentForm.pov.trim() || null,
      style: intentForm.style.trim() || null,
      mainCharacters: lines(intentForm.mainCharacters),
      lockedConstraints: lines(intentForm.lockedConstraints),
      volumeChapterCounts: volumeCounts.value,
    })
  } catch (err) {
    // 后端开关关闭（40400 信封）：收起表单改为未开放提示，而不是反复报操作失败
    if (isWholeBookUnavailable(err)) {
      available.value = false
      return
    }
    emit('error', err)
  }
}

/* ---------------- DRAFT：章节卡编辑 ---------------- */

const draftForm = reactive({
  mainPlot: '',
  characterArcs: '',
  endingDirection: '',
  chapters: [] as Array<Omit<BookChapterCard, 'targetWords' | 'storyTime'> & { targetWords: string; storyTime: string }>,
})

function syncDraft(source: BookPlanVo) {
  const content = source.content
  draftForm.mainPlot = content?.mainPlot ?? ''
  draftForm.characterArcs = (content?.characterArcs ?? []).join('\n')
  draftForm.endingDirection = content?.endingDirection ?? ''
  draftForm.chapters = (content?.chapters ?? []).map((card) => ({
    ...card,
    targetWords: String(card.targetWords ?? ''),
    storyTime: card.storyTime ?? '',
  }))
}

const draftPlan = computed(() => (plan.value?.status === 'DRAFT' ? plan.value : null))
const confirmedPlan = computed(() => (plan.value?.status === 'CONFIRMED' ? plan.value : null))

/* ---------------- 扩展规划（P0） ---------------- */

const extendOpen = ref(false)
const extendForm = reactive({ additionalChapters: '12', targetChapterWords: '2500' })
const planStart = computed(() => plan.value?.continuation.startOrdinal ?? 1)
const planEnd = computed(() => planStart.value + (plan.value?.intent.chapterCount ?? 0) - 1)
const extendPreview = computed(() => {
  const additional = Number(extendForm.additionalChapters) || 0
  const perChapter = Number(extendForm.targetChapterWords) || 0
  return {
    additional,
    perChapter,
    newEnd: planEnd.value + additional,
    newTotal: (plan.value?.intent.targetTotalWords ?? 0) + additional * perChapter,
    valid: Number.isInteger(additional) && additional >= 1 && additional <= 30
      && Number.isInteger(perChapter) && perChapter > 0,
  }
})

function openExtendDialog() {
  const chapterCount = plan.value?.intent.chapterCount ?? 12
  const total = plan.value?.intent.targetTotalWords ?? 30000
  extendForm.additionalChapters = '12'
  extendForm.targetChapterWords = String(plan.value?.intent.targetChapterWords
    ?? Math.max(1, Math.round(total / Math.max(1, chapterCount))))
  extendOpen.value = true
}

async function handleExtend() {
  const preview = extendPreview.value
  if (!preview.valid) {
    emit('error', new Error('扩展章数须为 1–30，每章字数须为正数'))
    return
  }
  try {
    await extend(preview.additional, preview.perChapter)
    extendOpen.value = false
  } catch (err) {
    emit('error', err)
  }
}

/* ---------------- 版本历史（P0） ---------------- */

const historyOpen = ref(false)
const planStatusLabel: Record<string, string> = {
  GENERATING: '生成中',
  DRAFT: '草稿',
  CONFIRMED: '已确认',
  FAILED: '失败',
}

async function openHistory() {
  historyOpen.value = true
  try {
    await loadPlans(20)
  } catch (err) {
    emit('error', err)
  }
}

async function selectPlan(planId: number) {
  try {
    await switchPlan(planId)
    historyOpen.value = false
  } catch (err) {
    emit('error', err)
  }
}

/** 规划进入 DRAFT 或版本变化时同步一次表单（保存返回的新版本直接呈现服务端结果） */
watch(
  draftPlan,
  (source) => {
    if (source) syncDraft(source)
  },
  { immediate: true },
)

const totalPlannedWords = computed(() =>
  draftForm.chapters.reduce((sum, card) => sum + (Number(card.targetWords) || 0), 0),
)

function moveCard(index: number, delta: -1 | 1) {
  const target = index + delta
  if (target < 0 || target >= draftForm.chapters.length) return
  const cards = draftForm.chapters
  ;[cards[index], cards[target]] = [cards[target], cards[index]]
}

function removeCard(index: number) {
  draftForm.chapters.splice(index, 1)
}

function appendCard() {
  const previous = draftForm.chapters[draftForm.chapters.length - 1]
  draftForm.chapters.push({
    // 新卡不带服务端标识：后端在编辑路径为 chapterKey=null 的卡分配新键
    chapterKey: null,
    title: `第${draftForm.chapters.length + 1}章`,
    objective: '',
    plotTurn: '',
    targetWords: previous?.targetWords ?? '2500',
    storyTime: '',
    qualityMode: null,
  })
}

const issues = computed(() => plan.value?.validationIssues ?? [])

/* ---------------- 分卷细化（L1） ---------------- */

const refining = ref(false)
const nextOrdinal = computed(() => plan.value?.continuation?.startOrdinal ?? 1)

/** 当前卷 = 包含下一待写章序的卷（服务端同样校验） */
function isCurrentVolume(volume: BookVolumeSummary): boolean {
  return volume.startOrdinal != null && volume.endOrdinal != null
    && nextOrdinal.value >= volume.startOrdinal && nextOrdinal.value <= volume.endOrdinal
}

/** L7 卷定位：滚动到该卷首章的章节卡（卡序自续写起点起） */
function jumpToVolumeCards(volume: BookVolumeSummary) {
  if (volume.startOrdinal == null) return
  const start = plan.value?.continuation?.startOrdinal ?? 1
  const index = volume.startOrdinal - start
  if (index < 0) return
  document.querySelector(`[data-chapter-card="${index}"]`)
    ?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
}

async function handleRefineVolume(volumeKey?: string | null) {
  if (!volumeKey) return
  refining.value = true
  try {
    await refineVolume(volumeKey)
  } catch (err) {
    emit('error', err)
  } finally {
    refining.value = false
  }
}

function buildContent() {
  return {
    mainPlot: draftForm.mainPlot.trim() || null,
    characterArcs: lines(draftForm.characterArcs),
    endingDirection: draftForm.endingDirection.trim() || null,
    chapters: draftForm.chapters.map((card) => ({
      chapterKey: card.chapterKey ?? null,
      title: card.title.trim(),
      objective: card.objective.trim(),
      plotTurn: card.plotTurn.trim(),
      targetWords: Number(card.targetWords) || 0,
      storyTime: card.storyTime.trim() || null,
      qualityMode: card.qualityMode === 'REFINED' || card.qualityMode === 'PRECISE' ? card.qualityMode : null,
    })),
  }
}

async function handleSaveDraft() {
  try {
    await saveEdits(buildContent())
  } catch (err) {
    emit('error', err)
  }
}

async function handleConfirm() {
  try {
    // 有未保存修改时先落库（服务端按最新草稿确认），保存失败则中断不确认
    await saveEdits(buildContent())
    const confirmed = await confirm()
    emit('confirmed', confirmed)
  } catch (err) {
    emit('error', err)
  }
}

/* ---------------- FAILED / CONFIRMED ---------------- */

/** DEF-17：生成中已用时（分钟）——stalled 时给用户明确的异常提示与重试出口 */
const generatingMinutes = computed(() => {
  if (plan.value?.status !== 'GENERATING' || !plan.value.generatingMs) return null
  return Math.max(1, Math.round(plan.value.generatingMs / 60_000))
})

async function handleRegenerate(sourcePlanId?: number | null) {
  try {
    await generate(buildIntentFromForm(), sourcePlanId ?? null)
  } catch (err) {
    if (isWholeBookUnavailable(err)) {
      available.value = false
      return
    }
    emit('error', err)
  }
}

function buildIntentFromForm() {
  // 已有规划时优先沿用本次规划的真实意图（恢复/刷新后表单未必可见），仅无规划时取表单值
  return {
    synopsis: plan.value?.intent.synopsis || intentForm.synopsis.trim() || '',
    targetTotalWords: plan.value?.intent.targetTotalWords ?? (Number(intentForm.targetTotalWords) || 0),
    chapterCount: plan.value?.intent.chapterCount ?? (Number(intentForm.chapterCount) || 0),
    targetChapterWords: plan.value?.intent.targetChapterWords ?? (Number(intentForm.targetChapterWords) || null),
    pov: plan.value?.intent.pov ?? (intentForm.pov.trim() || null),
    style: plan.value?.intent.style ?? (intentForm.style.trim() || null),
    mainCharacters: plan.value?.intent.mainCharacters || lines(intentForm.mainCharacters),
    lockedConstraints: plan.value?.intent.lockedConstraints || lines(intentForm.lockedConstraints),
    volumeChapterCounts: plan.value?.intent.volumeChapterCounts ?? volumeCounts.value,
  }
}

const continuationHint = computed(() => {
  const baseline = confirmedPlan.value?.continuation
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
  <!-- 后端整书开关未开启：收起主体，只留说明 -->
  <div v-if="!available" class="py-8 text-center text-sm text-ink-secondary" data-whole-book-unavailable>
    整书创作能力未对本书开放，请联系管理员或切换部署配置后重试。
  </div>

  <div v-else class="space-y-4" data-whole-book-panel>
    <!-- 当前规划范围 + 版本历史入口 -->
    <div class="flex flex-wrap items-center justify-between gap-2" data-plan-bar>
      <div class="text-xs text-ink-secondary">
        <template v-if="plan">规划第 {{ planStart }}–{{ planEnd }} 章 · 第 {{ plan.revision }} 版</template>
        <template v-else>尚未创建规划</template>
      </div>
      <Button variant="ghost" size="sm" data-plan-history @click="openHistory">
        版本历史
      </Button>
    </div>
    <!-- 空态：意图表单（一次输入，确认后锁定） -->
    <section v-if="!plan && !loading" aria-label="整书意图">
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
        <p v-if="wordEstimate" class="text-[11px] leading-4" :class="wordEstimate.mismatch ? 'text-cinnabar' : 'text-mist'" data-intent-word-estimate>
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
          <span v-if="!volumesValid" class="mt-1 block text-[10px] text-cinnabar">各卷章数须为 1–30 且合计等于章数</span>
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
        variant="cinnabar"
        :disabled="!intentValid"
        :loading="submitting"
        data-generate-plan
        @click="handleGenerate"
      >
        <BookOpen class="size-4" />
        生成整书规划
      </Button>
    </section>

    <!-- 生成中：轮询自动推进 -->
    <section v-else-if="plan?.status === 'GENERATING'" aria-label="规划生成中" class="py-6 text-center" data-plan-generating>
      <RefreshCw class="mx-auto size-5 animate-spin text-cinnabar" />
      <p class="mt-3 text-sm text-ink-secondary">AI 正在依据意图生成章节卡规划（约 1–3 分钟），完成后自动展示。</p>
      <p v-if="generatingMinutes != null" class="mt-1 text-xs text-mist" data-plan-generating-elapsed>
        已用时 {{ generatingMinutes }} 分钟
      </p>
      <p v-if="plan.failureReason" class="mt-2 text-xs text-cinnabar">
        上次尝试：{{ plan.failureReason }}{{ plan.retryAt ? '，服务端将自动重试' : '' }}
      </p>
      <!-- DEF-17：卡死出口——不再无限等待，可重新发起（沿用当前规划意图） -->
      <template v-if="plan.stalled">
        <p class="mt-2 text-sm text-cinnabar" data-plan-stalled>
          生成时间异常（已超过 15 分钟）：任务可能已卡住，可重新发起，原任务若稍后完成仍会保留在规划历史中。
        </p>
        <Button
          class="mx-auto mt-3"
          variant="outline"
          :loading="submitting"
          data-stalled-regenerate
          @click="handleRegenerate()"
        >
          <RefreshCw class="size-4" />
          重新生成
        </Button>
      </template>
    </section>

    <!-- 生成失败：展示原因并允许重新生成 -->
    <section v-else-if="plan?.status === 'FAILED'" aria-label="规划失败" data-plan-failed>
      <p class="text-sm text-ink-secondary">规划生成未完成：</p>
      <p class="mt-1 text-sm text-cinnabar">{{ plan.failure || plan.failureReason || '未知原因' }}</p>
      <Button class="mt-4 w-full" variant="outline" :loading="submitting" data-regenerate-plan @click="handleRegenerate()">
        <RefreshCw class="size-4" />
        重新生成
      </Button>
    </section>

    <!-- 草稿：章节卡编辑 + 锁定约束 + 确认 -->
    <div v-else-if="draftPlan" data-plan-draft>
      <header class="flex items-center gap-2">
        <h3 class="font-book text-sm font-semibold text-ink">规划草稿（第 {{ draftPlan.revision }} 版）</h3>
        <Badge variant="outline" class="ml-auto">{{ draftForm.chapters.length }} 章 / {{ totalPlannedWords }} 字</Badge>
      </header>

      <section class="mt-3 space-y-3">
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink-secondary">故事主线</span>
          <Textarea v-model="draftForm.mainPlot" :rows="2" data-draft-main-plot />
        </label>
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink-secondary">人物弧光（每行一条）</span>
          <Textarea v-model="draftForm.characterArcs" :rows="2" data-draft-arcs />
        </label>
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink-secondary">结局方向</span>
          <Textarea v-model="draftForm.endingDirection" :rows="2" data-draft-ending />
        </label>
      </section>

      <!-- 锁定约束：意图的一部分，确认后不可修改（修改需要重新规划） -->
      <section v-if="draftPlan.intent.lockedConstraints?.length" class="mt-4" aria-label="锁定约束">
        <h4 class="flex items-center gap-1 text-xs font-semibold text-ink-secondary">
          <Lock class="size-3" />锁定约束（确认后不可修改）
        </h4>
        <ul class="mt-2 space-y-1">
          <li
            v-for="(constraint, index) in draftPlan.intent.lockedConstraints"
            :key="index"
            class="rounded border border-mist-line bg-paper px-3 py-1.5 text-xs leading-5 text-ink"
            :data-locked-constraint="index"
          >
            {{ constraint }}
          </li>
        </ul>
      </section>

      <!-- 分卷概要（L1）：卷键稳定，区间连续覆盖章节 -->
      <section v-if="plan?.content?.volumes?.length" class="mt-4" aria-label="分卷概要" data-plan-volumes>
        <h4 class="text-xs font-semibold text-ink-secondary">分卷（{{ plan.content.volumes.length }} 卷）</h4>
        <ol class="mt-2 space-y-1">
          <li
            v-for="volume in plan.content.volumes"
            :key="volume.volumeKey ?? String(volume.volumeNo ?? volume.startOrdinal)"
            class="flex items-center gap-2 rounded border border-mist-line bg-paper px-3 py-1.5 text-xs text-ink"
          >
            <span class="font-book font-semibold text-cinnabar">第 {{ volume.volumeNo }} 卷</span>
            <span class="text-ink-secondary">第 {{ volume.startOrdinal }}–{{ volume.endOrdinal }} 章</span>
            <Button variant="ghost" size="sm" :data-volume-locate="volume.volumeNo" @click="jumpToVolumeCards(volume)">
              定位
            </Button>
            <Badge variant="outline" :class="isCurrentVolume(volume) ? '' : 'ml-auto'">{{ volume.status ?? 'SUMMARY' }}</Badge>
            <Button
              v-if="isCurrentVolume(volume)"
              variant="outline"
              size="sm"
              class="ml-auto"
              :loading="refining"
              data-refine-volume
              @click="handleRefineVolume(volume.volumeKey)"
            >
              细化本卷
            </Button>
          </li>
        </ol>
        <p v-if="plan?.sourcePlanId" class="mt-2 text-[10px] text-mist" data-refined-hint>
          细化草稿：下方章节卡已更新，保存并确认规划后生效。
        </p>
      </section>

      <!-- 章节卡：顺序即章序 -->
      <section class="mt-4" aria-label="章节卡">
        <div class="flex items-center gap-2">
          <h4 class="text-xs font-semibold text-ink-secondary">章节卡（{{ draftForm.chapters.length }}）</h4>
          <Button variant="ghost" size="sm" class="ml-auto" data-append-card @click="appendCard">
            <Plus class="size-3.5" />
            追加
          </Button>
        </div>
        <div class="mt-2 space-y-3">
          <article
            v-for="(card, index) in draftForm.chapters"
            :key="card.chapterKey ?? `new-${index}`"
            class="rounded border border-mist-line bg-paper/60 p-3"
            :data-chapter-card="index"
          >
            <div class="flex items-center gap-2">
              <span class="font-book text-xs font-semibold text-cinnabar">第 {{ index + 1 }} 章</span>
              <Input v-model="card.title" class="h-7 flex-1" placeholder="章名" />
              <div class="flex items-center gap-0.5">
                <Button variant="ghost" size="sm" :disabled="index === 0" :aria-label="`上移第 ${index + 1} 章`" @click="moveCard(index, -1)">
                  <ArrowUp class="size-3.5" />
                </Button>
                <Button variant="ghost" size="sm" :disabled="index === draftForm.chapters.length - 1" :aria-label="`下移第 ${index + 1} 章`" @click="moveCard(index, 1)">
                  <ArrowDown class="size-3.5" />
                </Button>
                <Button variant="ghost" size="sm" :aria-label="`删除第 ${index + 1} 章`" @click="removeCard(index)">
                  <Trash2 class="size-3.5" />
                </Button>
              </div>
            </div>
            <Textarea v-model="card.objective" class="mt-2" :rows="2" placeholder="本章目标" />
            <Textarea v-model="card.plotTurn" class="mt-2" :rows="2" placeholder="本章转折" />
            <div class="mt-2 grid grid-cols-3 gap-2">
              <label class="block">
                <span class="mb-1 block text-[10px] text-ink-secondary">目标字数</span>
                <Input v-model="card.targetWords" inputmode="numeric" class="h-7" placeholder="2500" />
              </label>
              <label class="block">
                <span class="mb-1 block text-[10px] text-ink-secondary">故事时间</span>
                <Input v-model="card.storyTime" class="h-7" placeholder="例：第三天夜里" />
              </label>
              <label class="block">
                <span class="mb-1 block text-[10px] text-ink-secondary">质量档（重点章提档）</span>
                <select
                  v-model="card.qualityMode"
                  class="h-8 w-full rounded-sm border border-mist-line bg-paper-surface px-2 text-xs text-ink"
                  :data-card-quality="index"
                >
                  <option :value="null">标准</option>
                  <option value="REFINED">精修（规划+润色）</option>
                  <option value="PRECISE">精确（双稿择优）</option>
                </select>
              </label>
            </div>
          </article>
        </div>
      </section>

      <!-- 校验提示：确认前必须清空 -->
      <section v-if="issues.length" class="mt-4" aria-label="校验提示" data-plan-issues>
        <h4 class="text-xs font-semibold text-cinnabar">以下问题需要解决后才能确认：</h4>
        <ul class="mt-1 list-disc space-y-0.5 pl-4 text-xs leading-5 text-cinnabar">
          <li v-for="(issue, index) in issues" :key="index">{{ issue }}</li>
        </ul>
      </section>

      <div class="mt-4 flex gap-2">
        <Button variant="outline" class="flex-1" :loading="savingDraft" data-save-draft @click="handleSaveDraft">
          保存修改
        </Button>
        <Button variant="cinnabar" class="flex-1" :disabled="issues.length > 0" :loading="confirming" data-confirm-plan @click="handleConfirm">
          <Check class="size-4" />
          确认规划
        </Button>
      </div>
    </div>

    <!-- 确认版：只读 + 续写提示 + 派生入口 -->
    <div v-else-if="confirmedPlan" data-plan-confirmed>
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
      <Button class="mt-2 w-full" variant="cinnabar" :loading="extending" data-extend-plan @click="openExtendDialog">
        <Plus class="size-4" />
        扩展规划（往后新增章数）
      </Button>
      <Button class="mt-2 w-full" variant="outline" :loading="submitting" data-derive-plan @click="handleRegenerate(confirmedPlan.id)">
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
          @extend-plan="openExtendDialog"
        />
      </div>
    </div>

    <!-- 扩展规划：保留旧章卡，只生成新增章段 -->
    <Dialog
      v-model:open="extendOpen"
      title="扩展规划"
      description="保留当前确认版的章节卡，只生成后面的新增章段。"
      width="sm"
    >
      <p class="text-xs leading-5 text-ink-secondary">
        当前：第 {{ planStart }}–{{ planEnd }} 章（{{ plan?.intent.chapterCount ?? 0 }} 章 /
        {{ plan?.intent.targetTotalWords ?? 0 }} 字）
      </p>
      <div class="mt-3 grid grid-cols-2 gap-3">
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink">新增章数</span>
          <Input v-model="extendForm.additionalChapters" inputmode="numeric" data-extend-chapters />
        </label>
        <label class="block">
          <span class="mb-1 block text-xs font-medium text-ink">每章字数</span>
          <Input v-model="extendForm.targetChapterWords" inputmode="numeric" data-extend-words />
        </label>
      </div>
      <p class="mt-3 text-xs text-ink-secondary" data-extend-preview>
        扩展后：第 {{ planStart }}–{{ extendPreview.newEnd }} 章，
        约 {{ extendPreview.newTotal.toLocaleString() }} 字
      </p>
      <p v-if="!extendPreview.valid" class="mt-1 text-[10px] text-cinnabar">
        新增章数须为 1–30，每章字数须为正整数
      </p>
      <template #footer>
        <Button variant="ghost" @click="extendOpen = false">取消</Button>
        <Button
          variant="cinnabar"
          :loading="extending"
          :disabled="!extendPreview.valid"
          data-extend-submit
          @click="handleExtend"
        >
          生成第 {{ planEnd + 1 }}–{{ extendPreview.newEnd }} 章规划
        </Button>
      </template>
    </Dialog>

    <!-- 规划版本历史：服务端列表，点击切到对应版本 -->
    <Dialog
      v-model:open="historyOpen"
      title="规划版本"
      description="选择要查看或继续的规划版本。草稿可编辑，确认版只读，生成中会自动轮询。"
      width="sm"
    >
      <p v-if="listLoading" class="py-3 text-center text-xs text-ink-secondary">加载中…</p>
      <ul v-else-if="summaries.length" class="max-h-72 space-y-1.5 overflow-y-auto pr-1" data-plan-history-list>
        <li v-for="item in summaries" :key="item.id">
          <button
            type="button"
            class="flex w-full flex-wrap items-center gap-2 rounded border px-2.5 py-2 text-left transition-colors"
            :class="item.id === plan?.id ? 'border-cinnabar-line bg-cinnabar-wash/40' : 'border-mist-line bg-paper hover:border-ink-indigo/40'"
            :data-plan-version="item.id"
            @click="selectPlan(item.id)"
          >
            <span class="text-xs font-semibold text-ink">第 {{ item.revision }} 版</span>
            <Badge variant="outline">{{ planStatusLabel[item.status] ?? item.status }}</Badge>
            <span class="text-[10px] text-ink-secondary">第 {{ item.startOrdinal }}–{{ item.endOrdinal }} 章</span>
            <span v-if="item.id === plan?.id" class="ml-auto text-[10px] text-cinnabar">当前</span>
          </button>
        </li>
      </ul>
      <p v-else class="py-3 text-center text-xs text-mist">暂无规划版本</p>
    </Dialog>
  </div>
</template>
