<script setup lang="ts">
/**
 * 右栏任务看板：
 * - 无任务：生成启动表单（RunStartForm）；
 * - 有任务：sticky 任务条（RunTaskStrip）+ 待处理卡点/试写确认/取消与切换/卷末审查/
 *   续写段 + 当前章单章工作台（ChapterWorkbench）+ 换版重写。
 * 状态与接口调用全部在页面级 useWholeBook store；本组件只持有纯 UI 开合状态。
 */
import { computed, ref } from 'vue'
import { Ban, Pause, Play, RefreshCw, RotateCcw, ScrollText } from 'lucide-vue-next'
import { Button, Input } from '@/components/ui'
import { useWholeBook } from '@/composables/useWholeBookStore'
import type { BookExecutionMode } from '@/api/wholeBook'
import RunStartForm from './RunStartForm.vue'
import RunTaskStrip from './RunTaskStrip.vue'
import ChapterWorkbench from './ChapterWorkbench.vue'
import PendingChecksCard from './PendingChecksCard.vue'
import RunVolumeReview from './RunVolumeReview.vue'
import RewriteDialog from './RewriteDialog.vue'

const emit = defineEmits<{ (e: 'locate'): void; (e: 'open-dialogue'): void }>()

const store = useWholeBook()
const {
  run, runLoading, runBusy, runActions, awaitingTrial,
  pendingRequest, pendingProposal, nextSegment, planExhausted,
  adoptionBlocked, blockingChapter, conflicts,
} = store

const busy = (name: typeof runBusy.value) => runBusy.value === name
const can = (action: string) => runActions.value.includes(action)
const isCancelled = computed(() => run.value?.run.status === 'CANCELLED')
const canSwitchRun = computed(() => {
  const current = run.value?.run
  return !!current && (current.status === 'READY' || current.status === 'PAUSED') && !current.successorRunId
})

/* ---------------- 试写确认 ---------------- */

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

/* ---------------- 联动：任务条卡点计数定位 / 卡点条去处理 ---------------- */

function locateChapter(ordinal: number) {
  if (!store.selectOrdinal(ordinal)) return
  emit('locate')
}

function handleBlocked() {
  const pending = document.querySelector<HTMLElement>('[data-run-pending]')
  if (!pending) return
  pending.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
  const focusable = pending.querySelector<HTMLElement>('textarea, input, select, button')
  ;(focusable ?? pending).focus({ preventScroll: true })
}

const blockingReason = computed(() => {
  const chapter = blockingChapter.value
  if (!chapter) return ''
  if (chapter.status === 'RUNNING') return '生成中，请等待完成'
  if (chapter.status === 'NEEDS_ATTENTION') return '需处理，可重试或换版重写'
  if (chapter.status === 'PENDING') return '排队中，请稍候'
  return chapter.failureReason || '状态异常'
})
</script>

<template>
  <div data-run-panel>
    <!-- 初始加载 -->
    <p v-if="runLoading && !run" class="py-6 text-center text-sm text-ink-secondary" data-run-loading>
      正在恢复整书任务…
    </p>

    <!-- 无任务：从确认规划创建 -->
    <div v-else-if="!run" class="mx-auto w-full max-w-[760px] px-4 pb-8 pt-3.5">
      <RunStartForm />
    </div>

    <template v-else>
      <!-- 右栏顶部 sticky 任务条 -->
      <RunTaskStrip
        :switch-open="switchOpen"
        @select-chapter="locateChapter"
        @open-switch="openSwitchRun"
        @open-cancel="cancelConfirmOpen = true"
      />

      <div class="mx-auto w-full max-w-[760px] space-y-4 px-4 pb-10 pt-3.5">
        <!-- 待处理卡点（作者问询 / 重写授权 / 规划提案） -->
        <section
          v-if="pendingRequest || pendingProposal"
          class="space-y-2"
          aria-label="待处理卡点"
          tabindex="-1"
          data-run-pending
        >
          <div class="flex items-center justify-between gap-2">
            <h4 class="text-xs font-semibold text-ink">待处理卡点</h4>
            <Button variant="ghost" size="sm" data-open-dialogue @click="emit('open-dialogue')">
              查看完整对话
            </Button>
          </div>
          <!-- 决策卡唯一入口在右栏「对话」页签（窄屏为底部 Sheet），主栏只做紧凑提示 -->
          <div class="rounded-md border border-cinnabar-line/70 bg-paper-surface p-3.5">
            <p v-if="pendingRequest?.intro" class="text-caption leading-5 text-ink-secondary">
              {{ pendingRequest.intro }}
            </p>
            <p v-if="pendingRequest" class="text-sm font-medium leading-6 text-ink">
              {{ pendingRequest.question }}
            </p>
            <template v-else-if="pendingProposal">
              <p class="text-sm font-medium leading-6 text-ink">规划变更提案</p>
              <p class="mt-0.5 text-caption leading-5 text-ink-secondary">理由：{{ pendingProposal.reason }}</p>
            </template>
            <Button class="mt-2.5" size="sm" data-open-dialogue-card @click="emit('open-dialogue')">
              去对话里选择
            </Button>
          </div>
        </section>

        <!-- 试写确认 -->
        <section
          v-if="awaitingTrial"
          class="rounded-lg border border-cinnabar-line bg-cinnabar-wash/50 p-3"
          aria-label="试写确认"
          data-trial-confirm
        >
          <h4 class="text-xs font-semibold text-ink">首章试写已生成，请确认后继续</h4>
          <p class="mt-1 text-xs leading-5 text-ink-secondary">
            可先在当前章工作台审阅首章候选；确认后按规划范围继续，或指定末章缩减任务。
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

        <!-- 取消确认：取消为终结态，未确认不调接口 -->
        <section v-if="cancelConfirmOpen" class="rounded-lg border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-cancel-dialog>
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
        <section v-if="isCancelled" class="rounded-lg border border-mist-line bg-paper-surface p-3" data-run-cancelled>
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
        <section v-if="canSwitchRun && switchOpen" class="rounded-lg border border-mist-line bg-paper-surface p-3" data-switch-run>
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

        <!-- 阻断提示：首个未采用章尚未就绪时，采用后续章节被阻塞 -->
        <div v-if="adoptionBlocked && blockingChapter" class="rounded-lg border border-cinnabar-line bg-cinnabar-wash/50 p-3" data-adoption-blocked>
          <h4 class="text-xs font-semibold text-cinnabar">第 {{ blockingChapter.ordinal }} 章尚未就绪，暂无法采用后续章节</h4>
          <p class="mt-1 text-caption leading-5 text-ink-secondary">
            采用须从首个未采用章节开始连续选择；请先处理第 {{ blockingChapter.ordinal }} 章（{{ blockingReason }}），就绪后即可连续采用。
          </p>
        </div>

        <!-- 采用冲突 -->
        <ul v-if="conflicts.length" class="space-y-1" data-adopt-conflicts>
          <li v-for="(conflict, index) in conflicts" :key="index" class="text-xs text-cinnabar">
            {{ conflict.ordinal ? `第 ${conflict.ordinal} 章：` : '' }}{{ conflict.message }}
          </li>
        </ul>

        <!-- 卷末审查（L5） -->
        <RunVolumeReview />

        <!-- 继续生成/规划已写完 -->
        <section v-if="nextSegment || planExhausted" class="rounded-lg border border-mist-line bg-paper-surface p-3" aria-label="继续生成">
          <Button v-if="nextSegment" class="w-full" variant="outline" :loading="busy('creating')" data-next-volume @click="store.startNextSegment()">
            继续生成第 {{ nextSegment.start }}–{{ nextSegment.end }} 章
          </Button>
          <slot name="extend-plan">
            <Button v-if="planExhausted" class="mt-2 w-full" variant="outline" data-plan-exhausted>
              规划已写完 · 到左栏扩展规划续写
            </Button>
          </slot>
        </section>

        <!-- 当前章单章工作台（一次只展开一章） -->
        <ChapterWorkbench @handle="handleBlocked" />

        <!-- 待裁定连续性汇总 -->
        <PendingChecksCard />

        <!-- 换版重写 -->
        <RewriteDialog />
      </div>
    </template>
  </div>
</template>
