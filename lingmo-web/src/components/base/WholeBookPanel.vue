<script setup lang="ts">
/**
 * 整书创作面板（M12 规划 + M13 任务挂载点）
 *
 * 分支渲染：空态（意图表单）→ GENERATING（轮询）→ DRAFT（章卡编辑 + 锁定约束 + 版本确认）
 * → CONFIRMED（只读确认版 + 续写提示 + 派生入口 + 整书任务面板）；FAILED 展示原因并允许重新生成。
 * 后端整书开关未开启（40400）时整体收起为不可用提示。
 *
 * 视图拆至 components/wholebook/：PlanIntentForm / PlanDraftEditor / PlanConfirmedView；
 * 本文件保留 useBookPlan 数据流、扩展规划与版本历史对话框。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { RefreshCw } from 'lucide-vue-next'
import { Badge, Button, Dialog, Input } from '@/components/ui'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useBookPlan } from '@/composables/useBookPlan'
import { isWholeBookUnavailable, type BookPlanContent, type BookPlanIntent, type BookPlanVo } from '@/api/wholeBook'
import PlanIntentForm from '@/components/wholebook/PlanIntentForm.vue'
import PlanDraftEditor from '@/components/wholebook/PlanDraftEditor.vue'
import PlanConfirmedView from '@/components/wholebook/PlanConfirmedView.vue'
import {
  clearWholeBookPrefill,
  readWholeBookPrefill,
  type WholeBookIntentPrefill,
} from '@/utils/wholeBookPrefill'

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

const { plan, loading, submitting, savingDraft, confirming, loadError, restore, generate, saveEdits, refineVolume, confirm, extend, extending, summaries, listLoading, loadPlans, switchPlan } =
  useBookPlan(props.bookId)

const available = ref(true)

async function restorePlan() {
  try {
    await restore()
  } catch (err) {
    if (isWholeBookUnavailable(err)) available.value = false
    else emit('error', err)
  }
}

onMounted(restorePlan)

/* ---------------- 空态：意图表单（带入值预填） ---------------- */

/** 工作台「新建作品 → AI 整书」暂存的意图；成功发起规划后清除 */
const prefill = ref<WholeBookIntentPrefill | null>(readWholeBookPrefill(props.bookId))

/** 子组件最近一次装配的意图：无规划时用于重新生成/派生 */
const intent = ref<BookPlanIntent>({
  synopsis: '',
  targetTotalWords: 30000,
  chapterCount: 12,
  targetChapterWords: 2500,
  pov: null,
  style: null,
  mainCharacters: [],
  lockedConstraints: [],
  volumeChapterCounts: null,
})

async function handleGenerate(intentInput: BookPlanIntent) {
  try {
    await generate(intentInput)
    prefill.value = null
    clearWholeBookPrefill(props.bookId)
  } catch (err) {
    // 后端开关关闭（40400 信封）：收起表单改为未开放提示，而不是反复报操作失败
    if (isWholeBookUnavailable(err)) {
      available.value = false
      return
    }
    emit('error', err)
  }
}

/* ---------------- DRAFT：保存与确认 ---------------- */

const draftPlan = computed(() => (plan.value?.status === 'DRAFT' ? plan.value : null))
const confirmedPlan = computed(() => (plan.value?.status === 'CONFIRMED' ? plan.value : null))

async function handleSaveDraft(content: BookPlanContent) {
  try {
    await saveEdits(content)
  } catch (err) {
    emit('error', err)
  }
}

async function handleConfirm(content: BookPlanContent) {
  try {
    // 有未保存修改时先落库（服务端按最新草稿确认），保存失败则中断不确认
    await saveEdits(content)
    const confirmed = await confirm()
    emit('confirmed', confirmed)
  } catch (err) {
    emit('error', err)
  }
}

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

/* ---------------- 分卷细化（L1） ---------------- */

const refining = ref(false)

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

/* ---------------- FAILED / CONFIRMED ---------------- */

/** DEF-17：生成中已用时（分钟）——stalled 时给用户明确的异常提示与重试出口 */
const generatingMinutes = computed(() => {
  if (plan.value?.status !== 'GENERATING' || !plan.value.generatingMs) return null
  return Math.max(1, Math.round(plan.value.generatingMs / 60_000))
})

/** 已有规划时优先沿用本次规划的真实意图（恢复/刷新后表单未必可见），仅无规划时取表单值 */
function buildIntentFromForm(): BookPlanIntent {
  return plan.value?.intent ? { ...plan.value.intent } : intent.value
}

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
</script>

<template>
  <!-- 后端整书开关未开启：收起主体，只留说明 -->
  <div v-if="!available" class="py-8 text-center text-sm text-ink-secondary" data-whole-book-unavailable>
    整书创作能力未对本书开放，请联系管理员或切换部署配置后重试。
  </div>

  <div v-else class="space-y-4" data-whole-book-panel>
    <InkError
      v-if="loadError"
      title="整书规划加载失败"
      :description="loadError"
      @retry="restorePlan"
    />

    <template v-else>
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

    <!-- 空态：意图表单（一次输入，确认后锁定；支持工作台带入预填） -->
    <PlanIntentForm
      v-if="!plan && !loading"
      :book-desc="bookDesc"
      :prefill="prefill"
      :submitting="submitting"
      @generate="handleGenerate"
      @update:intent="intent = $event"
    />

    <!-- 生成中：轮询自动推进 -->
    <section v-else-if="plan?.status === 'GENERATING'" aria-label="规划生成中" class="py-6 text-center" data-plan-generating>
      <RefreshCw class="mx-auto size-5 animate-spin text-cinnabar" />
      <p class="mt-3 text-sm text-ink-secondary">AI 正在依据意图生成章节卡规划（约 1–3 分钟），完成后自动展示。</p>
      <p v-if="generatingMinutes != null" class="mt-1 text-xs text-ink-tertiary" data-plan-generating-elapsed>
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
    <PlanDraftEditor
      v-else-if="draftPlan"
      :draft-plan="draftPlan"
      :saving-draft="savingDraft"
      :confirming="confirming"
      :refining="refining"
      @save="handleSaveDraft"
      @confirm="handleConfirm"
      @refine-volume="handleRefineVolume"
    />

    <!-- 确认版：只读 + 续写提示 + 派生入口 -->
    <PlanConfirmedView
      v-else-if="confirmedPlan"
      :book-id="bookId"
      :confirmed-plan="confirmedPlan"
      :submitting="submitting"
      :extending="extending"
      :refining="refining"
      @extend-plan="openExtendDialog"
      @derive="handleRegenerate"
      @refine-volume="handleRefineVolume"
      @adopted="(ordinals) => emit('adopted', ordinals)"
      @error="(err) => emit('error', err)"
    />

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
      <p v-if="!extendPreview.valid" class="mt-1 text-caption text-cinnabar">
        新增章数须为 1–30，每章字数须为正整数
      </p>
      <template #footer>
        <Button variant="ghost" @click="extendOpen = false">取消</Button>
        <Button
          variant="default"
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
            <span class="text-caption text-ink-secondary">第 {{ item.startOrdinal }}–{{ item.endOrdinal }} 章</span>
            <span v-if="item.id === plan?.id" class="ml-auto text-caption text-cinnabar">当前</span>
          </button>
        </li>
      </ul>
      <InkEmpty v-else text="暂无规划版本" />
    </Dialog>
    </template>
  </div>
</template>
