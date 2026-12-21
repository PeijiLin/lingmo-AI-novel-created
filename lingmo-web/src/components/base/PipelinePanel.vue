<script setup lang="ts">
/**
 * 四档流水线面板（规范 4.2 创作工作台核心交互）
 * 模式选择 → 同步/异步通道 → 动作（续写/润色/审校）→ 阶段进度墨线 → token 用量
 */
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { Play, Square, Sparkles, Layers, GitCompareArrows, TriangleAlert, Zap, ListTree } from 'lucide-vue-next'
import { Badge, Button, FormField, Input, SegmentedControl, Select } from '@/components/ui'
import PipelineScroll from './PipelineScroll.vue'
import InkTrace from './InkTrace.vue'
import ReviewInk from './ReviewInk.vue'
import DraftCompare from './DraftCompare.vue'
import DecisionCard from '@/components/wholebook/DecisionCard.vue'
import DialogueComposer from '@/components/wholebook/DialogueComposer.vue'
import { queryDrafts } from '@/api/pipeline'
import { buildChapterDecisionRequest, buildChapterDirective } from '@/utils/chapterHitl'
import type { DecisionSubmitPayload } from '@/composables/dialogueTypes'
import { listMyModelConfigs } from '@/api/user'
import type { UserModelConfigVo } from '@/api/types'
import { cn } from '@/utils/cn'
import { resolveRunMode, stageNames } from '@/utils/pipelineScroll'
import { classifyAiError, type AiErrorClass } from '@/utils/aiError'
import type { CreationMode } from '@/api/types'
import type { AiAction, AiRunState, RunChannel, VermilionNote } from '@/composables/useAiCreation'
import VermilionNoteCard, { type NoteDiffInfo } from './VermilionNote.vue'

const props = defineProps<{
  state: AiRunState
  /** 润色/审校是否可用（依赖选区） */
  hasSelection: boolean
  /** 朱批列表：提供常驻的采纳/放弃入口，避免只在稿纸边际可见 */
  notes?: VermilionNote[]
  /** 每枚朱批的对照信息（当前内容 vs AI 建议）；不提供则不显示对照入口 */
  diffFor?: (note: VermilionNote) => NoteDiffInfo | null
  /** 提交作者判断：把选项/聊天合成 authorDirective 后发起一次新修订 */
  revise?: (authorDirective: string) => Promise<boolean> | boolean
}>()

const mode = defineModel<CreationMode>('mode', { required: true })
const maxRewriteRounds = defineModel<string>('maxRewriteRounds', { required: true })
const channel = defineModel<RunChannel>('channel', { required: true })
const action = defineModel<AiAction>('action', { required: true })
/** 常规写作参数：不传则后端字数/视角规则静默 */
const targetWordCount = defineModel<string>('targetWordCount', { required: true })
const pov = defineModel<string>('pov', { required: true })

const emit = defineEmits<{
  run: [action: AiAction, forceMode?: CreationMode]
  abort: []
  adoptDraft: [text: string]
  adoptNote: [id: number]
  dismissNote: [id: number]
  locateNote: [id: number]
  revise: [authorDirective: string]
}>()

const pendingNotes = computed(() =>
  (props.notes ?? []).filter((n) => n.status === 'streaming' || n.status === 'ready'),
)

/* 运行中每秒刷新本地时钟，显示当前阶段已等待时长（自最近事件起算，零协议成本） */
const nowTick = ref(Date.now())
let waitTimer: ReturnType<typeof setInterval> | null = null
watch(
  () => props.state.running,
  (running) => {
    if (running && waitTimer === null) {
      nowTick.value = Date.now()
      waitTimer = setInterval(() => {
        nowTick.value = Date.now()
      }, 1000)
    } else if (!running && waitTimer !== null) {
      clearInterval(waitTimer)
      waitTimer = null
    }
  },
  { immediate: true },
)
onUnmounted(() => {
  if (waitTimer !== null) clearInterval(waitTimer)
})
const waitSeconds = computed(() =>
  props.state.running && props.state.lastEventAt
    ? Math.max(0, Math.floor((nowTick.value - props.state.lastEventAt) / 1000))
    : null,
)

/* ---------------- 错误分类（QA #06：等待建议 + 降级 FAST 重试） ---------------- */

const errorClass = computed<AiErrorClass | null>(() =>
  props.state.error ? classifyAiError(props.state.error) : null,
)

/** 限流/超时且当前不是 FAST：给一条「降档重跑」的活路（审校强制 REFINED+，不参与降档） */
const canFastRetry = computed(() => {
  const cls = errorClass.value
  return (
    !!cls &&
    (cls.code === 'rate_limited' || cls.code === 'timeout') &&
    !props.state.running &&
    action.value !== '审校' &&
    mode.value !== 'FAST'
  )
})

const drafts = ref<Array<{ variant?: number; text?: string; tokens?: number; rejected?: boolean }>>([])
const draftWinner = ref<string | null>(null)

/** 步骤轨迹（agent 事件）：无事件时不出现入口，避免空壳 */
const traceOpen = ref(false)
const traceEntries = computed(() => props.state.trace ?? [])

interface ModeOption {
  value: CreationMode
  name: string
  tag: string
  desc: string
}

const modeOptions: ModeOption[] = [
  { value: 'FAST', name: '快笔', tag: 'FAST', desc: '单链路直写，最快出稿' },
  { value: 'STANDARD', name: '稳稿', tag: 'STANDARD', desc: '写作 + 审校回路，最多重写 N 轮' },
  { value: 'REFINED', name: '精修', tag: 'REFINED', desc: '立纲 → 落笔 → 审校 → 润色' },
  { value: 'PRECISE', name: '极致', tag: 'PRECISE', desc: '双稿并行择优，最慢最重' },
]

const canRun = computed(() => {
  if (props.state.running) return false
  if (action.value === '润色' && !props.hasSelection) return false
  return true
})

const actionOptions = [
  { label: '续写', value: '续写' },
  { label: '润色', value: '润色' },
  { label: '审校', value: '审校' },
]

function setAction(value: string) {
  action.value = value as AiAction
}

const actionHint = computed(() => {
  if (action.value === '续写') return 'AI 在本章末尾续写，产出一枚「续写」朱批'
  if (action.value === '润色') return props.hasSelection ? '润色当前选中文字，采纳后替换选区' : '请先在稿纸上选中要润色的文字'
  return '深度审校本章（强制 REFINED 及以上），产出修订朱批'
})

/** 审校强制 REFINED+：本地即时校正显示 */
const effectiveMode = computed<CreationMode>(() => {
  if (action.value === '审校' && (mode.value === 'FAST' || mode.value === 'STANDARD')) return 'REFINED'
  return mode.value
})

/** 卷轴显示本次运行的真实档位，不被事后改选的选择覆盖。 */
const hasRun = computed(
  () => props.state.stages.length > 0 || props.state.taskId != null,
)
const displayMode = computed(() =>
  resolveRunMode(props.state.mode ?? null, effectiveMode.value, hasRun.value),
)

/** PRECISE 运行结束后按 taskId 拉取甲乙稿；其他档位不请求 */
watch(
  [() => props.state.taskId, () => props.state.running, effectiveMode],
  async ([taskId, running, currentMode]) => {
    if (running || !taskId || currentMode !== 'PRECISE') {
      drafts.value = []
      return
    }
    try {
      const result = await queryDrafts(taskId)
      drafts.value = result.drafts ?? []
      draftWinner.value = result.winner ?? null
    } catch {
      drafts.value = []
    }
  },
  { immediate: true },
)

function pickMode(value: CreationMode) {
  mode.value = value
}

/* ---------------- 作者判断 HITL：只消费真实审校结果 ---------------- */

const chapterDecision = computed(() =>
  props.state.review
    ? buildChapterDecisionRequest(props.state.review, props.state.taskId)
    : null,
)
const hitlBusy = ref(false)

/** 决策卡提交：选项+补充 → authorDirective → 新起一次稳稿修订 */
async function submitChapterDecision(payload: DecisionSubmitPayload): Promise<boolean> {
  if (!chapterDecision.value || !props.revise) return false
  const directive = buildChapterDirective(chapterDecision.value, payload)
  if (!directive) return false
  hitlBusy.value = true
  try {
    return await props.revise(directive)
  } finally {
    hitlBusy.value = false
  }
}

/** 聊天输入：无选项也允许作者直接写判断 */
async function sendChapterMessage(text: string): Promise<boolean> {
  return submitChapterDecision({ replyType: 'ANSWER', text, optionId: null })
}

/* ---------------- 本档模型来源提示（自配则显示模型名，否则平台默认；拉取失败静默不渲染） ---------------- */

const modelConfigs = ref<UserModelConfigVo[] | null>(null)

onMounted(async () => {
  try {
    modelConfigs.value = await listMyModelConfigs()
  } catch {
    modelConfigs.value = null
  }
})

const modelSourceHint = computed(() => {
  if (!modelConfigs.value) return null
  const current = modelConfigs.value.find((c) => c.tier === effectiveMode.value)
  return current?.configured
    ? `本档使用自定义模型：${current.model || '已配置'}`
    : '本档使用平台默认模型（可在个人主页配置自己的 API）'
})
</script>

<template>
  <div class="flex h-full min-h-0 flex-col overflow-y-auto px-4 pb-6">
    <!-- 四档模式 -->
    <section aria-label="创作模式">
      <h3 class="font-book text-sm font-semibold text-ink">创作模式</h3>
      <div class="mt-2 grid grid-cols-2 gap-1.5">
        <button
          v-for="opt in modeOptions"
          :key="opt.value"
          type="button"
          :class="cn(
            'rounded-md border px-2.5 py-2 text-left transition-all duration-150 ease-[var(--ease-paper)]',
            'focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
            effectiveMode === opt.value
              ? 'border-cinnabar/40 bg-cinnabar-wash shadow-card'
              : 'border-mist-line bg-paper-surface hover:border-ink-indigo/30',
          )"
          :aria-pressed="effectiveMode === opt.value"
          @click="pickMode(opt.value)"
        >
          <span class="flex items-center gap-1.5">
            <span :class="cn('font-book text-[13px] font-semibold', effectiveMode === opt.value ? 'text-cinnabar' : 'text-ink')">
              {{ opt.name }}
            </span>
            <span class="text-caption tracking-wide text-ink-tertiary">{{ opt.tag }}</span>
          </span>
          <span class="mt-0.5 block text-caption leading-4 text-ink-secondary">{{ opt.desc }}</span>
        </button>
      </div>
      <p v-if="modelSourceHint" class="mt-2 text-caption leading-4 text-ink-tertiary" data-model-source-hint>
        {{ modelSourceHint }}
      </p>
    </section>

    <!-- 参数 -->
    <section class="mt-3" aria-label="流水线参数">
      <div class="flex items-center gap-2">
        <label class="shrink-0 text-xs text-ink-secondary" for="rounds">重写上限</label>
        <Select
          v-model="maxRewriteRounds"
          width-class="w-24"
          :options="[
            { label: '1 轮', value: '1' },
            { label: '2 轮', value: '2' },
            { label: '3 轮', value: '3' },
          ]"
          :disabled="effectiveMode === 'FAST'"
        />
        <label class="ml-auto flex items-center gap-1.5 text-xs text-ink-secondary">
          <input v-model="channel" type="radio" value="sync" class="accent-ink-indigo" name="channel" />
          流式
          <input v-model="channel" type="radio" value="async" class="ml-1.5 accent-ink-indigo" name="channel" />
          整章任务
        </label>
      </div>
      <div class="mt-2 grid grid-cols-2 gap-2">
        <FormField v-slot="field" label="目标字数">
          <Input :id="field.id" v-model="targetWordCount" inputmode="numeric" placeholder="不限（正整数）" />
        </FormField>
        <FormField v-slot="field" label="叙事视角">
          <Input :id="field.id" v-model="pov" placeholder="如：第一人称" maxlength="40" />
        </FormField>
      </div>
    </section>

    <!-- 动作 -->
    <section class="mt-3" aria-label="创作动作">
      <SegmentedControl
        :model-value="action"
        :options="actionOptions"
        aria-label="创作动作"
        size="sm"
        class="flex w-full"
        @update:model-value="setAction"
      />
      <p class="mt-1.5 text-caption leading-4 text-ink-secondary">{{ actionHint }}</p>
    </section>

    <!-- 运行 / 中止 -->
    <div class="mt-3 flex items-center gap-2">
      <Button v-if="!state.running" variant="outline" class="flex-1" :disabled="!canRun" @click="emit('run', action)">
        <Play class="size-3.5" />
        {{ channel === 'async' ? '提交整章任务' : '开始' }}{{ action }}
      </Button>
      <Button v-else variant="outline" class="flex-1" @click="emit('abort')">
        <Square class="size-3.5" />
        中止
      </Button>
    </div>

    <!-- 创作卷轴：横向墨线（回锋 / 断笔 / 墨尽 / 中止各有墨语） -->
    <section v-if="state.stages.length > 0 || state.running" class="mt-4" aria-label="流水线进度">
      <h3 class="flex items-center gap-2 font-book text-sm font-semibold text-ink">
        流水线
        <Badge v-if="state.running" variant="default">
          <Sparkles class="size-3" />
          执行中
        </Badge>
        <Badge v-else-if="state.taskStatus" variant="outline">{{ state.taskStatus }}</Badge>
        <Badge v-if="state.running && state.resumePartial" variant="outline">断点续写中</Badge>
        <span v-if="waitSeconds !== null" class="text-caption font-normal text-ink-tertiary">
          {{ stageNames[state.currentStage?.code ?? ''] ?? state.currentStage?.code }} · 已等待 {{ waitSeconds }}s
        </span>
      </h3>

      <div class="mt-3">
        <PipelineScroll
          :mode="displayMode"
          :stages="state.stages"
          :current-stage="state.currentStage"
          :running="state.running"
          :error="state.error"
          :degraded="state.degraded"
          :aborted="state.aborted"
        />
      </div>

      <div v-if="traceEntries.length" class="mt-2" data-trace-entry-point>
        <Button
          variant="ghost"
          size="sm"
          data-trace-open
          :aria-expanded="traceOpen ? 'true' : 'false'"
          @click="traceOpen = !traceOpen"
        >
          <ListTree class="size-3.5" />
          查看笔路 · {{ traceEntries.length }} 步
        </Button>
        <!-- 未展开：最近 3 条紧凑笔路（样张 mini-trace），展开后看全部 -->
        <InkTrace
          v-if="!traceOpen"
          data-trace-preview
          class="mt-1.5"
          :entries="traceEntries.slice(-3)"
          :running="state.running"
          source="live"
          embedded
        />
        <InkTrace
          v-else
          class="mt-1.5"
          :entries="traceEntries"
          :running="state.running"
          source="live"
        />
      </div>

      <div v-if="state.review" class="mt-3">
        <ReviewInk :digest="state.review" />
      </div>

      <!-- 作者判断 HITL：真实审校结果 → 选项 + 聊天 → 新起一次稳稿修订 -->
      <section
        v-if="chapterDecision"
        class="mt-3 rounded-md border border-cinnabar-line/70 bg-paper-surface px-3 py-2.5"
        aria-label="作者判断"
        data-chapter-hitl
      >
        <DecisionCard
          :request="chapterDecision"
          :busy="hitlBusy"
          @submit="submitChapterDecision"
        />
        <DialogueComposer
          class="mt-2 border-t-0 px-0"
          :sending="hitlBusy"
          placeholder="写下你的修订判断，交给 AI 重新生成…"
          :send="sendChapterMessage"
        />
        <p class="mt-1 text-caption leading-4 text-ink-tertiary">
          提交后会新起一次「稳稿」修订；采纳朱批前正文不变。
        </p>
      </section>

      <div v-if="drafts.length" class="mt-3">
        <DraftCompare
          :drafts="drafts"
          :winner="draftWinner"
          @adopt="emit('adoptDraft', $event)"
        />
      </div>

      <section v-if="pendingNotes.length" class="mt-4" aria-label="待采纳朱批">
        <h3 class="font-book text-sm font-semibold text-ink">待采纳朱批（{{ pendingNotes.length }}）</h3>
        <div class="mt-2 space-y-2">
          <VermilionNoteCard
            v-for="note in pendingNotes"
            :key="note.id"
            :note="note"
            :diff="diffFor ? diffFor(note) : null"
            show-locate
            @adopt="emit('adoptNote', $event)"
            @dismiss="emit('dismissNote', $event)"
            @locate="emit('locateNote', $event)"
          />
        </div>
        <p class="mt-2 text-caption leading-4 text-ink-tertiary">先「定位」到落点、「对照」确认变更，再采纳；未采用的朱批不会写进章节。</p>
      </section>

      <!-- 异步任务态 -->
      <p v-if="state.channel === 'async' && state.taskId" class="mt-1 text-caption text-ink-secondary">
        任务 #{{ state.taskId }} · {{ state.taskStatus }}<span v-if="state.currentStage"> · {{ stageNames[state.currentStage.code] ?? state.currentStage.code }}</span>
      </p>

      <!-- 用量 -->
      <div v-if="state.usage" class="mt-2 flex flex-wrap items-center gap-1.5">
        <Badge variant="default"><Layers class="size-3" />{{ state.usage.totalTokens.toLocaleString() }} tokens</Badge>
        <Badge variant="outline">{{ (state.usage.elapsedMs / 1000).toFixed(1) }}s</Badge>
        <Badge v-if="state.usage.stages" variant="outline">{{ state.usage.stages }} 阶段</Badge>
      </div>

      <p v-if="hasRun" class="mt-1 text-caption text-ink-tertiary">本次运行档位：{{ displayMode }}</p>

      <p v-if="state.degraded" class="mt-2 flex items-center gap-1 text-caption text-cinnabar">
        <TriangleAlert class="size-3.5" />
        部分阶段降级完成（可能由限流或预算触发；产物仍可用，建议复核）
      </p>

      <p v-if="state.error" data-pipeline-error role="alert" class="mt-2 rounded-md bg-cinnabar-wash px-2.5 py-1.5 text-caption leading-4 text-cinnabar">
        {{ errorClass?.message ?? state.error }}<span v-if="errorClass?.waitSec">（建议等待约 {{ errorClass.waitSec }} 秒）</span>
      </p>
      <div v-if="state.error && !state.running" class="mt-2 flex items-center gap-2">
        <Button variant="outline" size="sm" @click="emit('run', action)">
          重试{{ action }}
        </Button>
        <Button
          v-if="canFastRetry"
          data-fast-retry
          variant="outline"
          size="sm"
          :title="'限流/超时场景改用 FAST 单链路直写，绕开多阶段调用'"
          @click="emit('run', action, 'FAST')"
        >
          <Zap class="size-3.5" />
          降级 FAST 重试
        </Button>
      </div>
    </section>

    <!-- 模式说明脚注 -->
    <p class="mt-auto pt-4 text-caption leading-4 text-ink-tertiary">
      <GitCompareArrows class="mb-0.5 mr-1 inline size-3" />
      四档即后端多智能体拓扑：FAST[Writer]、STANDARD[Writer→Critic 回路]、REFINED[Planner→Writer→Critic→Polisher]、PRECISE[双稿并行择优]。
    </p>
  </div>
</template>
