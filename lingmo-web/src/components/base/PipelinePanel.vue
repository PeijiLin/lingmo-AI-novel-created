<script setup lang="ts">
/**
 * 四档流水线面板（Mira Copilot 双区重构）：
 * - 上区：可滚动 Reka UI Tabs（助手 | 朱批 N | 甲乙稿）；
 * - 下区：固定吸底 PipelineComposer（折叠参数 chip + 动作胶囊 + 指令输入框）。
 * 指令直接透传 authorDirective，完整保留用户所选 mode / maxRewriteRounds / action。
 */
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import {
  FileCheck2,
  GitCompareArrows,
  Layers,
  ListTree,
  PenLine,
  Sparkles,
  TriangleAlert,
  Wand2,
  Zap,
} from 'lucide-vue-next'
import { Badge, Button, Tabs, TabsList, TabsPane, TabsTrigger } from '@/components/ui'
import PipelineComposer from './PipelineComposer.vue'
import PipelineScroll from './PipelineScroll.vue'
import InkTrace from './InkTrace.vue'
import ReviewInk from './ReviewInk.vue'
import DraftCompare from './DraftCompare.vue'
import DecisionCard from '@/components/wholebook/DecisionCard.vue'
import { queryDrafts } from '@/api/pipeline'
import { buildChapterDecisionRequest, buildChapterDirective } from '@/utils/chapterHitl'
import type { DecisionSubmitPayload } from '@/composables/dialogueTypes'
import { listMyModelConfigs } from '@/api/user'
import type { CreationMode, UserModelConfigVo } from '@/api/types'
import { resolveRunMode, stageNames } from '@/utils/pipelineScroll'
import { classifyAiError, type AiErrorClass } from '@/utils/aiError'
import type { AiAction, AiRunState, RunChannel, VermilionNote } from '@/composables/useAiCreation'
import VermilionNoteCard, { type NoteDiffInfo } from './VermilionNote.vue'

const props = defineProps<{
  state: AiRunState
  /** 润色/审校是否可用（依赖选区） */
  hasSelection: boolean
  /** 当前选区字数（用于润色胶囊高亮） */
  selectionLength?: number
  /** 朱批列表：在「朱批」页签提供常驻的采纳/放弃/定位入口 */
  notes?: VermilionNote[]
  /** 每枚朱批的对照信息（当前内容 vs AI 建议）；不提供则不显示对照入口 */
  diffFor?: (note: VermilionNote) => NoteDiffInfo | null
  /** 提交作者判断：把选项点击合成 authorDirective 后发起一次新修订 */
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
  run: [action: AiAction, forceMode?: CreationMode, directive?: string]
  abort: []
  adoptDraft: [text: string]
  adoptNote: [id: number]
  dismissNote: [id: number]
  locateNote: [id: number]
  revise: [authorDirective: string]
}>()

type CopilotTab = 'assistant' | 'notes' | 'drafts'
const activeTab = ref<CopilotTab>('assistant')
const panelRootRef = ref<HTMLElement | null>(null)
const composerRef = ref<InstanceType<typeof PipelineComposer> | null>(null)
const activeNoteId = ref<number | null>(null)
let noteHighlightTimer: ReturnType<typeof setTimeout> | null = null
const directive = ref('')

function focusComposer() {
  void nextTick(() => composerRef.value?.focusDirective())
}

function openNotesTab(noteId?: number) {
  activeTab.value = 'notes'
  if (noteId == null) return
  activeNoteId.value = noteId
  if (noteHighlightTimer !== null) clearTimeout(noteHighlightTimer)
  noteHighlightTimer = setTimeout(() => {
    if (activeNoteId.value === noteId) activeNoteId.value = null
  }, 2400)
  void nextTick(() => {
    panelRootRef.value
      ?.querySelector<HTMLElement>(`[data-note-card-id="${noteId}"]`)
      ?.scrollIntoView?.({ block: 'nearest', behavior: 'smooth' })
  })
}

defineExpose({ focusComposer, openNotesTab })
/** 最近一次提交/起笔的指令：校验拦截时不丢输入，报错重试时继续透传 */
const lastDirective = ref<string | undefined>(undefined)
const submittedPending = ref(false)

const pendingNotes = computed(() =>
  (props.notes ?? []).filter((n) => n.status === 'streaming' || n.status === 'ready'),
)

/* 运行中每秒刷新本地时钟，显示当前阶段已等待时长（自最近事件起算，零协议成本） */
const nowTick = ref(Date.now())
let waitTimer: ReturnType<typeof setInterval> | null = null
watch(
  () => props.state.running,
  (running, wasRunning) => {
    if (running && !wasRunning && submittedPending.value) {
      directive.value = ''
      submittedPending.value = false
    }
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
  if (noteHighlightTimer !== null) clearTimeout(noteHighlightTimer)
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

/** 审校强制 REFINED+：本地即时校正显示 */
const effectiveMode = computed<CreationMode>(() => {
  if (action.value === '审校' && (mode.value === 'FAST' || mode.value === 'STANDARD')) return 'REFINED'
  return mode.value
})

/** 卷轴显示本次运行的真实档位，不被事后改选的选择覆盖。 */
const hasRun = computed(
  () => props.state.stages.length > 0 || props.state.taskId != null,
)
const isIdle = computed(() => !hasRun.value && !props.state.running && !props.state.error)
const displayMode = computed(() =>
  resolveRunMode(props.state.mode ?? null, effectiveMode.value, hasRun.value),
)

const streamSnippet = computed(() => {
  const text = props.state.streamText?.trim() ?? ''
  if (!text) return ''
  return text.length > 220 ? `…${text.slice(-220)}` : text
})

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

/* ---------------- 一键起笔卡片 ---------------- */

interface StarterCard {
  title: string
  desc: string
  action: AiAction
  directive: string
}

const starterCards = computed<StarterCard[]>(() => [
  {
    title: '承接上文续写冲突',
    desc: '衔接章末与正典设定，直接续写一段新进展',
    action: '续写',
    directive: '承接上文续写冲突',
  },
  {
    title: '润色选中段落文风',
    desc: props.hasSelection
      ? props.selectionLength
        ? `已选 ${props.selectionLength} 字，点击立即润色文风`
        : '已选文字，点击立即润色文风'
      : '请先在稿纸上选中段落，再点此润色',
    action: '润色',
    directive: '润色选中段落文风',
  },
  {
    title: '全章一致性审校',
    desc: '深度检查设定冲突与节奏（自动走精修及以上）',
    action: '审校',
    directive: '全章一致性审校',
  },
])

function runStarter(card: StarterCard) {
  action.value = card.action
  if (card.action === '润色' && !props.hasSelection) return
  activeTab.value = 'assistant'
  lastDirective.value = card.directive
  submittedPending.value = false
  emit('run', card.action, undefined, card.directive)
}

function onComposerSubmit() {
  activeTab.value = 'assistant'
  const trimmed = directive.value.trim()
  lastDirective.value = trimmed || undefined
  submittedPending.value = !!trimmed
  if (trimmed) emit('run', action.value, undefined, trimmed)
  else emit('run', action.value)
}

function retryRun(forceMode?: CreationMode) {
  activeTab.value = 'assistant'
  if (forceMode && lastDirective.value) emit('run', action.value, forceMode, lastDirective.value)
  else if (forceMode) emit('run', action.value, forceMode)
  else if (lastDirective.value) emit('run', action.value, undefined, lastDirective.value)
  else emit('run', action.value)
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
  const nextDirective = buildChapterDirective(chapterDecision.value, payload)
  if (!nextDirective) return false
  hitlBusy.value = true
  try {
    return await props.revise(nextDirective)
  } finally {
    hitlBusy.value = false
  }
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
  <div ref="panelRootRef" class="flex h-full min-h-0 flex-col bg-paper-surface" data-pipeline-panel>
    <!-- 顶部可滚动页签区 -->
    <Tabs v-model="activeTab" class="flex min-h-0 flex-1 flex-col">
      <div class="shrink-0 border-b border-mist-line px-3 py-1.5">
        <TabsList aria-label="AI 助手面板页签" class="w-full justify-start">
          <TabsTrigger value="assistant" data-pipeline-tab="assistant">助手</TabsTrigger>
          <TabsTrigger value="notes" data-pipeline-tab="notes">
            <span class="inline-flex items-center gap-1.5">
              朱批
              <Badge
                v-if="pendingNotes.length > 0"
                variant="outline"
                size="sm"
                class="border-cinnabar-line text-cinnabar"
                data-notes-badge
              >{{ pendingNotes.length }}</Badge>
            </span>
          </TabsTrigger>
          <TabsTrigger value="drafts" data-pipeline-tab="drafts">
            <span class="inline-flex items-center gap-1.5">
              甲乙稿
              <Badge
                v-if="drafts.length > 0"
                variant="outline"
                size="sm"
                data-drafts-badge
              >{{ drafts.length }}</Badge>
            </span>
          </TabsTrigger>
        </TabsList>
      </div>

      <!-- 助手页签：空态起笔卡 / 进度卷轴 + 实时预览 + 笔路 + 墨评 + 决策卡 -->
      <TabsPane value="assistant" class="mt-0 min-h-0 flex-1 overflow-y-auto px-4 py-3 data-[state=inactive]:hidden">
        <!-- 空态：3 张一键起笔卡片 -->
        <section v-if="isIdle" class="space-y-3" aria-label="一键起笔">
          <div class="space-y-1">
            <h3 class="font-book text-sm font-semibold text-ink">今天想怎么落笔？</h3>
            <p class="text-caption leading-5 text-ink-secondary">
              点选下方起笔卡片，或在底部输入框写下具体指令后直接发送。
            </p>
          </div>
          <div class="space-y-2">
            <button
              v-for="card in starterCards"
              :key="card.title"
              type="button"
              data-starter-card
              class="flex w-full items-start gap-2.5 rounded-lg border border-mist-line bg-paper px-3 py-2.5 text-left transition-colors duration-150 ease-[var(--ease-paper)] hover:border-ink-indigo/40 hover:bg-paper-surface focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              @click="runStarter(card)"
            >
              <span class="mt-0.5 inline-flex size-6 shrink-0 items-center justify-center rounded-md bg-ink-indigo/10 text-ink-indigo">
                <PenLine v-if="card.action === '续写'" class="size-3.5" aria-hidden="true" />
                <Wand2 v-else-if="card.action === '润色'" class="size-3.5" aria-hidden="true" />
                <FileCheck2 v-else class="size-3.5" aria-hidden="true" />
              </span>
              <span class="min-w-0 flex-1">
                <span class="block text-sm font-medium leading-5 text-ink">{{ card.title }}</span>
                <span class="mt-0.5 block text-caption leading-4 text-ink-secondary">{{ card.desc }}</span>
              </span>
            </button>
          </div>
          <p v-if="modelSourceHint" class="text-caption leading-4 text-ink-tertiary" data-model-source-hint>
            {{ modelSourceHint }}
          </p>
          <p class="pt-1 text-caption leading-4 text-ink-tertiary">
            <GitCompareArrows class="mb-0.5 mr-1 inline size-3" aria-hidden="true" />
            四档拓扑：FAST 直写、STANDARD 写审回路、REFINED 立纲写审润、PRECISE 双稿择优。
          </p>
        </section>

        <!-- 运行中 / 已结束 / 报错 -->
        <section v-else class="space-y-3" aria-label="流水线进度">
          <h3 class="flex flex-wrap items-center gap-2 font-book text-sm font-semibold text-ink">
            流水线
            <Badge v-if="state.running" variant="default">
              <Sparkles class="size-3" aria-hidden="true" />
              执行中
            </Badge>
            <Badge v-else-if="state.taskStatus" variant="outline">{{ state.taskStatus }}</Badge>
            <Badge v-if="state.running && state.resumePartial" variant="outline">断点续写中</Badge>
            <span v-if="waitSeconds !== null" class="text-caption font-normal text-ink-tertiary">
              {{ stageNames[state.currentStage?.code ?? ''] ?? state.currentStage?.code }} · 已等待 {{ waitSeconds }}s
            </span>
          </h3>

          <PipelineScroll
            :mode="displayMode"
            :stages="state.stages"
            :current-stage="state.currentStage"
            :running="state.running"
            :error="state.error"
            :degraded="state.degraded"
            :aborted="state.aborted"
          />

          <!-- 流式正文摘要预览 -->
          <div
            v-if="streamSnippet"
            data-streaming-preview
            class="rounded-md border border-mist-line bg-paper px-3 py-2"
          >
            <div class="flex items-center justify-between gap-2">
              <span class="text-caption font-medium text-ink-secondary">
                {{ state.running ? '正在落笔…' : '最新生成摘要' }}
              </span>
              <button
                v-if="pendingNotes.length > 0"
                type="button"
                class="text-caption text-ink-indigo hover:underline"
                @click="activeTab = 'notes'"
              >
                去朱批采纳 ({{ pendingNotes.length }})
              </button>
            </div>
            <p class="mt-1 whitespace-pre-wrap font-kai text-xs leading-5 text-ink">
              {{ streamSnippet }}
            </p>
          </div>

          <div v-if="traceEntries.length" data-trace-entry-point>
            <Button
              variant="ghost"
              size="sm"
              data-trace-open
              :aria-expanded="traceOpen ? 'true' : 'false'"
              @click="traceOpen = !traceOpen"
            >
              <ListTree class="size-3.5" aria-hidden="true" />
              查看笔路 · {{ traceEntries.length }} 步
            </Button>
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

          <ReviewInk v-if="state.review" :digest="state.review" />

          <!-- 作者判断 HITL：只保留单选决策卡，自由指令统一走底部 PipelineComposer -->
          <section
            v-if="chapterDecision"
            class="rounded-md border border-cinnabar-line/70 bg-paper px-3 py-2.5"
            aria-label="作者判断"
            data-chapter-hitl
          >
            <DecisionCard
              :request="chapterDecision"
              :busy="hitlBusy"
              @submit="submitChapterDecision"
            />
            <p class="mt-1.5 text-caption leading-4 text-ink-tertiary">
              点选后新起一次「稳稿」修订；也可在底部输入框直接写指令并保留当前档位。
            </p>
          </section>

          <p v-if="state.channel === 'async' && state.taskId" class="text-caption text-ink-secondary">
            任务 #{{ state.taskId }} · {{ state.taskStatus }}<span v-if="state.currentStage"> · {{ stageNames[state.currentStage.code] ?? state.currentStage.code }}</span>
          </p>

          <div v-if="state.usage" class="flex flex-wrap items-center gap-1.5">
            <Badge variant="default"><Layers class="size-3" aria-hidden="true" />{{ state.usage.totalTokens.toLocaleString() }} tokens</Badge>
            <Badge variant="outline">{{ (state.usage.elapsedMs / 1000).toFixed(1) }}s</Badge>
            <Badge v-if="state.usage.stages" variant="outline">{{ state.usage.stages }} 阶段</Badge>
          </div>

          <p v-if="hasRun" class="text-caption text-ink-tertiary">本次运行档位：{{ displayMode }}</p>

          <p v-if="state.degraded" class="flex items-center gap-1 text-caption text-cinnabar">
            <TriangleAlert class="size-3.5" aria-hidden="true" />
            部分阶段降级完成（可能由限流或预算触发；产物仍可用，建议复核）
          </p>

          <p v-if="state.error" data-pipeline-error role="alert" class="rounded-md bg-cinnabar-wash px-2.5 py-1.5 text-caption leading-4 text-cinnabar">
            {{ errorClass?.message ?? state.error }}<span v-if="errorClass?.waitSec">（建议等待约 {{ errorClass.waitSec }} 秒）</span>
          </p>
          <div v-if="state.error && !state.running" class="flex items-center gap-2">
            <Button variant="outline" size="sm" @click="retryRun()">
              重试{{ action }}
            </Button>
            <Button
              v-if="canFastRetry"
              data-fast-retry
              variant="outline"
              size="sm"
              title="限流/超时场景改用 FAST 单链路直写，绕开多阶段调用"
              @click="retryRun('FAST')"
            >
              <Zap class="size-3.5" aria-hidden="true" />
              降级 FAST 重试
            </Button>
          </div>

          <p v-if="modelSourceHint" class="pt-1 text-caption leading-4 text-ink-tertiary" data-model-source-hint>
            {{ modelSourceHint }}
          </p>
        </section>
      </TabsPane>

      <!-- 朱批页签：全部待采纳朱批卡 -->
      <TabsPane value="notes" class="mt-0 min-h-0 flex-1 overflow-y-auto px-4 py-3 data-[state=inactive]:hidden">
        <section v-if="pendingNotes.length" class="space-y-2.5" aria-label="待采纳朱批">
          <VermilionNoteCard
            v-for="note in pendingNotes"
            :key="note.id"
            :data-note-card-id="note.id"
            class="w-full [&_.connector]:hidden"
            :class="activeNoteId === note.id ? 'ring-2 ring-cinnabar ring-offset-2 ring-offset-paper-surface' : ''"
            :note="note"
            :diff-for="diffFor"
            show-locate
            @adopt="emit('adoptNote', $event)"
            @dismiss="emit('dismissNote', $event)"
            @locate="emit('locateNote', $event)"
          />
          <p class="pt-1 text-caption leading-4 text-ink-tertiary">
            先「定位」到落点、「对照」确认变更，再采纳；未采用的朱批不会写进章节。
          </p>
        </section>
        <div v-else class="px-2 py-8 text-center">
          <p class="text-xs font-medium text-ink-secondary">暂无待采纳朱批</p>
          <p class="mt-1 text-caption leading-5 text-ink-tertiary">
            运行续写、润色或审校后，生成稿会作为朱批出现在这里，采纳前不会改动正文。
          </p>
        </div>
      </TabsPane>

      <!-- 甲乙稿页签：PRECISE 双稿对照 -->
      <TabsPane value="drafts" class="mt-0 min-h-0 flex-1 overflow-y-auto px-4 py-3 data-[state=inactive]:hidden">
        <DraftCompare
          v-if="drafts.length"
          :drafts="drafts"
          :winner="draftWinner"
          @adopt="emit('adoptDraft', $event)"
        />
        <div v-else class="px-2 py-8 text-center">
          <p class="text-xs font-medium text-ink-secondary">暂无双稿对照</p>
          <p class="mt-1 text-caption leading-5 text-ink-tertiary">
            切换至「极致（PRECISE）」档位运行结束后，甲乙稿将在此并排对照择优。
          </p>
        </div>
      </TabsPane>
    </Tabs>

    <!-- 底部吸底 Copilot 输入区 -->
    <PipelineComposer
      ref="composerRef"
      v-model:mode="mode"
      v-model:max-rewrite-rounds="maxRewriteRounds"
      v-model:channel="channel"
      v-model:action="action"
      v-model:target-word-count="targetWordCount"
      v-model:pov="pov"
      v-model:directive="directive"
      :running="state.running"
      :has-selection="hasSelection"
      :selection-length="selectionLength"
      :hitl-active="!!chapterDecision"
      @submit="onComposerSubmit"
      @abort="emit('abort')"
    />
  </div>
</template>
