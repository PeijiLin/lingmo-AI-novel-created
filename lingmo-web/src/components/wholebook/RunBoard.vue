<script setup lang="ts">
/**
 * 整书任务看板（重构版）：合并 WholeBookRunPanel / RunProgressCard / RunStartForm
 * / RunModeDialog / RunActivityFeed / DirectorPendingCard / RunVolumeReview / 分卷导航。
 * 状态与接口调用全部在页面级 useWholeBook store；本组件持有纯 UI 状态
 * （试写末章输入、取消确认框、重启/切换模式的开合与选择、活动页签来自 store）。
 */
import { computed, ref } from 'vue'
import { Ban, BookOpen, ClipboardCheck, Pause, Play, RefreshCw, RotateCcw, ScrollText } from 'lucide-vue-next'
import { Badge, Button, Input, Textarea } from '@/components/ui'
import {
  RUN_STATUS_LABEL,
  RUN_WAITING_LABEL,
  useWholeBook,
} from '@/composables/useWholeBookStore'
import type { BookExecutionMode, CreationMode } from '@/api/wholeBook'
import RunChapters from './RunChapters.vue'
import RunActivityFeed from './RunActivityFeed.vue'
import PendingGate from './PendingGate.vue'

const store = useWholeBook()
const {
  run, runLoading, runBusy, runActions, activity, planMatches,
  awaitingTrial, pendingRequest, pendingProposal, rewrite, review, reviewBusy,
  planVolumes, nextSegment, planExhausted, reconnecting,
  progress, progressPercent, currentLine, recentEvent,
} = store

const busy = (name: typeof runBusy.value) => runBusy.value === name
const can = (action: string) => runActions.value.includes(action)
const isCancelled = computed(() => run.value?.run.status === 'CANCELLED')
const canSwitchRun = computed(() => {
  const current = run.value?.run
  return !!current && (current.status === 'READY' || current.status === 'PAUSED') && !current.successorRunId
})
const attentionChapter = computed(() => run.value?.chapters.find((c) => c.status === 'NEEDS_ATTENTION') ?? null)

/* ---------------- 启动表单（无任务） ---------------- */

const trialEnabled = ref(true)
const executionMode = ref<BookExecutionMode>('WORKFLOW')
/** 质量档：后端章内 L2 适配完成前只有 STANDARD 可选 */
const qualityOptions: Array<{ value: CreationMode; label: string; ready: boolean }> = [
  { value: 'STANDARD', label: '标准', ready: true },
  { value: 'FAST', label: '快速', ready: false },
  { value: 'REFINED', label: '精修', ready: false },
  { value: 'PRECISE', label: '精确定稿', ready: false },
]

function submitCreate() {
  void store.createRun({
    trialEnabled: trialEnabled.value,
    executionMode: executionMode.value,
    mode: 'STANDARD',
  })
}

/* ---------------- 试写确认 / 任务操作 ---------------- */

const trialEnd = ref('')

function confirmScope() {
  void store.resumeRun(Number(trialEnd.value) || undefined)
}

/* ---------------- 取消确认与模式切换 ---------------- */

const cancelConfirmOpen = ref(false)
const restartMode = ref<BookExecutionMode>('WORKFLOW')
const switchOpen = ref(false)
const switchMode = ref<BookExecutionMode>('AUTONOMOUS')

function openSwitchRun() {
  const current = run.value?.run.policy?.executionMode as BookExecutionMode | undefined
  switchMode.value = current === 'AUTONOMOUS' ? 'WORKFLOW' : 'AUTONOMOUS'
  switchOpen.value = true
}

/* ---------------- 卷末审查 / 分卷导航 ---------------- */

const reviewStatusLabel: Record<string, string> = { GENERATING: '审查中', DONE: '已完成', FAILED: '失败' }
const reviewKindLabel: Record<string, string> = {
  CONFLICT: '跨章冲突', FORESHADOW: '伏笔', CHARACTER_ARC: '人物弧光', TIMELINE: '时间线',
  PLAN_DEVIATION: '计划偏差', CONTINUITY_MISSING: '连续性缺失', OTHER: '其他',
}
const showReviewBox = computed(() => can('review') || !!review.value)

function jumpToVolume(volume: { startOrdinal?: number | null }) {
  if (volume.startOrdinal == null) return
  document.querySelector(`[data-run-chapter-ordinal="${volume.startOrdinal}"]`)
    ?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
}

function confirmRewriteClick() {
  void store.confirmRewrite()
}
</script>

<template>
  <div class="space-y-4" data-run-panel>
    <!-- 初始加载 -->
    <p v-if="runLoading && !run" class="py-6 text-center text-sm text-ink-secondary" data-run-loading>
      正在恢复整书任务…
    </p>

    <!-- 无任务：从确认规划创建 -->
    <section v-else-if="!run" aria-label="启动整书任务" data-run-start>
      <p class="text-sm leading-6 text-ink-secondary">规划已确认，可启动整书任务连续生成剩余章节。</p>

      <fieldset class="mt-4">
        <legend class="text-xs font-semibold text-ink">执行模式</legend>
        <label class="mt-2 flex items-start gap-2 rounded border border-mist-line bg-paper-surface/60 px-3 py-2">
          <input
            v-model="executionMode"
            type="radio"
            value="WORKFLOW"
            data-execution-mode-workflow
          />
          <span class="text-xs leading-5 text-ink-secondary">
            工作流
            <span class="block text-caption text-ink-tertiary">固定流程按章推进，稳定可预期</span>
          </span>
        </label>
        <label class="mt-1.5 flex items-start gap-2 rounded border border-mist-line bg-paper-surface/60 px-3 py-2">
          <input
            v-model="executionMode"
            type="radio"
            value="AUTONOMOUS"
            data-execution-mode-autonomous
          />
          <span class="text-xs leading-5 text-ink-secondary">
            自主导演
            <span class="block text-caption text-ink-tertiary">导演按任务黑板选择动作（问询/提案/重写），费用与决策次数可见；需后端开启自主创作</span>
          </span>
        </label>
      </fieldset>

      <fieldset class="mt-3">
        <legend class="text-xs font-semibold text-ink">质量档</legend>
        <div class="mt-2 flex flex-wrap gap-1.5">
          <label
            v-for="option in qualityOptions"
            :key="option.value"
            :class="[
              'flex items-center gap-1.5 rounded border px-2.5 py-1.5 text-xs transition-colors',
              option.ready
                ? 'cursor-pointer border-mist-line text-ink-secondary hover:border-ink-indigo/40'
                : 'cursor-not-allowed border-dashed border-mist-line text-ink-tertiary',
            ]"
          >
            <input type="radio" :value="option.value" :disabled="!option.ready" :data-quality-mode="option.value" />
            {{ option.label }}
            <span v-if="!option.ready" class="text-caption">待接入</span>
          </label>
        </div>
      </fieldset>

      <label class="mt-3 flex items-start gap-2 rounded border border-mist-line bg-paper-surface/60 px-3 py-2">
        <input v-model="trialEnabled" type="checkbox" class="mt-0.5" data-trial-enabled />
        <span class="text-xs leading-5 text-ink-secondary">
          先试写第一章
          <span class="block text-caption text-ink-tertiary">任务先生成首章候选，你确认后继续剩余章节（推荐）</span>
        </span>
      </label>

      <Button class="mt-4 w-full" variant="default" :loading="busy('creating')" data-create-run @click="submitCreate">
        <BookOpen class="size-4" />
        启动整书任务
      </Button>
    </section>

    <template v-else>
      <!-- 状态头 -->
      <header class="flex flex-wrap items-center gap-2" data-run-header>
        <Badge>{{ RUN_STATUS_LABEL[run.run.status] ?? run.run.status }}</Badge>
        <span v-if="run.run.waitingReason" class="text-xs text-ink-secondary" data-run-waiting>
          {{ RUN_WAITING_LABEL[run.run.waitingReason] ?? run.run.waitingReason }}
        </span>
        <span class="text-xs text-ink-secondary">
          第 {{ run.run.startOrdinal }}–{{ run.run.endOrdinal }} 章 · 已用 {{ run.usage.usedTokens }} tokens
        </span>
        <span v-if="reconnecting" class="inline-flex items-center gap-1 text-caption text-amber-700" data-run-reconnecting>
          <RefreshCw class="size-3 animate-spin" />
          网络不稳，自动重连中
        </span>
        <span v-if="!planMatches" class="text-caption text-cinnabar">规划已派生新版本，本任务基于旧确认版</span>
        <span v-if="run.run.detail" class="w-full text-xs text-cinnabar">{{ run.run.detail }}</span>
      </header>

      <!-- 当前进度：现在在做什么 + 已采用/规划 -->
      <section class="rounded border border-mist-line bg-paper/60 p-3" aria-label="当前进度" data-run-progress>
        <div class="flex flex-wrap items-center gap-2">
          <div class="min-w-0 flex-1">
            <p class="text-xs font-semibold text-ink">{{ currentLine }}</p>
            <p class="mt-0.5 text-caption text-ink-tertiary">
              <template v-if="activity?.current?.node">角色 {{ activity.current.node }} · </template>
              <template v-if="activity?.current?.activeModelCall">模型调用中 · </template>
              已用 {{ run.usage.usedTokens }} tokens
            </p>
          </div>
          <span class="text-xs text-ink-secondary" data-run-progress-count>
            已采用 {{ progress.adopted }} / 规划 {{ progress.total }} 章
          </span>
        </div>
        <div class="mt-2 h-1.5 overflow-hidden rounded-full bg-mist-line/50" data-run-progress-bar>
          <div class="h-full rounded-full bg-cinnabar transition-[width]" :style="{ width: `${progressPercent}%` }" />
        </div>
        <p v-if="recentEvent" class="mt-1.5 truncate text-caption text-ink-secondary" data-run-last-action>
          最近动作：{{ recentEvent.label }}
          <template v-if="recentEvent.chapterOrdinal"> · 第 {{ recentEvent.chapterOrdinal }} 章</template>
        </p>
      </section>

      <!-- 待处理卡点（作者问询 / 重写授权 / 规划提案） -->
      <section v-if="pendingRequest || pendingProposal" class="space-y-2" aria-label="待处理卡点" data-run-pending>
        <h4 class="text-xs font-semibold text-ink">待处理卡点</h4>
        <PendingGate
          :request="pendingRequest"
          :proposal="pendingProposal"
          :busy="busy('pending')"
          :answer="store.answerRequest"
          :decision="store.decideRequest"
          :resolve-proposal="store.resolveProposal"
        />
      </section>

      <!-- 试写确认 -->
      <section
        v-if="awaitingTrial"
        class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3"
        aria-label="试写确认"
        data-trial-confirm
      >
        <h4 class="text-xs font-semibold text-ink">首章试写已生成，请确认后继续</h4>
        <p class="mt-1 text-xs leading-5 text-ink-secondary">
          可先在下方章节列表审阅首章候选；确认后按规划范围继续，或指定末章缩减任务。
        </p>
        <div class="mt-3 flex flex-wrap items-center gap-2">
          <div class="flex items-center gap-1">
            <Input v-model="trialEnd" class="h-7 w-20" inputmode="numeric" placeholder="末章" data-trial-end />
            <Button variant="outline" size="sm" :disabled="!trialEnd" :loading="busy('resuming')" data-trial-confirm-scope @click="confirmScope">
              缩减到该章
            </Button>
          </div>
          <Button variant="default" size="sm" :loading="busy('resuming')" data-trial-confirm-all @click="store.resumeRun()">
            <Play class="size-3.5" />
            确认继续全范围
          </Button>
          <Button variant="ghost" size="sm" :loading="busy('pausing')" data-trial-pause @click="store.pauseRun()">
            <Pause class="size-3.5" />
            暂停
          </Button>
        </div>
      </section>

      <!-- 任务操作 -->
      <div v-if="can('pause') || can('resume') || can('cancel') || can('retry-step') || canSwitchRun" class="flex flex-wrap gap-2" data-run-actions>
        <Button v-if="can('pause')" variant="outline" size="sm" :loading="busy('pausing')" data-run-pause @click="store.pauseRun()">
          <Pause class="size-3.5" />
          暂停任务
        </Button>
        <Button v-if="can('resume') && !awaitingTrial" variant="outline" size="sm" :loading="busy('resuming')" data-run-resume @click="store.resumeRun()">
          <Play class="size-3.5" />
          继续任务
        </Button>
        <Button
          v-if="can('retry-step') && attentionChapter"
          variant="outline"
          size="sm"
          :loading="busy('retrying')"
          data-run-retry-step
          @click="store.retryStep(attentionChapter)"
        >
          <RotateCcw class="size-3.5" />
          重试失败章
        </Button>
        <Button v-if="canSwitchRun && !switchOpen" variant="outline" size="sm" data-switch-open @click="openSwitchRun">
          <ScrollText class="size-3.5" />
          切换模式继续
        </Button>
        <Button v-if="can('cancel')" variant="ghost" size="sm" :loading="busy('cancelling')" data-run-cancel @click="cancelConfirmOpen = true">
          <Ban class="size-3.5" />
          取消任务
        </Button>
      </div>

      <!-- 取消确认：取消为终结态，未确认不调接口 -->
      <section v-if="cancelConfirmOpen" class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-cancel-dialog>
        <h4 class="text-xs font-semibold text-ink">确认取消整书任务？</h4>
        <p class="mt-1 text-xs leading-5 text-ink-secondary">
          取消后不可恢复：未交付与未就绪的章节会作废，已采用的正文保留。之后可在当前确认规划上重新启动。
        </p>
        <div class="mt-2 flex justify-end gap-2">
          <Button variant="ghost" size="sm" data-cancel-dismiss @click="cancelConfirmOpen = false">继续任务</Button>
          <Button
            variant="default"
            size="sm"
            :loading="busy('cancelling')"
            data-cancel-confirm
            @click="store.cancelRun().then(() => (cancelConfirmOpen = false))"
          >
            确认取消
          </Button>
        </div>
      </section>

      <!-- 已取消：给出基于当前确认规划的重启出口 -->
      <section v-if="isCancelled" class="rounded border border-mist-line bg-paper/60 p-3" data-run-cancelled>
        <h4 class="text-xs font-semibold text-ink">任务已取消</h4>
        <p class="mt-1 text-xs leading-5 text-ink-secondary">
          已取消任务不可恢复，未交付章节已作废；已采用的正文保留。
        </p>
        <div class="mt-2 flex flex-wrap items-center gap-3">
          <label class="flex items-center gap-1.5 text-xs text-ink-secondary">
            <input v-model="restartMode" type="radio" value="WORKFLOW" data-restart-mode-workflow />
            工作流（逐章推进，默认）
          </label>
          <label class="flex items-center gap-1.5 text-xs text-ink-secondary">
            <input v-model="restartMode" type="radio" value="AUTONOMOUS" data-restart-mode-autonomous />
            自主导演
          </label>
        </div>
        <Button class="mt-2 w-full" variant="default" :loading="busy('creating')" data-restart-run @click="store.restartRun(restartMode)">
          <RefreshCw class="size-4" />
          基于当前确认规划重新启动
        </Button>
      </section>

      <!-- 章末模式切换：创建后继并复用已采用前缀 -->
      <section v-if="canSwitchRun && switchOpen" class="rounded border border-mist-line bg-paper/60 p-3" data-switch-run>
        <p class="text-xs leading-5 text-ink-secondary">
          为剩余章节创建后继任务：已采用章节复用，新起点由后端按正文前缀重算；来源任务将归档为已取代。
        </p>
        <div class="mt-2 flex flex-wrap gap-3">
          <label class="flex items-center gap-1.5 text-xs text-ink-secondary">
            <input v-model="switchMode" type="radio" value="WORKFLOW" data-switch-mode-workflow />
            工作流
          </label>
          <label class="flex items-center gap-1.5 text-xs text-ink-secondary">
            <input v-model="switchMode" type="radio" value="AUTONOMOUS" data-switch-mode-autonomous />
            自主导演
          </label>
        </div>
        <div class="mt-2 flex flex-wrap gap-2">
          <Button size="sm" variant="default" :loading="busy('creating')" data-switch-confirm @click="store.switchRunMode(switchMode).then(() => (switchOpen = false))">
            确认切换
          </Button>
          <Button size="sm" variant="ghost" @click="switchOpen = false">取消</Button>
        </div>
      </section>

      <!-- 卷末审查（L5） -->
      <section v-if="showReviewBox" class="rounded border border-mist-line bg-paper/60 p-3" aria-label="卷末审查" data-volume-review>
        <div class="flex flex-wrap items-center gap-2">
          <h4 class="text-xs font-semibold text-ink">卷末审查</h4>
          <Badge v-if="review" variant="outline" data-review-status>
            第 {{ review.version }} 版 · {{ reviewStatusLabel[review.status] ?? review.status }}
          </Badge>
          <Button
            v-if="can('review') && review?.status !== 'GENERATING'"
            class="ml-auto"
            variant="outline"
            size="sm"
            :loading="reviewBusy"
            data-review-create
            @click="store.createReview()"
          >
            <ClipboardCheck class="size-3.5" />
            发起卷末审查
          </Button>
        </div>
        <p v-if="review?.status === 'GENERATING'" class="mt-2 text-xs text-ink-secondary">审查进行中，完成后自动刷新…</p>
        <p v-else-if="review?.status === 'FAILED'" class="mt-2 text-xs text-cinnabar" data-review-failed>
          审查失败：{{ review.failureReason }}
        </p>
        <template v-else-if="review?.report">
          <p v-if="review.report.summary" class="mt-2 text-xs leading-5 text-ink-secondary" data-review-summary>
            {{ review.report.summary }}
          </p>
          <p class="mt-1 text-caption text-ink-tertiary">
            阻断 {{ review.report.blockingCount }} · 警告 {{ review.report.warningCount }} · 提示 {{ review.report.infoCount }}
          </p>
          <ul v-if="store.reviewIssues.value.length" class="mt-2 space-y-1.5" data-review-issues>
            <li v-for="(issue, index) in store.reviewIssues.value" :key="index" class="rounded border border-mist-line bg-paper px-2 py-1.5">
              <div class="flex flex-wrap items-center gap-1.5">
                <Badge variant="outline" :class="issue.severity === 'BLOCKING' ? 'text-cinnabar' : ''">
                  {{ issue.severity === 'BLOCKING' ? '阻断' : issue.severity === 'WARNING' ? '警告' : '提示' }}
                </Badge>
                <span class="text-xs font-semibold text-cinnabar">第 {{ issue.chapterOrdinal }} 章</span>
                <span class="text-caption text-ink-secondary">
                  {{ reviewKindLabel[issue.kind] ?? issue.kind }}
                  <template v-if="issue.relatedOrdinals?.length"> · 关联第 {{ issue.relatedOrdinals.join('、') }} 章</template>
                </span>
                <span class="text-caption text-ink-tertiary">{{ issue.source === 'DETERMINISTIC' ? '确定性预检' : '模型审查' }}</span>
              </div>
              <p class="mt-0.5 text-xs leading-5 text-ink-secondary">{{ issue.description }}</p>
              <blockquote v-if="issue.quote" class="mt-1 border-l-2 border-mist-line pl-2 text-xs leading-5 text-ink-secondary">
                「{{ issue.quote }}」<span v-if="!issue.quoteVerified" class="text-ink-tertiary">（引文未核实）</span>
              </blockquote>
            </li>
          </ul>
          <p v-else class="mt-2 text-xs text-ink-secondary">未发现问题。</p>
        </template>
        <p v-else class="mt-2 text-xs text-ink-secondary">
          章节就绪后可发起卷末审查：检查跨章冲突、伏笔回收、时间线与计划偏差。
        </p>
      </section>

      <!-- 分卷导航与继续生成 -->
      <section v-if="planVolumes?.length || nextSegment || planExhausted" aria-label="分卷导航" data-volume-nav>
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
        <Button v-if="nextSegment" class="mt-2 w-full" variant="outline" :loading="busy('creating')" data-next-volume @click="store.startNextSegment()">
          继续生成第 {{ nextSegment.start }}–{{ nextSegment.end }} 章
        </Button>
        <slot name="extend-plan">
          <Button v-if="planExhausted" class="mt-2 w-full" variant="outline" data-plan-exhausted>
            规划已写完 · 到上方扩展规划续写
          </Button>
        </slot>
      </section>

      <!-- 章节进度列表 + 采用 + 审阅 -->
      <RunChapters />

      <!-- 活动过程：阶段 / 工具 / 决策 / 正典 / 结算 -->
      <RunActivityFeed />

      <!-- 换版重写：reason 必填，先查影响再确认 -->
      <div v-if="rewrite.chapterKey" class="rounded border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-rewrite-dialog>
        <h4 class="text-xs font-semibold text-ink">换版重写第 {{ rewrite.ordinal }} 章</h4>
        <p v-if="rewrite.loaded" class="mt-1 text-xs leading-5 text-ink-secondary">
          重写将作废之后的 {{ rewrite.laterCount }} 个候选章节卡，后章基于新稿重新生成。
        </p>
        <ul v-if="rewrite.evidence.length" class="mt-1 space-y-0.5 text-caption leading-4 text-ink-secondary" data-rewrite-evidence>
          <li v-for="item in rewrite.evidence" :key="`${item.ordinal}-${item.reason}`">
            第 {{ item.ordinal }} 章：{{ item.reason }}
          </li>
        </ul>
        <p v-else-if="rewrite.loaded && rewrite.conservative" class="mt-1 text-caption text-ink-tertiary">
          暂无依赖证据，按保守范围失效。
        </p>
        <Textarea
          v-model="rewrite.reason"
          class="mt-2"
          :rows="2"
          placeholder="重写方向与反馈（如：节奏太拖，直接从冲突爆发写起）"
          data-rewrite-reason
        />
        <div class="mt-2 flex justify-end gap-2">
          <Button variant="ghost" size="sm" @click="store.cancelRewrite()">取消</Button>
          <Button
            variant="outline"
            size="sm"
            :disabled="!rewrite.reason.trim()"
            :loading="busy('retrying')"
            data-rewrite-confirm
            @click="confirmRewriteClick"
          >
            确认重写
          </Button>
        </div>
      </div>
    </template>
  </div>
</template>
