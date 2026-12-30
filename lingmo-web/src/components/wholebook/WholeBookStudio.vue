<script setup lang="ts">
/**
 * 整书规划工作室（重构版）：合并原 WholeBookPanel + PlanConfirmedView。
 * 规划全生命周期：空态意图表单 → GENERATING（轮询+已用时）→ FAILED（重试）
 * → DRAFT（章卡编辑）→ CONFIRMED（只读 + 扩展/派生 + 任务看板挂载）。
 * 数据全部来自页面级 useWholeBook store，本组件只做展示与本地弹窗状态。
 */
import { computed, reactive, ref } from 'vue'
import { RefreshCw } from 'lucide-vue-next'
import { Badge, Button, Dialog, Input } from '@/components/ui'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { BookPlanContent, BookPlanIntent } from '@/api/wholeBook'
import {
  clearWholeBookPrefill,
  readWholeBookPrefill,
  type WholeBookIntentPrefill,
} from '@/utils/wholeBookPrefill'
import PlanIntentForm from './PlanIntentForm.vue'
import PlanDraftEditor from './PlanDraftEditor.vue'
import StudioWorkspace from './StudioWorkspace.vue'
import { injectStudioShell } from './studioShell'

const props = defineProps<{ bookId: number; bookDesc?: string; bookName?: string }>()

const shell = injectStudioShell()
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
const generatingElapsedText = computed(() => {
  const ms = store.plan.value?.generatingMs
  if (!planGenerating.value || !ms || ms <= 0) return null
  if (ms < 60_000) return `已用时 ${Math.max(1, Math.floor(ms / 1000))} 秒`
  return `已用时 ${Math.round(ms / 60_000)} 分钟`
})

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

/* ---------------- 新建版本（可修改章节数/字数等设定） ---------------- */

const newVersionOpen = ref(false)
const newVersionBase = ref<BookPlanIntent | null>(null)

/** 以当前查看版本的意图为底稿（拷贝数组，避免弹窗编辑影响当前规划展示） */
function currentIntentDraft(): BookPlanIntent | null {
  const source = store.plan.value?.intent ?? intent.value
  if (!source) return null
  return {
    ...source,
    mainCharacters: source.mainCharacters ? [...source.mainCharacters] : [],
    lockedConstraints: source.lockedConstraints ? [...source.lockedConstraints] : [],
    // 后端会把未分卷规范化为 [chapterCount]；单卷不当作显式分卷带入，避免改章数后被旧分卷锁住
    volumeChapterCounts: source.volumeChapterCounts && source.volumeChapterCounts.length > 1
      ? [...source.volumeChapterCounts]
      : null,
  }
}

function openNewVersion() {
  newVersionBase.value = currentIntentDraft()
  historyOpen.value = false
  newVersionOpen.value = true
}

async function handleNewVersion(input: BookPlanIntent) {
  // 仅已确认版可作为派生来源（后端校验）；草稿/其他状态按全新规划生成
  const sourcePlanId = store.plan.value?.status === 'CONFIRMED' ? store.plan.value.id : null
  try {
    await store.generatePlan(input, sourcePlanId)
    newVersionOpen.value = false
  } catch {
    /* store 已提示；弹窗保留输入 */
  }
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
  <div
    :class="confirmedPlan || draftPlan ? 'h-full min-h-0 overflow-hidden' : 'h-full min-h-0 space-y-4 overflow-y-auto'"
    data-whole-book-panel
  >
    <InkError
      v-if="planError"
      title="整书规划加载失败"
      :description="planError"
    />

    <template v-else>
      <!-- 当前规划范围 + 版本历史入口（确认版由左栏卷脊头承载；草稿版由草稿编辑器卷脊/窄屏头承载） -->
      <div v-if="!confirmedPlan && !draftPlan" class="flex flex-wrap items-center justify-between gap-2" data-plan-bar>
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
        @open-bible="shell?.openBible()"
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
        <p v-if="generatingElapsedText != null" class="mt-1 text-xs text-ink-tertiary" data-plan-generating-elapsed>
          {{ generatingElapsedText }}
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
        :book-name="props.bookName"
        :saving-draft="planBusy === 'saving'"
        :confirming="planBusy === 'confirming'"
        :refining="planBusy === 'refining'"
        @save="saveDraft"
        @confirm="confirmDraft"
        @refine-volume="(key) => key && store.refineVolume(key)"
        @history="openHistory"
        @new-version="openNewVersion"
      />

      <!-- 确认版：左右工作台（左栏卷章导航 + 右栏任务与当前章工作区） -->
      <div v-else-if="confirmedPlan" class="h-full min-h-0" data-plan-confirmed>
        <StudioWorkspace
          :book-name="props.bookName"
          @history="openHistory"
          @extend="openExtendDialog"
          @derive="openNewVersion"
        />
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

      <!-- 新建版本：以当前版本意图为底稿，可修改章节数/字数等设定 -->
      <Dialog
        v-model:open="newVersionOpen"
        title="新建规划版本"
        description="以当前版本的设定为底稿，可修改章节数、字数要求、分卷与人物等，确认后生成新一版规划。"
        width="lg"
        content-class="max-h-[85vh] overflow-y-auto"
      >
        <PlanIntentForm
          v-if="newVersionBase"
          :initial-intent="newVersionBase"
          :submitting="planBusy === 'submitting'"
          submit-label="生成新版规划"
          compact
          @generate="handleNewVersion"
        />
        <template #footer>
          <Button variant="ghost" @click="newVersionOpen = false">取消</Button>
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
        <template #footer>
          <Button
            variant="outline"
            :disabled="!plan || !plan.intent"
            :loading="planBusy === 'submitting'"
            data-history-new-version
            @click="openNewVersion"
          >
            新建版本（可改章节数/字数）
          </Button>
          <Button variant="ghost" @click="historyOpen = false">关闭</Button>
        </template>
      </Dialog>
    </template>
  </div>
</template>
