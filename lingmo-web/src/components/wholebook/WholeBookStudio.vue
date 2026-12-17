<script setup lang="ts">
/**
 * 整书规划工作室（重构版）：合并原 WholeBookPanel + PlanConfirmedView。
 * 规划全生命周期：空态意图表单 → GENERATING（轮询+已用时）→ FAILED（重试）
 * → DRAFT（章卡编辑）→ CONFIRMED（只读 + 扩展/派生 + 任务看板挂载）。
 * 数据全部来自页面级 useWholeBook store，本组件只做展示与本地弹窗状态。
 */
import { computed, reactive, ref } from 'vue'
import { Plus, RefreshCw } from 'lucide-vue-next'
import { Badge, Button, Dialog, Input } from '@/components/ui'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { BookPlanContent, BookPlanIntent, BookVolumeSummary } from '@/api/wholeBook'
import {
  clearWholeBookPrefill,
  readWholeBookPrefill,
  type WholeBookIntentPrefill,
} from '@/utils/wholeBookPrefill'
import PlanIntentForm from './PlanIntentForm.vue'
import PlanDraftEditor from './PlanDraftEditor.vue'
import RunBoard from './RunBoard.vue'

const props = defineProps<{ bookId: number; bookDesc?: string }>()

const store = useWholeBook()
const {
  plan, planLoading, planError, planBusy, planVersions, versionListLoading,
  draftPlan, confirmedPlan, planStart, planEnd, reconnecting,
} = store

/* ---------------- 空态：意图表单（工作台带入预填，§6.4 不重填） ---------------- */

/** 子组件最近一次装配的意图：无规划时用于失败重新生成 */
const intent = ref<BookPlanIntent | null>(null)
const prefill = ref<WholeBookIntentPrefill | null>(readWholeBookPrefill(props.bookId))

async function handleGenerate(input: BookPlanIntent, sourcePlanId?: number | null) {
  try {
    await store.generatePlan(input, sourcePlanId)
    prefill.value = null
    clearWholeBookPrefill(props.bookId)
  } catch {
    /* store 已提示；表单保留输入 */
  }
}

/** 有规划时优先沿用规划真实意图（恢复/刷新后表单未必可见） */
function regenerate(sourcePlanId?: number | null) {
  const payload = store.plan.value?.intent ?? intent.value
  if (!payload) return
  void handleGenerate({ ...payload }, sourcePlanId ?? null)
}

/* ---------------- GENERATING 展示 ---------------- */

const planGenerating = computed(() => store.plan.value?.status === 'GENERATING')
const generatingMinutes = computed(() => {
  const ms = store.plan.value?.generatingMs
  if (!planGenerating.value || !ms) return null
  return Math.max(1, Math.round(ms / 60000))
})

/* ---------------- CONFIRMED：续写提示与当前卷 ---------------- */

const continuationHint = computed(() => {
  const baseline = store.confirmedPlan.value?.continuation
  if (!baseline) return ''
  const parts: string[] = [`将从第 ${baseline.startOrdinal} 章开始续写`]
  if (baseline.prefix.length > 0) parts.push(`已采用正文前缀 ${baseline.prefix.length} 章`)
  if (baseline.placeholders.length > 0) parts.push(`绑定空占位章 ${baseline.placeholders.length} 个（采用时保留原章）`)
  return parts.join('；')
})

function isCurrentVolume(volume: BookVolumeSummary): boolean {
  const next = store.confirmedPlan.value?.continuation?.startOrdinal ?? 1
  return volume.startOrdinal != null && volume.endOrdinal != null
    && next >= volume.startOrdinal && next <= volume.endOrdinal
}

/* ---------------- 扩展规划 ---------------- */

const extendOpen = ref(false)
const extendForm = reactive({ additionalChapters: '12', targetChapterWords: '2500' })
const extendPreview = computed(() => {
  const additional = Number(extendForm.additionalChapters) || 0
  const perChapter = Number(extendForm.targetChapterWords) || 0
  return {
    additional,
    perChapter,
    newEnd: store.planEnd.value + additional,
    newTotal: (store.plan.value?.intent.targetTotalWords ?? 0) + additional * perChapter,
    valid: Number.isInteger(additional) && additional >= 1 && additional <= 30
      && Number.isInteger(perChapter) && perChapter > 0,
  }
})

function openExtendDialog() {
  const total = store.plan.value?.intent.targetTotalWords ?? 30000
  const count = store.plan.value?.intent.chapterCount ?? 12
  extendForm.additionalChapters = '12'
  extendForm.targetChapterWords = String(store.plan.value?.intent.targetChapterWords ?? Math.max(1, Math.round(total / Math.max(1, count))))
  extendOpen.value = true
}

function handleExtend() {
  const preview = extendPreview.value
  if (!preview.valid) return
  void store.extendPlan(preview.additional, preview.perChapter).then(() => {
    extendOpen.value = false
  })
}

/* ---------------- 版本历史 ---------------- */

const historyOpen = ref(false)
const planStatusLabel: Record<string, string> = {
  GENERATING: '生成中', DRAFT: '草稿', CONFIRMED: '已确认', FAILED: '失败',
}

async function openHistory() {
  historyOpen.value = true
  await store.loadPlanVersions()
}

async function selectVersion(planId: number) {
  await store.switchPlanVersion(planId)
  historyOpen.value = false
}

function saveDraft(content: BookPlanContent) {
  store.saveDraft(content).catch(() => {})
}

function confirmDraft(content: BookPlanContent) {
  store.confirmPlan(content).catch(() => {})
}
</script>

<template>
  <div class="space-y-4" data-whole-book-panel>
    <InkError
      v-if="planError"
      title="整书规划加载失败"
      :description="planError"
    />

    <template v-else>
      <!-- 当前规划范围 + 版本历史入口 -->
      <div class="flex flex-wrap items-center justify-between gap-2" data-plan-bar>
        <div class="text-xs text-ink-secondary">
          <template v-if="plan">规划第 {{ planStart }}–{{ planEnd }} 章 · 第 {{ plan.revision }} 版</template>
          <template v-else-if="planLoading">规划加载中…</template>
          <template v-else>尚未创建规划</template>
        </div>
        <Button v-if="plan" variant="ghost" size="sm" data-plan-history @click="openHistory">
          版本历史
        </Button>
      </div>

      <!-- 空态：意图表单（一次输入，确认后锁定） -->
      <PlanIntentForm
        v-if="!plan && !planLoading"
        :book-desc="bookDesc"
        :prefill="prefill"
        :submitting="planBusy === 'submitting'"
        @generate="(input) => handleGenerate(input)"
        @update:intent="intent = $event"
      />

      <!-- 生成中：轮询自动推进 -->
      <section
        v-else-if="planGenerating"
        aria-label="规划生成中"
        class="py-6 text-center"
        data-plan-generating
      >
        <RefreshCw class="mx-auto size-5 animate-spin text-cinnabar" />
        <p class="mt-3 text-sm text-ink-secondary">AI 正在依据意图生成章节卡规划（约 1–3 分钟），完成后自动展示。</p>
        <p v-if="generatingMinutes != null" class="mt-1 text-xs text-ink-tertiary" data-plan-generating-elapsed>
          已用时 {{ generatingMinutes }} 分钟
        </p>
        <p v-if="reconnecting" class="mt-1 text-xs text-amber-700" data-plan-reconnecting>
          网络不稳，正在自动重连（失败会自动降频重试，不影响服务端生成）
        </p>
        <p v-if="plan?.failureReason" class="mt-2 text-xs text-cinnabar">
          上次尝试：{{ plan.failureReason }}{{ plan.retryAt ? '，服务端将自动重试' : '' }}
        </p>
        <!-- 卡死出口（DEF-17）：不再无限等待，可重新发起（沿用当前规划意图） -->
        <template v-if="plan?.stalled">
          <p class="mt-2 text-sm text-cinnabar" data-plan-stalled>
            生成时间异常（已超过 15 分钟）：任务可能已卡住，可重新发起，原任务若稍后完成仍会保留在规划历史中。
          </p>
          <Button
            class="mx-auto mt-3"
            variant="outline"
            :loading="planBusy === 'submitting'"
            data-stalled-regenerate
            @click="regenerate()"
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
        <Button class="mt-4 w-full" variant="outline" :loading="planBusy === 'submitting'" data-regenerate-plan @click="regenerate()">
          <RefreshCw class="size-4" />
          重新生成
        </Button>
      </section>

      <!-- 草稿：章节卡编辑 + 锁定约束 + 确认 -->
      <PlanDraftEditor
        v-else-if="draftPlan"
        :draft-plan="draftPlan"
        :saving-draft="planBusy === 'saving'"
        :confirming="planBusy === 'confirming'"
        :refining="planBusy === 'refining'"
        @save="saveDraft"
        @confirm="confirmDraft"
        @refine-volume="(key) => key && store.refineVolume(key)"
      />

      <!-- 确认版：只读 + 续写提示 + 派生/扩展 + 任务看板 -->
      <div v-else-if="confirmedPlan" data-plan-confirmed>
        <header class="flex flex-wrap items-center gap-2">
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
              :disabled="planBusy === 'refining'"
              data-refine-volume
              @click="volume.volumeKey && store.refineVolume(volume.volumeKey)"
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
        </p>
        <Button class="mt-2 w-full" variant="outline" :loading="planBusy === 'extending'" data-extend-plan @click="openExtendDialog">
          <Plus class="size-4" />
          扩展规划（往后新增章数）
        </Button>
        <Button class="mt-2 w-full" variant="outline" :loading="planBusy === 'submitting'" data-derive-plan @click="regenerate(confirmedPlan.id)">
          <RefreshCw class="size-4" />
          重新生成这一段
        </Button>

        <!-- 任务看板（创建 / 进度 / 审阅 / 批量采用） -->
        <div class="mt-6 border-t border-mist-line pt-4">
          <RunBoard />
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
          扩展后：第 {{ planStart }}–{{ extendPreview.newEnd }} 章，约 {{ extendPreview.newTotal.toLocaleString() }} 字
        </p>
        <p v-if="!extendPreview.valid" class="mt-1 text-caption text-cinnabar">
          新增章数须为 1–30，每章字数须为正整数
        </p>
        <template #footer>
          <Button variant="ghost" @click="extendOpen = false">取消</Button>
          <Button
            variant="default"
            :loading="planBusy === 'extending'"
            :disabled="!extendPreview.valid"
            data-extend-submit
            @click="handleExtend"
          >
            生成第 {{ planEnd + 1 }}–{{ extendPreview.newEnd }} 章规划
          </Button>
        </template>
      </Dialog>

      <!-- 规划版本历史 -->
      <Dialog
        v-model:open="historyOpen"
        title="规划版本"
        description="选择要查看或继续的规划版本。草稿可编辑，确认版只读，生成中会自动轮询。"
        width="sm"
      >
        <p v-if="versionListLoading" class="py-3 text-center text-xs text-ink-secondary">加载中…</p>
        <ul v-else-if="planVersions.length" class="max-h-72 space-y-1.5 overflow-y-auto pr-1" data-plan-history-list>
          <li v-for="item in planVersions" :key="item.id">
            <button
              type="button"
              class="flex w-full flex-wrap items-center gap-2 rounded border px-2.5 py-2 text-left transition-colors"
              :class="item.id === plan?.id ? 'border-cinnabar-line bg-cinnabar-wash/40' : 'border-mist-line bg-paper hover:border-ink-indigo/40'"
              :data-plan-version="item.id"
              @click="selectVersion(item.id)"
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
