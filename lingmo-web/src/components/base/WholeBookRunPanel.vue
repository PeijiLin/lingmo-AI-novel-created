<script setup lang="ts">
/**
 * 整书任务面板（M13 · runs 接口前端接入）
 *
 * 职责：从确认规划创建任务 → 试写确认/暂停/继续/取消 → 章节进度轮询 → 候选正文审阅
 * → 连续范围批量采用 → 失败章重试（提取/重跑/带反馈换版重写 + 影响确认）。
 * 与 WholeBookPanel（规划职责）分离：本组件挂在其 CONFIRMED 分支下方。
 *
 * 本文件只保留数据流与事件编排；展示拆在 components/creation/Run*.vue，
 * 活动/章节/卷审/生命周期逻辑拆在 composables/useRun*.ts。
 */
import { computed, onMounted } from 'vue'
import { Button, Textarea } from '@/components/ui'
import { useBookRun } from '@/composables/useBookRun'
import { useRunActivity } from '@/composables/useRunActivity'
import { useRunChapters } from '@/composables/useRunChapters'
import { useRunLifecycle } from '@/composables/useRunLifecycle'
import { useRunReviewVolumes } from '@/composables/useRunReviewVolumes'
import type { BookExecutionMode, CreationMode } from '@/api/wholeBook'
import RunActivityFeed from '@/components/creation/RunActivityFeed.vue'
import RunChapterList from '@/components/creation/RunChapterList.vue'
import RunModeDialog from '@/components/creation/RunModeDialog.vue'
import RunProgressCard from '@/components/creation/RunProgressCard.vue'
import RunStartForm from '@/components/creation/RunStartForm.vue'
import RunVolumeReview from '@/components/creation/RunVolumeReview.vue'

const props = defineProps<{
  bookId: number
  /** 确认版规划：任务创建的依据；planId 不一致说明规划已派生，任务仍可展示但不可创建 */
  confirmedPlanId?: number | null
  confirmedPlanVersion?: number | null
}>()

const emit = defineEmits<{
  (e: 'adopted', ordinals: number[]): void
  (e: 'error', err: unknown): void
  /** 规划已写完：请求父面板打开扩展规划 */
  (e: 'extend-plan'): void
}>()

const { run, loading, creating, busy, adopting, retrying, restore, create, pause, resume, cancel, adopt, retry } =
  useBookRun(props.bookId)

const detail = computed(() => run.value)
const onError = (err: unknown) => emit('error', err)
const onAdopted = (ordinals: number[]) => emit('adopted', ordinals)
const getConfirmedPlanId = () => props.confirmedPlanId
const getConfirmedPlanVersion = () => props.confirmedPlanVersion

const {
  activity,
  activityLoading,
  activityError,
  activityTab,
  activityChapter,
  progress,
  progressPercent,
  currentLine,
  recentEvent,
  activityEvents,
  focusChapterActivity,
} = useRunActivity(props.bookId, detail)

const {
  firstAdoptableOrdinal,
  blockingChapter,
  adoptionBlocked,
  selectedOrdinals,
  toggleSelect,
  selectionComplete,
  adoptionConflictsList,
  handleAdopt,
  openOrdinal,
  candidateText,
  candidateLoading,
  openChapter,
  adjudicating,
  handleAdjudicate,
  pendingChecks,
  scanning,
  scanned,
  batchAdjudicating,
  confirmingBatch,
  scanPendingChecks,
  adjudicateAllPending,
  rewriteState,
  openRewrite,
  confirmRewrite,
  cancelRewrite,
  retryStep,
  retryExtraction,
} = useRunChapters({ bookId: props.bookId, detail, adopt, retry, restore, onError, onAdopted })

const {
  volumeReview,
  reviewBusy,
  loadReview,
  handleCreateReview,
  planVolumes,
  nextSegment,
  planExhausted,
  loadCapabilities,
  loadVolumes,
  handleStartNextSegment,
  jumpToVolume,
} = useRunReviewVolumes({
  bookId: props.bookId,
  detail,
  getConfirmedPlanId,
  getConfirmedPlanVersion,
  create,
  onError,
})

const {
  pendingRequest,
  pendingProposal,
  pendingBusy,
  answerPending,
  decidePending,
  resolvePendingProposal,
  cancelConfirmOpen,
  openCancelConfirm,
  dismissCancelConfirm,
  confirmCancel,
  isCancelled,
  restartMode,
  handleRestart,
  switchOpen,
  switchMode,
  canSwitchRun,
  confirmSwitchRun,
} = useRunLifecycle({
  bookId: props.bookId,
  detail,
  getConfirmedPlanId,
  getConfirmedPlanVersion,
  create,
  cancel,
  restore,
  onError,
})

onMounted(async () => {
  try {
    await restore()
  } catch (err) {
    emit('error', err)
  }
  void loadReview()
  void loadVolumes()
  void loadCapabilities()
})

/* ---------------- 无任务：创建表单 ---------------- */

async function handleCreate(payload: { trialEnabled: boolean; executionMode: BookExecutionMode; mode: CreationMode }) {
  if (!props.confirmedPlanId) return
  try {
    await create(props.confirmedPlanId, {
      planVersion: props.confirmedPlanVersion ?? undefined,
      trialEnabled: payload.trialEnabled,
      executionMode: payload.executionMode,
      mode: payload.mode,
    })
  } catch (err) {
    emit('error', err)
  }
}

const planMatches = computed(
  () => !run.value || !props.confirmedPlanId || run.value.run.planId === props.confirmedPlanId,
)

const knowledgeBaseHref = computed(() => `/knowledgeBase/${props.bookId}`)

/** 试写确认态：首章已出候选，等待作者放行范围 */
const awaitingTrial = computed(
  () => detail.value?.run.status === 'WAITING_CONFIRMATION' && detail.value.run.waitingReason === 'TRIAL',
)

async function handleResume(endOrdinal?: number) {
  try {
    await resume(endOrdinal)
  } catch (err) {
    emit('error', err)
  }
}

async function handlePause() {
  try {
    await pause()
  } catch (err) {
    emit('error', err)
  }
}

function jumpToChapter(ordinal: number) {
  const chapter = detail.value?.chapters.find((c) => c.ordinal === ordinal)
  if (chapter && openOrdinal.value !== ordinal) void openChapter(chapter)
}

/** 面板主操作（按钮显隐由后端 actions 驱动） */
function can(action: string): boolean {
  return detail.value?.run.actions.includes(action) ?? false
}
</script>

<template>
  <div class="space-y-4" data-run-panel>
    <!-- 无任务：从确认规划创建 -->
    <RunStartForm v-if="!detail && !loading" :creating="creating" @create="handleCreate" />

    <div v-else-if="detail" class="space-y-4">
      <RunProgressCard
        :detail="detail"
        :current-line="currentLine"
        :activity="activity"
        :activity-loading="activityLoading"
        :progress="progress"
        :progress-percent="progressPercent"
        :recent-event="recentEvent"
        :plan-matches="planMatches"
        :confirmed-plan-version="confirmedPlanVersion"
        :awaiting-trial="awaitingTrial"
        :actions="detail.run.actions"
        :busy="busy"
        :creating="creating"
        :retrying="retrying"
        :pending-request="pendingRequest"
        :pending-proposal="pendingProposal"
        :pending-busy="pendingBusy"
        :answer="answerPending"
        :decision="decidePending"
        :resolve-proposal="resolvePendingProposal"
        @pause="handlePause"
        @resume="handleResume"
        @retry-step="retryStep"
        @cancel="openCancelConfirm"
      />

      <RunModeDialog
        v-model:restart-mode="restartMode"
        v-model:switch-mode="switchMode"
        v-model:switch-open="switchOpen"
        :cancel-confirm-open="cancelConfirmOpen"
        :is-cancelled="isCancelled"
        :plan-matches="planMatches"
        :confirmed-plan-id="confirmedPlanId"
        :confirmed-plan-version="confirmedPlanVersion"
        :can-switch-run="canSwitchRun"
        :creating="creating"
        :busy="busy"
        @cancel-dismiss="dismissCancelConfirm"
        @cancel-confirm="confirmCancel"
        @restart="handleRestart"
        @switch-confirm="confirmSwitchRun"
      />

      <!-- 卷末审查（L5） -->
      <RunVolumeReview
        :volume-review="volumeReview"
        :review-busy="reviewBusy"
        :can-review="can('review')"
        @create-review="handleCreateReview"
        @jump-chapter="jumpToChapter"
      />

      <!-- 分卷导航与继续生成（P0：不再要求必须存在下一卷） -->
      <section v-if="planVolumes.length || nextSegment || planExhausted" aria-label="分卷导航" data-volume-nav>
        <div class="flex flex-wrap gap-1.5">
          <button
            v-for="volume in planVolumes"
            :key="volume.volumeKey ?? String(volume.volumeNo)"
            type="button"
            class="rounded border border-mist-line bg-paper/60 px-2 py-1 text-xs text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink"
            :data-volume-jump="volume.volumeNo"
            @click="jumpToVolume(volume)"
          >
            第 {{ volume.volumeNo }} 卷（{{ volume.startOrdinal }}–{{ volume.endOrdinal }} 章）
          </button>
        </div>
        <Button
          v-if="nextSegment"
          class="mt-2 w-full"
          variant="outline"
          :loading="creating"
          data-next-volume
          @click="handleStartNextSegment"
        >
          继续生成第 {{ nextSegment.start }}–{{ nextSegment.end }} 章
        </Button>
        <Button
          v-if="planExhausted"
          class="mt-2 w-full"
          variant="outline"
          data-plan-exhausted
          @click="emit('extend-plan')"
        >
          规划已写完 · 继续规划后续章节
        </Button>
      </section>

      <!-- 活动：阶段 / 工具 / 决策 / 正典 / 结算（过程可回看） -->
      <RunActivityFeed
        :activity="activity"
        :loading="activityLoading"
        :error="activityError"
        :tab="activityTab"
        :chapter="activityChapter"
        :events="activityEvents"
        :knowledge-base-href="knowledgeBaseHref"
        @update:tab="activityTab = $event"
        @clear-chapter="activityChapter = null"
      />

      <!-- 章节进度列表 + 采用 -->
      <RunChapterList
        :detail="detail"
        :first-adoptable-ordinal="firstAdoptableOrdinal"
        :selected-ordinals="selectedOrdinals"
        :blocking-chapter="blockingChapter"
        :adoption-blocked="adoptionBlocked"
        :selection-complete="selectionComplete"
        :adopting="adopting"
        :retrying="retrying"
        :scanning="scanning"
        :scanned="scanned"
        :batch-adjudicating="batchAdjudicating"
        :confirming-batch="confirmingBatch"
        :pending-checks="pendingChecks"
        :open-ordinal="openOrdinal"
        :candidate-text="candidateText"
        :candidate-loading="candidateLoading"
        :adjudicating="adjudicating"
        :adoption-conflicts-list="adoptionConflictsList"
        @toggle-select="toggleSelect"
        @adopt="handleAdopt"
        @open-chapter="openChapter"
        @adjudicate="handleAdjudicate"
        @scan-issues="scanPendingChecks"
        @batch-adjudicate="adjudicateAllPending"
        @retry-step="retryStep"
        @retry-extraction="retryExtraction"
        @rewrite-open="openRewrite"
        @focus-activity="focusChapterActivity"
      />

      <!-- 换版重写确认 -->
      <div v-if="rewriteState.chapterKey" class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-rewrite-dialog>
        <h4 class="text-xs font-semibold text-ink">换版重写第 {{ rewriteState.ordinal }} 章</h4>
        <p v-if="rewriteState.loaded" class="mt-1 text-xs leading-5 text-ink-secondary">
          重写将作废之后的 {{ rewriteState.laterCount }} 个候选章节卡，后章基于新稿重新生成。
        </p>
        <ul v-if="rewriteState.evidence.length" class="mt-1 space-y-0.5 text-caption leading-4 text-ink-secondary" data-rewrite-evidence>
          <li v-for="item in rewriteState.evidence" :key="`${item.ordinal}-${item.reason}`">
            第 {{ item.ordinal }} 章：{{ item.reason }}
          </li>
        </ul>
        <p v-else-if="rewriteState.loaded && rewriteState.conservative" class="mt-1 text-caption text-ink-tertiary">
          暂无依赖证据，按保守范围失效。
        </p>
        <Textarea v-model="rewriteState.reason" class="mt-2" :rows="2" placeholder="重写方向与反馈（如：节奏太拖，直接从冲突爆发写起）" data-rewrite-reason />
        <div class="mt-2 flex justify-end gap-2">
          <Button variant="ghost" size="sm" @click="cancelRewrite">取消</Button>
          <Button variant="outline" size="sm" :disabled="!rewriteState.reason.trim()" :loading="retrying" data-rewrite-confirm @click="confirmRewrite">
            确认重写
          </Button>
        </div>
      </div>
    </div>
  </div>
</template>
