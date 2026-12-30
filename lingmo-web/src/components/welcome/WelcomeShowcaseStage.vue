<script setup lang="ts">
/**
 * 落地页交互式创作舞台（纸墨 2.0 × Mira 编辑风点阵框）。
 * 全部以纯 CSS 与语义令牌绘制，零外部图片/字体 CDN；通过 @/components/ui Tabs 切换四幕真实功能缩影。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch, type Component } from 'vue'
import {
  AlertTriangle,
  ArrowRight,
  BookOpen,
  Check,
  ChevronLeft,
  ChevronRight,
  CircleDot,
  Compass,
  FilePenLine,
  GitCompareArrows,
  Layers,
  LayoutGrid,
  MapPin,
  Pause,
  Play,
  RefreshCw,
  RotateCcw,
  ShieldCheck,
  Sparkles,
  Table2,
  UserRound,
} from 'lucide-vue-next'
import { Badge, Tabs, TabsList, TabsPane, TabsTrigger } from '@/components/ui'
import { isMotionReduced } from '@/composables/useScrollReveal'
import { cn } from '@/utils/cn'

withDefaults(
  defineProps<{
    loggedIn?: boolean
  }>(),
  {
    loggedIn: false,
  },
)

type StageSceneId = 'copilot' | 'notes' | 'wholebook' | 'canon'
type CellTone = 'success' | 'indigo' | 'warning' | 'cinnabar'
type CockpitViewMode = 'cards' | 'table'
type CockpitFilter = 'all' | 'ready' | 'blocked'
type CockpitStatus = 'adopted' | 'blocked' | 'running' | 'ready'

interface StageSceneMeta {
  id: StageSceneId
  label: string
  summary: string
  icon: Component
}

interface MatrixCell {
  symbol: string
  label: string
  tone: CellTone
}

interface CockpitChapter {
  seq: number
  code: string
  chapter: string
  status: CockpitStatus
  statusLabel: string
  statusSymbol: string
  statusTone: CellTone
  progress: number
  wordCount: string
  summary: string
  continuity: MatrixCell
}

const STAGE_AUTOPLAY_MS = 7000
const STREAM_INTERVAL_MS = 450

const STREAM_SEGMENTS: ReadonlyArray<string> = [
  '对面灯塔',
  '熄了整整半刻钟，',
  '直到船夫压低声音问：',
  '“姑娘，',
  '这张票',
  '不是今夜的。”',
]

const ORIGINAL_NOTE_SENTENCE = '她拆开信封，里面只有一张没有落款的船票。'
const ACCEPTED_NOTE_SENTENCE = '她拆开信封，里面只有一张没有落款的船票，边角盖着半枚早已褪色的青浦邮戳。'

const scenes: ReadonlyArray<StageSceneMeta> = [
  {
    id: 'copilot',
    label: '单章共笔',
    summary: '选段唤起 AI 润色，右侧指令栏实时控稿',
    icon: FilePenLine,
  },
  {
    id: 'notes',
    label: '纸边朱批',
    summary: '改稿建议化作原句对照朱批，采纳才落笔',
    icon: Sparkles,
  },
  {
    id: 'wholebook',
    label: '整书驾驶舱',
    summary: 'KPI 总览与卡片/进度表联动巡检，定位唯一卡点',
    icon: Layers,
  },
  {
    id: 'canon',
    label: '知识库与人物谱',
    summary: '人物卡与时间线台账联动拦截设定出入',
    icon: BookOpen,
  },
]

const cockpitChapters: ReadonlyArray<CockpitChapter> = [
  {
    seq: 1,
    code: '01',
    chapter: '第 1 章 · 雨夜来信',
    status: 'adopted',
    statusLabel: '已采用',
    statusSymbol: '✓',
    statusTone: 'success',
    progress: 100,
    wordCount: '2,180',
    summary: '规划 / 执笔 / 审校与连续性均已入账',
    continuity: { symbol: '✓', label: '一致', tone: 'success' },
  },
  {
    seq: 2,
    code: '02',
    chapter: '第 4 章 · 渡口无灯',
    status: 'blocked',
    statusLabel: '卡点',
    statusSymbol: '✕',
    statusTone: 'cinnabar',
    progress: 75,
    wordCount: '1,960',
    summary: '船期与邮戳日期倒置，待作者核对裁定',
    continuity: { symbol: '✕', label: '冲突', tone: 'cinnabar' },
  },
  {
    seq: 3,
    code: '03',
    chapter: '第 9 章 · 青浦旧档',
    status: 'running',
    statusLabel: '撰写中',
    statusSymbol: '●',
    statusTone: 'indigo',
    progress: 62,
    wordCount: '1,420',
    summary: '精修执笔中，自动对齐第 1 章邮戳伏笔',
    continuity: { symbol: '△', label: '核验中', tone: 'warning' },
  },
  {
    seq: 4,
    code: '04',
    chapter: '第 12 章 · 逆流邮戳',
    status: 'ready',
    statusLabel: '待采用',
    statusSymbol: '△',
    statusTone: 'warning',
    progress: 92,
    wordCount: '2,340',
    summary: '审校与一致性校验通过，等待作者采用',
    continuity: { symbol: '✓', label: '一致', tone: 'success' },
  },
]

const toneClassMap: Record<CellTone, string> = {
  success: 'bg-success-wash text-success',
  indigo: 'bg-ink-indigo/10 text-ink-indigo',
  warning: 'bg-warning-wash text-warning',
  cinnabar: 'border border-cinnabar-line bg-cinnabar-wash text-cinnabar',
}

const progressBarToneMap: Record<CellTone, string> = {
  success: 'bg-success',
  indigo: 'bg-ink-indigo',
  warning: 'bg-warning',
  cinnabar: 'bg-cinnabar',
}

const activeScene = ref<StageSceneId>('copilot')
const hoverPaused = ref(false)
const focusPaused = ref(false)
const manualPaused = ref(false)
const docHidden = ref(typeof document !== 'undefined' ? document.hidden : false)
const reducedMotion = ref(isMotionReduced())
const progressKey = ref(0)

const streamIndex = ref(reducedMotion.value ? STREAM_SEGMENTS.length : 1)
const noteAccepted = ref(false)
const cockpitView = ref<CockpitViewMode>('cards')
const cockpitFilter = ref<CockpitFilter>('all')

let autoplayTimer: number | null = null
let streamTimer: number | null = null
let motionObserver: MutationObserver | null = null
let isMounted = false

const effectivePaused = computed(
  () =>
    reducedMotion.value ||
    manualPaused.value ||
    hoverPaused.value ||
    focusPaused.value ||
    docHidden.value,
)

const activeIndex = computed(() => {
  const index = scenes.findIndex((item) => item.id === activeScene.value)
  return index >= 0 ? index : 0
})

const activeMeta = computed(() => scenes[activeIndex.value] ?? scenes[0]!)

const streamingText = computed(() => STREAM_SEGMENTS.slice(0, streamIndex.value).join(''))

const copilotSteps = computed(() => {
  if (streamIndex.value <= 2) {
    return [
      { name: '规划', symbol: '✓', status: '已定稿', tone: 'success' as CellTone },
      { name: '执笔', symbol: '●', status: '流式写入', tone: 'indigo' as CellTone },
      { name: '审校', symbol: '○', status: '待命', tone: 'warning' as CellTone },
    ]
  }
  if (streamIndex.value < STREAM_SEGMENTS.length) {
    return [
      { name: '规划', symbol: '✓', status: '已定稿', tone: 'success' as CellTone },
      { name: '执笔', symbol: '●', status: '续写中', tone: 'indigo' as CellTone },
      { name: '审校', symbol: '●', status: '同步校验', tone: 'warning' as CellTone },
    ]
  }
  return [
    { name: '规划', symbol: '✓', status: '已定稿', tone: 'success' as CellTone },
    { name: '执笔', symbol: '✓', status: '已落稿', tone: 'success' as CellTone },
    { name: '审校', symbol: '✓', status: '校验通过', tone: 'success' as CellTone },
  ]
})

const filteredCockpitChapters = computed(() => {
  if (cockpitFilter.value === 'all') return cockpitChapters
  return cockpitChapters.filter((item) => item.status === cockpitFilter.value)
})

const conflictCount = computed(
  () => cockpitChapters.filter((item) => item.status === 'blocked').length,
)

function clearAutoplayTimer() {
  if (autoplayTimer === null) return
  window.clearTimeout(autoplayTimer)
  autoplayTimer = null
}

function clearStreamTimer() {
  if (streamTimer === null) return
  window.clearInterval(streamTimer)
  streamTimer = null
}

function latchManualPause() {
  manualPaused.value = true
}

function autoAdvance() {
  const nextIndex = (activeIndex.value + 1) % scenes.length
  activeScene.value = scenes[nextIndex]!.id
}

function syncAutoplayTimer() {
  clearAutoplayTimer()
  if (effectivePaused.value) return
  progressKey.value += 1
  autoplayTimer = window.setTimeout(autoAdvance, STAGE_AUTOPLAY_MS)
}

function syncStreamTimer() {
  clearStreamTimer()
  // Tabs 使用 unmountOnHide=false，仅在单章共笔幕激活且未减弱动效时运行打字机
  if (activeScene.value !== 'copilot' || reducedMotion.value) {
    if (reducedMotion.value) streamIndex.value = STREAM_SEGMENTS.length
    return
  }

  streamIndex.value = 1
  streamTimer = window.setInterval(() => {
    if (streamIndex.value >= STREAM_SEGMENTS.length) {
      clearStreamTimer()
      return
    }
    streamIndex.value += 1
    if (streamIndex.value >= STREAM_SEGMENTS.length) {
      clearStreamTimer()
    }
  }, STREAM_INTERVAL_MS)
}

function onSelectScene(next: string | undefined) {
  if (!next || !scenes.some((item) => item.id === next)) return
  latchManualPause()
  activeScene.value = next as StageSceneId
}

function stepScene(delta: number) {
  latchManualPause()
  const nextIndex = (activeIndex.value + delta + scenes.length) % scenes.length
  activeScene.value = scenes[nextIndex]!.id
}

function toggleAutoplay() {
  if (reducedMotion.value) return
  manualPaused.value = !manualPaused.value
  // 点击「继续演示」时鼠标往往仍悬停且按钮持焦，清除瞬时暂停态以立即恢复推进
  if (!manualPaused.value) {
    hoverPaused.value = false
    focusPaused.value = false
  }
}

function onStageMouseEnter() {
  hoverPaused.value = true
}

function onStageMouseLeave() {
  hoverPaused.value = false
}

function onStageFocusIn() {
  focusPaused.value = true
}

function onStageFocusOut(event: FocusEvent) {
  const current = event.currentTarget as HTMLElement | null
  const next = event.relatedTarget as Node | null
  if (current && next && current.contains(next)) return
  focusPaused.value = false
}

function onVisibilityChange() {
  docHidden.value = document.hidden
}

function acceptNote() {
  latchManualPause()
  noteAccepted.value = true
}

function resetNote() {
  latchManualPause()
  noteAccepted.value = false
}

function setCockpitFilter(filter: CockpitFilter) {
  latchManualPause()
  cockpitFilter.value = filter
}

function setCockpitView(view: CockpitViewMode) {
  latchManualPause()
  cockpitView.value = view
}

watch([activeScene, effectivePaused], () => {
  if (isMounted) syncAutoplayTimer()
})

watch([activeScene, reducedMotion], () => {
  if (isMounted) syncStreamTimer()
})

onMounted(() => {
  isMounted = true
  docHidden.value = document.hidden
  reducedMotion.value = isMotionReduced()
  document.addEventListener('visibilitychange', onVisibilityChange)

  if (typeof MutationObserver !== 'undefined') {
    motionObserver = new MutationObserver(() => {
      reducedMotion.value = isMotionReduced()
    })
    motionObserver.observe(document.documentElement, {
      attributes: true,
      attributeFilter: ['data-motion'],
    })
  }

  syncStreamTimer()
  syncAutoplayTimer()
})

onBeforeUnmount(() => {
  isMounted = false
  clearAutoplayTimer()
  clearStreamTimer()
  document.removeEventListener('visibilitychange', onVisibilityChange)
  motionObserver?.disconnect()
  motionObserver = null
})
</script>

<template>
  <section
    :data-active-scene="activeScene"
    aria-label="灵墨创作舞台演示"
    class="overflow-hidden rounded-lg border border-mist-line bg-paper-surface shadow-card"
    @mouseenter="onStageMouseEnter"
    @mouseleave="onStageMouseLeave"
    @focusin="onStageFocusIn"
    @focusout="onStageFocusOut"
  >
    <Tabs :model-value="activeScene" @update:model-value="onSelectScene">
      <!-- 顶栏：场景标签、演示控制与示例徽标 -->
      <div class="flex flex-col gap-3 border-b border-mist-line bg-paper px-4 py-3 sm:flex-row sm:items-center sm:justify-between sm:px-5">
        <div class="flex min-w-0 items-center gap-3 overflow-x-auto pb-0.5 sm:pb-0">
          <div class="hidden shrink-0 items-center gap-1.5 sm:flex" aria-hidden="true">
            <span class="size-2.5 rounded-full bg-mist-line" />
            <span class="size-2.5 rounded-full bg-mist-line" />
            <span class="size-2.5 rounded-full bg-mist-line" />
          </div>
          <TabsList class="shrink-0 bg-paper-surface">
            <TabsTrigger
              v-for="scene in scenes"
              :key="scene.id"
              :value="scene.id"
              class="h-8 gap-1.5 whitespace-nowrap px-3 text-caption sm:px-3.5 sm:text-body-sm"
              @click="latchManualPause"
            >
              <component :is="scene.icon" class="size-3.5 shrink-0" aria-hidden="true" />
              {{ scene.label }}
            </TabsTrigger>
          </TabsList>
        </div>

        <div class="flex shrink-0 flex-wrap items-center gap-2 text-caption text-ink-tertiary">
          <button
            type="button"
            data-stage-autoplay
            :aria-pressed="reducedMotion ? undefined : manualPaused"
            :disabled="reducedMotion"
            :title="reducedMotion ? '已开启减弱动效，自动演示已停用' : undefined"
            class="inline-flex h-7 items-center gap-1 rounded-sm border border-mist-line bg-paper-surface px-2.5 text-caption font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:cursor-not-allowed disabled:opacity-60"
            @click="toggleAutoplay"
          >
            <component
              :is="manualPaused ? Play : Pause"
              v-if="!reducedMotion"
              class="size-3"
              aria-hidden="true"
            />
            {{ reducedMotion ? '手动切换' : manualPaused ? '继续演示' : '暂停演示' }}
          </button>
          <span class="inline-flex items-center gap-1 rounded-sm border border-mist-line bg-paper-surface px-2 py-0.5 font-medium text-ink-secondary">
            <Sparkles class="size-3 text-ink-indigo" aria-hidden="true" />
            界面示例
          </span>
          <span class="hidden tabular-nums lg:inline">
            第 {{ activeIndex + 1 }} / {{ scenes.length }} 幕
          </span>
        </div>
      </div>

      <!-- 2px 自动演示进度轨道 -->
      <div class="h-0.5 w-full overflow-hidden bg-mist-line/50" aria-hidden="true">
        <div
          :key="progressKey"
          data-stage-progress
          :data-paused="effectivePaused ? 'true' : 'false'"
          :class="cn(
            'h-full w-full bg-ink-indigo',
            effectivePaused ? 'scale-x-0 opacity-0' : 'motion-stage-progress',
          )"
          :style="{ '--stage-duration': `${STAGE_AUTOPLAY_MS}ms` }"
        />
      </div>

      <!-- 点阵画布区 -->
      <div class="stage-dotted-grid relative min-h-[340px] p-4 sm:p-6 lg:p-8">
        <!-- 场景 1：单章共笔 -->
        <TabsPane value="copilot" class="mt-0">
          <div class="grid gap-4 lg:grid-cols-[minmax(0,1.45fr)_minmax(260px,0.85fr)]">
            <article class="rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card sm:p-6">
              <div class="flex flex-wrap items-center justify-between gap-2 border-b border-mist-line pb-3">
                <div>
                  <p class="font-book text-title font-semibold text-ink">第 3 章 · 渡口无灯</p>
                  <p class="mt-0.5 text-caption tabular-nums text-ink-tertiary">约 1,840 字 · 实时流式共笔中</p>
                </div>
                <Badge variant="success" class="px-2 py-1 text-caption">
                  <Check class="size-3" aria-hidden="true" />
                  已自动保存
                </Badge>
              </div>

              <div class="mt-4 space-y-3.5 font-read text-body leading-[1.85] text-ink-secondary">
                <p>江雾贴着青石码头缓缓漫上来，缆绳被潮水浸透，发出一阵沉闷的轻响。林晚舟把领口拉紧了些，指腹还残留着那张旧船票毛糙的边缘。</p>

                <div class="relative rounded-md border border-ink-indigo/25 bg-ink-indigo/5 px-3.5 py-2.5 text-ink">
                  <!-- 悬浮选段工具条样张 -->
                  <div
                    role="group"
                    class="motion-float-gentle mb-2 inline-flex flex-wrap items-center gap-1 rounded-md border border-mist-line bg-paper-surface px-1.5 py-1 shadow-overlay"
                    aria-label="选段操作栏示例"
                  >
                    <span class="inline-flex items-center gap-1 rounded-sm bg-ink-indigo px-2 py-0.5 text-caption font-medium text-paper-surface">
                      <Sparkles class="size-3" aria-hidden="true" />
                      AI 润色这段
                    </span>
                    <span class="rounded-sm px-2 py-0.5 text-caption text-ink-secondary">补写环境</span>
                    <span class="rounded-sm px-2 py-0.5 text-caption text-ink-secondary">收紧对白</span>
                  </div>
                  <p>
                    <span data-demo-streaming-text>{{ streamingText }}</span><span
                      v-if="activeScene === 'copilot' && !reducedMotion"
                      class="motion-caret-blink ml-0.5 inline-block h-[1.05em] w-0.5 bg-ink-indigo align-[-0.15em]"
                      aria-hidden="true"
                    />
                  </p>
                </div>

                <p class="text-ink-tertiary">她没有立刻答话，只是将票角轻轻翻了过去。</p>
              </div>
            </article>

            <aside class="flex flex-col gap-3 rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card">
              <div class="flex items-center justify-between gap-2">
                <span class="font-book text-body-sm font-semibold text-ink">共笔助手</span>
                <span class="inline-flex items-center gap-1 rounded-sm bg-ink-indigo/10 px-2 py-0.5 text-caption font-medium text-ink-indigo">
                  <CircleDot class="size-3" aria-hidden="true" />
                  精修模式
                </span>
              </div>

              <div class="grid grid-cols-3 gap-1.5">
                <div
                  v-for="step in copilotSteps"
                  :key="step.name"
                  :class="cn('rounded-sm px-2 py-1.5 text-center text-caption font-medium transition-colors', toneClassMap[step.tone])"
                >
                  <span aria-hidden="true">{{ step.symbol }}</span>
                  <span class="ml-1">{{ step.name }}</span>
                  <p class="mt-0.5 text-caption opacity-90">{{ step.status }}</p>
                </div>
              </div>

              <div class="rounded-md border border-mist-line bg-paper p-3">
                <p class="text-caption font-medium text-ink-secondary">作者指令</p>
                <p class="mt-1.5 text-body-sm leading-relaxed text-ink">
                  “把江雾的寒意写进她的指尖，船夫的提醒再克制一点，不要直接点破邮戳日期。”
                </p>
              </div>

              <div class="mt-auto flex items-center justify-between border-t border-mist-line pt-3">
                <span class="inline-flex items-center gap-1 text-caption text-ink-tertiary">
                  <ShieldCheck class="size-3.5 text-success" aria-hidden="true" />
                  遵循人物小传
                </span>
                <span class="inline-flex items-center gap-1 rounded-sm bg-ink-indigo px-2.5 py-1 text-caption font-medium text-paper-surface">
                  应用并续写
                </span>
              </div>
            </aside>
          </div>
        </TabsPane>

        <!-- 场景 2：纸边朱批 -->
        <TabsPane value="notes" class="mt-0">
          <div class="grid gap-4 lg:grid-cols-[minmax(0,1.2fr)_minmax(280px,1fr)]">
            <article class="rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card sm:p-6">
              <div class="flex flex-wrap items-center justify-between gap-2 border-b border-mist-line pb-3">
                <span class="font-book text-title font-semibold text-ink">第 1 章 · 雨夜来信</span>
                <span
                  :class="cn(
                    'inline-flex items-center gap-1 rounded-sm px-2 py-0.5 text-caption font-medium',
                    noteAccepted
                      ? 'border border-success/30 bg-success-wash text-success'
                      : 'border border-cinnabar-line bg-cinnabar-wash text-cinnabar',
                  )"
                >
                  <span aria-hidden="true">{{ noteAccepted ? '✓' : '●' }}</span>
                  {{ noteAccepted ? '已采纳 1 条朱批' : '待定 1 条朱批' }}
                </span>
              </div>

              <div class="relative mt-4 space-y-3 pl-4 font-read text-body leading-[1.85] text-ink-secondary">
                <span
                  :class="cn(
                    'absolute inset-y-1 left-0 w-0.5 rounded-full transition-colors',
                    noteAccepted ? 'bg-success/50' : 'bg-cinnabar-line',
                  )"
                  aria-hidden="true"
                />
                <p>雨敲在旧邮筒上，像有人隔着十年岁月轻轻叩门。</p>
                <div
                  :class="cn(
                    'relative rounded-md border-l-2 px-3 py-2 text-ink transition-colors',
                    noteAccepted
                      ? 'border-success bg-success-wash'
                      : 'border-cinnabar bg-cinnabar-wash',
                  )"
                >
                  <span
                    :class="cn(
                      'absolute -left-[21px] top-3.5 size-2 rounded-full',
                      noteAccepted ? 'bg-success' : 'bg-cinnabar',
                    )"
                    aria-hidden="true"
                  />
                  <p data-demo-note-paragraph>
                    {{ noteAccepted ? ACCEPTED_NOTE_SENTENCE : ORIGINAL_NOTE_SENTENCE }}
                  </p>
                  <span
                    v-if="noteAccepted"
                    data-demo-accepted-seal
                    class="motion-seal mt-2 inline-flex items-center gap-1 rounded-sm border border-cinnabar-line bg-cinnabar-wash px-2 py-0.5 font-book text-caption font-semibold text-cinnabar"
                  >
                    <Check class="size-3" aria-hidden="true" />
                    已落笔
                  </span>
                </div>
                <p>灯影落在湿漉漉的信笺上，背面印着一道模糊的折痕。</p>
              </div>
            </article>

            <aside class="flex flex-col gap-3 rounded-lg border border-cinnabar-line bg-paper-surface p-4 shadow-card sm:p-5">
              <div class="flex flex-wrap items-center justify-between gap-2">
                <span class="inline-flex items-center gap-1.5 rounded-sm border border-cinnabar-line bg-cinnabar-wash px-2 py-0.5 text-caption font-medium text-cinnabar">
                  <GitCompareArrows class="size-3.5" aria-hidden="true" />
                  纸边朱批 · 伏笔建议
                </span>
                <span class="text-caption tabular-nums text-ink-tertiary">第 2 段</span>
              </div>

              <div class="space-y-2.5">
                <div class="rounded-md border border-mist-line bg-paper p-3">
                  <p class="inline-flex items-center gap-1 text-caption font-medium text-ink-tertiary">
                    <span aria-hidden="true">−</span>
                    原句
                  </p>
                  <p class="mt-1 font-read text-body-sm text-ink-secondary line-through decoration-cinnabar-line">
                    {{ ORIGINAL_NOTE_SENTENCE }}
                  </p>
                </div>

                <div class="rounded-md border border-success/30 bg-success-wash p-3">
                  <p class="inline-flex items-center gap-1 text-caption font-medium text-success">
                    <Check class="size-3" aria-hidden="true" />
                    建议改写
                  </p>
                  <p class="mt-1 font-read text-body-sm text-ink">
                    {{ ACCEPTED_NOTE_SENTENCE }}
                  </p>
                </div>
              </div>

              <p class="text-caption leading-relaxed text-ink-secondary">
                批注：补出半枚邮戳，与第 9 章「青浦旧档」呼应，采纳前绝不改动正文。
              </p>

              <div class="mt-auto flex items-center justify-end gap-2 border-t border-mist-line pt-3">
                <button
                  v-if="noteAccepted"
                  type="button"
                  data-demo-reset-note
                  class="inline-flex h-8 items-center gap-1 rounded-md border border-mist-line bg-paper-surface px-3 text-caption font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                  @click="resetNote"
                >
                  <RotateCcw class="size-3.5" aria-hidden="true" />
                  还原
                </button>
                <span
                  v-else
                  class="inline-flex h-8 items-center rounded-md border border-mist-line bg-paper-surface px-3 text-caption font-medium text-ink-secondary"
                >
                  放弃
                </span>

                <button
                  type="button"
                  data-demo-accept-note
                  :disabled="noteAccepted"
                  class="inline-flex h-8 items-center gap-1 rounded-md bg-cinnabar px-3 text-caption font-medium text-paper-surface shadow-card transition-opacity hover:opacity-90 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cinnabar/50 disabled:cursor-default disabled:opacity-65"
                  @click="acceptNote"
                >
                  <Check class="size-3.5" aria-hidden="true" />
                  {{ noteAccepted ? '已采纳' : '采纳' }}
                </button>
              </div>
            </aside>
          </div>
        </TabsPane>

        <!-- 场景 3：整书驾驶舱 -->
        <TabsPane value="wholebook" class="mt-0">
          <div class="space-y-4">
            <!-- 顶部 KPI 总览（可点击下钻筛选） -->
            <div class="grid grid-cols-2 gap-2.5 lg:grid-cols-4">
              <button
                type="button"
                data-demo-cockpit-kpi-adopted
                :aria-pressed="cockpitFilter === 'all'"
                :class="cn(
                  'rounded-lg border bg-paper-surface p-3 text-left shadow-card transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
                  cockpitFilter === 'all' ? 'border-success/50 bg-success-wash/40' : 'border-mist-line hover:border-success/40',
                )"
                @click="setCockpitFilter('all')"
              >
                <p class="text-caption text-ink-tertiary">整书进度</p>
                <p class="mt-1 font-book text-body-lg font-semibold tabular-nums text-success">
                  已采用 8 / 12
                </p>
              </button>

              <button
                type="button"
                data-demo-cockpit-kpi-ready
                :aria-pressed="cockpitFilter === 'ready'"
                :class="cn(
                  'rounded-lg border bg-paper-surface p-3 text-left shadow-card transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
                  cockpitFilter === 'ready' ? 'border-warning/50 bg-warning-wash/60' : 'border-mist-line hover:border-warning/40',
                )"
                @click="setCockpitFilter('ready')"
              >
                <p class="text-caption text-ink-tertiary">审校完成</p>
                <p class="mt-1 font-book text-body-lg font-semibold tabular-nums text-warning">
                  待采用 2
                </p>
              </button>

              <button
                type="button"
                data-demo-cockpit-kpi-blocked
                :aria-pressed="cockpitFilter === 'blocked'"
                :class="cn(
                  'rounded-lg border bg-paper-surface p-3 text-left shadow-card transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cinnabar/50',
                  cockpitFilter === 'blocked' ? 'border-cinnabar bg-cinnabar-wash/60' : 'border-mist-line hover:border-cinnabar-line',
                )"
                @click="setCockpitFilter('blocked')"
              >
                <p class="inline-flex items-center gap-1.5 text-caption text-ink-tertiary">
                  <svg class="size-2.5 shrink-0 text-cinnabar" viewBox="0 0 10 10" aria-hidden="true">
                    <circle cx="5" cy="5" r="3.5" class="motion-conflict-pulse fill-current" />
                  </svg>
                  冲突拦截
                </p>
                <p class="mt-1 font-book text-body-lg font-semibold tabular-nums text-cinnabar">
                  卡点 {{ conflictCount }}
                </p>
              </button>

              <div class="rounded-lg border border-mist-line bg-paper-surface p-3 shadow-card">
                <p class="text-caption text-ink-tertiary">累计字数</p>
                <p class="mt-1 font-book text-body-lg font-semibold tabular-nums text-ink">
                  24,600
                </p>
              </div>
            </div>

            <div class="grid gap-4 lg:grid-cols-[minmax(0,1.55fr)_minmax(250px,0.85fr)]">
              <div class="overflow-hidden rounded-lg border border-mist-line bg-paper-surface shadow-card">
                <!-- 工具栏：筛选胶囊 + 卡片/进度表切换 -->
                <div class="flex flex-wrap items-center justify-between gap-2 border-b border-mist-line px-4 py-3">
                  <div>
                    <p class="font-book text-body font-semibold text-ink">整书章节驾驶舱</p>
                    <p class="text-caption text-ink-tertiary">卷一「雾锁渡口」 · 4 节重点章节巡检</p>
                  </div>

                  <div class="flex flex-wrap items-center gap-2">
                    <div class="inline-flex items-center gap-1 rounded-md border border-mist-line bg-paper p-0.5">
                      <button
                        type="button"
                        data-demo-cockpit-filter-all
                        :aria-pressed="cockpitFilter === 'all'"
                        :class="cn(
                          'rounded-sm px-2.5 py-1 text-caption font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
                          cockpitFilter === 'all' ? 'bg-paper-surface text-ink-indigo shadow-card' : 'text-ink-secondary hover:text-ink',
                        )"
                        @click="setCockpitFilter('all')"
                      >
                        全部
                      </button>
                      <button
                        type="button"
                        data-demo-cockpit-filter-ready
                        :aria-pressed="cockpitFilter === 'ready'"
                        :class="cn(
                          'rounded-sm px-2.5 py-1 text-caption font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
                          cockpitFilter === 'ready' ? 'bg-warning-wash text-warning shadow-card' : 'text-ink-secondary hover:text-ink',
                        )"
                        @click="setCockpitFilter('ready')"
                      >
                        待采用
                      </button>
                      <button
                        type="button"
                        data-demo-cockpit-filter-blocked
                        :aria-pressed="cockpitFilter === 'blocked'"
                        :class="cn(
                          'rounded-sm px-2.5 py-1 text-caption font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cinnabar/40',
                          cockpitFilter === 'blocked' ? 'bg-cinnabar-wash text-cinnabar shadow-card' : 'text-ink-secondary hover:text-ink',
                        )"
                        @click="setCockpitFilter('blocked')"
                      >
                        卡点
                      </button>
                    </div>

                    <div class="inline-flex items-center gap-1 rounded-md border border-mist-line bg-paper p-0.5">
                      <button
                        type="button"
                        data-demo-cockpit-cards
                        :aria-pressed="cockpitView === 'cards'"
                        :class="cn(
                          'inline-flex items-center gap-1 rounded-sm px-2 py-1 text-caption font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
                          cockpitView === 'cards' ? 'bg-paper-surface text-ink-indigo shadow-card' : 'text-ink-secondary hover:text-ink',
                        )"
                        @click="setCockpitView('cards')"
                      >
                        <LayoutGrid class="size-3.5" aria-hidden="true" />
                        卡片视图
                      </button>
                      <button
                        type="button"
                        data-demo-cockpit-table
                        :aria-pressed="cockpitView === 'table'"
                        :class="cn(
                          'inline-flex items-center gap-1 rounded-sm px-2 py-1 text-caption font-medium transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
                          cockpitView === 'table' ? 'bg-paper-surface text-ink-indigo shadow-card' : 'text-ink-secondary hover:text-ink',
                        )"
                        @click="setCockpitView('table')"
                      >
                        <Table2 class="size-3.5" aria-hidden="true" />
                        进度表
                      </button>
                    </div>
                  </div>
                </div>

                <!-- 卡片视图 -->
                <div v-if="cockpitView === 'cards'" class="grid gap-3 p-4 sm:grid-cols-2">
                  <article
                    v-for="item in filteredCockpitChapters"
                    :key="item.seq"
                    data-demo-cockpit-card
                    :class="cn(
                      'flex flex-col gap-2.5 rounded-md border p-3.5 transition-colors',
                      item.status === 'blocked' ? 'border-cinnabar-line bg-cinnabar-wash/40' : 'border-mist-line bg-paper/60',
                    )"
                  >
                    <div class="flex items-start justify-between gap-2">
                      <div class="min-w-0">
                        <p class="text-caption font-medium tabular-nums text-ink-tertiary">第 {{ item.code }} 节</p>
                        <p class="mt-0.5 truncate text-body-sm font-semibold text-ink">{{ item.chapter }}</p>
                      </div>
                      <span :class="cn('inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-0.5 text-caption font-medium', toneClassMap[item.statusTone])">
                        <svg
                          v-if="item.status === 'blocked'"
                          class="size-2.5 shrink-0"
                          viewBox="0 0 10 10"
                          aria-hidden="true"
                        >
                          <circle cx="5" cy="5" r="3.5" class="motion-conflict-pulse fill-current" />
                        </svg>
                        <span v-else :class="item.status === 'running' ? 'motion-ink-drop' : ''" aria-hidden="true">{{ item.statusSymbol }}</span>
                        {{ item.statusLabel }}
                      </span>
                    </div>

                    <p class="text-caption leading-relaxed text-ink-secondary">{{ item.summary }}</p>

                    <div class="mt-auto space-y-1.5 pt-1">
                      <div class="flex items-center justify-between text-caption tabular-nums text-ink-tertiary">
                        <span>{{ item.wordCount }} 字</span>
                        <span>{{ item.progress }}%</span>
                      </div>
                      <div class="h-1.5 w-full overflow-hidden rounded-full bg-mist-line/60">
                        <div
                          :class="cn('h-full rounded-full transition-[width] duration-300', progressBarToneMap[item.statusTone])"
                          :style="{ width: `${item.progress}%` }"
                        />
                      </div>
                    </div>
                  </article>
                </div>

                <!-- 进度表视图（与卡片视图共用同一份 filteredCockpitChapters） -->
                <div v-else class="overflow-x-auto">
                  <table class="w-full min-w-[520px] border-collapse text-left text-caption">
                    <thead class="bg-paper text-ink-secondary">
                      <tr class="border-b border-mist-line">
                        <th class="w-16 px-3 py-2.5 text-center font-medium">序号</th>
                        <th class="px-3 py-2.5 font-medium">章节</th>
                        <th class="px-2.5 py-2.5 font-medium">状态</th>
                        <th class="px-2.5 py-2.5 font-medium">进度</th>
                        <th class="px-2.5 py-2.5 font-medium">连续性</th>
                        <th class="px-3 py-2.5 text-right font-medium">字数</th>
                      </tr>
                    </thead>
                    <tbody class="divide-y divide-mist-line/70">
                      <tr
                        v-for="(item, idx) in filteredCockpitChapters"
                        :key="item.seq"
                        data-demo-cockpit-row
                        class="bg-paper-surface"
                      >
                        <td class="px-3 py-3 text-center font-medium tabular-nums text-ink-tertiary">
                          {{ idx + 1 }}
                        </td>
                        <td class="px-3 py-3 font-medium text-ink">
                          {{ item.chapter }}
                        </td>
                        <td class="px-2.5 py-3">
                          <span :class="cn('inline-flex items-center gap-1 rounded-sm px-2 py-0.5 font-medium whitespace-nowrap', toneClassMap[item.statusTone])">
                            <span aria-hidden="true">{{ item.statusSymbol }}</span>{{ item.statusLabel }}
                          </span>
                        </td>
                        <td class="px-2.5 py-3">
                          <div class="flex items-center gap-2">
                            <div class="h-1.5 w-14 overflow-hidden rounded-full bg-mist-line/60">
                              <div
                                :class="cn('h-full rounded-full', progressBarToneMap[item.statusTone])"
                                :style="{ width: `${item.progress}%` }"
                              />
                            </div>
                            <span class="tabular-nums text-ink-tertiary">{{ item.progress }}%</span>
                          </div>
                        </td>
                        <td class="px-2.5 py-3">
                          <span :class="cn('inline-flex items-center gap-1 rounded-sm px-2 py-0.5 font-medium whitespace-nowrap', toneClassMap[item.continuity.tone])">
                            <span aria-hidden="true">{{ item.continuity.symbol }}</span>{{ item.continuity.label }}
                          </span>
                        </td>
                        <td class="px-3 py-3 text-right tabular-nums text-ink-secondary">
                          {{ item.wordCount }}
                        </td>
                      </tr>
                    </tbody>
                  </table>
                </div>
              </div>

              <aside class="flex flex-col gap-3 rounded-lg border border-cinnabar-line bg-paper-surface p-4 shadow-card">
                <div class="flex items-center gap-2">
                  <span class="flex size-7 shrink-0 items-center justify-center rounded-md bg-cinnabar-wash text-cinnabar">
                    <AlertTriangle class="size-4" aria-hidden="true" />
                  </span>
                  <div>
                    <p class="text-body-sm font-semibold text-ink">冲突处置卡</p>
                    <p class="text-caption text-ink-tertiary">第 4 章 · 渡口无灯</p>
                  </div>
                </div>

                <div class="rounded-md border border-mist-line bg-paper p-3 text-body-sm leading-relaxed text-ink-secondary">
                  第 4 章船期「十月初四」与第 1 章已入账邮戳「十月初二」出现先后倒置，其余章节均已通过校验。
                </div>

                <div class="mt-auto grid gap-2 pt-1">
                  <span class="inline-flex h-8 items-center justify-center gap-1.5 rounded-md border border-mist-line bg-paper-surface px-3 text-caption font-medium text-ink">
                    <MapPin class="size-3.5 text-ink-indigo" aria-hidden="true" />
                    定位正文
                  </span>
                  <span class="inline-flex h-8 items-center justify-center gap-1.5 rounded-md border border-mist-line bg-paper-surface px-3 text-caption font-medium text-ink-secondary">
                    <ShieldCheck class="size-3.5 text-success" aria-hidden="true" />
                    裁定误报
                  </span>
                  <span class="inline-flex h-8 items-center justify-center gap-1.5 rounded-md bg-ink-indigo px-3 text-caption font-medium text-paper-surface">
                    <RefreshCw class="size-3.5" aria-hidden="true" />
                    换版重写
                  </span>
                </div>
              </aside>
            </div>
          </div>
        </TabsPane>

        <!-- 场景 4：知识库与人物谱 -->
        <TabsPane value="canon" class="mt-0">
          <div class="grid gap-4 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.2fr)]">
            <article class="rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card sm:p-5">
              <div class="flex items-start gap-3 border-b border-mist-line pb-3">
                <span class="flex size-10 shrink-0 items-center justify-center rounded-md bg-ink-indigo/10 text-ink-indigo">
                  <UserRound class="size-5" aria-hidden="true" />
                </span>
                <div class="min-w-0 flex-1">
                  <div class="flex flex-wrap items-center gap-2">
                    <p class="font-book text-title font-semibold text-ink">林晚舟</p>
                    <Badge variant="default" class="text-caption">主角 · 档案员</Badge>
                  </div>
                  <p class="mt-0.5 text-caption text-ink-tertiary">别名：晚舟 / 林小姐</p>
                </div>
              </div>

              <dl class="mt-4 grid grid-cols-2 gap-3 text-caption">
                <div class="rounded-md bg-paper p-2.5">
                  <dt class="text-ink-tertiary">年龄设定</dt>
                  <dd class="mt-0.5 text-body-sm font-medium tabular-nums text-ink">26 岁</dd>
                </div>
                <div class="rounded-md bg-paper p-2.5">
                  <dt class="text-ink-tertiary">初登场</dt>
                  <dd class="mt-0.5 text-body-sm font-medium text-ink">第 1 章 · 雨夜来信</dd>
                </div>
                <div class="col-span-2 rounded-md bg-paper p-2.5">
                  <dt class="text-ink-tertiary">随身物件</dt>
                  <dd class="mt-0.5 text-body-sm font-medium text-ink">无落款旧船票（边角半枚青浦邮戳）</dd>
                </div>
              </dl>
            </article>

            <aside class="flex flex-col gap-3 rounded-lg border border-warning/35 bg-paper-surface p-4 shadow-card sm:p-5">
              <div class="flex flex-wrap items-center justify-between gap-2">
                <span class="inline-flex items-center gap-1.5 rounded-sm bg-warning-wash px-2 py-0.5 text-caption font-medium text-warning">
                  <AlertTriangle class="size-3.5" aria-hidden="true" />
                  设定一致性校验
                </span>
                <span class="text-caption text-ink-tertiary">来源 [wiki:12]</span>
              </div>

              <div class="space-y-2.5">
                <div class="rounded-md border border-success/30 bg-success-wash p-3">
                  <p class="inline-flex items-center gap-1 text-caption font-medium text-success">
                    <Check class="size-3.5" aria-hidden="true" />
                    知识库基准 · 已入账
                  </p>
                  <p class="mt-1 text-body-sm text-ink">
                    第 1 章确认：信封中为「无落款船票」，邮戳来自青浦旧局。
                  </p>
                </div>

                <div class="rounded-md border border-cinnabar-line bg-cinnabar-wash p-3">
                  <p class="inline-flex items-center gap-1.5 text-caption font-medium text-cinnabar">
                    <svg class="size-2.5 shrink-0" viewBox="0 0 10 10" aria-hidden="true">
                      <circle cx="5" cy="5" r="3.5" class="motion-conflict-pulse fill-current" />
                    </svg>
                    草稿预警 · 发现出入
                  </p>
                  <p class="mt-1 text-body-sm text-ink">
                    第 9 章草稿出现「印着父亲亲笔签名的船票」，与基准设定矛盾。
                  </p>
                </div>
              </div>

              <p class="mt-auto inline-flex items-center gap-1.5 border-t border-mist-line pt-3 text-caption text-ink-secondary">
                <Compass class="size-3.5 shrink-0 text-ink-indigo" aria-hidden="true" />
                所有审校结论均绑定台账原文，可一键回溯修改。
              </p>
            </aside>
          </div>
        </TabsPane>
      </div>

      <!-- 底栏：循环切换箭头 + 当前幕简介 + 登录态分流 CTA -->
      <div class="flex flex-col gap-3 border-t border-mist-line bg-paper px-4 py-3 sm:flex-row sm:items-center sm:justify-between sm:px-5">
        <div class="flex items-center gap-3">
          <div class="flex shrink-0 items-center gap-2">
            <button
              type="button"
              data-stage-prev
              aria-label="上一场景"
              class="inline-flex size-10 items-center justify-center rounded-full border border-mist-line bg-paper-surface text-ink-secondary shadow-card transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              @click="stepScene(-1)"
            >
              <ChevronLeft class="size-4" aria-hidden="true" />
            </button>
            <button
              type="button"
              data-stage-next
              aria-label="下一场景"
              class="inline-flex size-10 items-center justify-center rounded-full border border-mist-line bg-paper-surface text-ink-secondary shadow-card transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              @click="stepScene(1)"
            >
              <ChevronRight class="size-4" aria-hidden="true" />
            </button>
          </div>
          <p class="min-w-0 text-body-sm text-ink-secondary">
            <span class="font-medium text-ink">{{ activeMeta.label }}</span>
            <span class="mx-1.5 text-ink-tertiary" aria-hidden="true">·</span>
            <span>{{ activeMeta.summary }}</span>
          </p>
        </div>

        <RouterLink
          :to="loggedIn ? '/workbench' : '/register'"
          class="inline-flex shrink-0 items-center gap-1.5 rounded-sm text-body-sm font-medium text-ink-indigo underline-offset-4 transition-colors hover:text-ink hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        >
          {{ loggedIn ? '前往我的创作工作台' : '进入创作台亲手试一试' }}
          <ArrowRight class="size-4" aria-hidden="true" />
        </RouterLink>
      </div>
    </Tabs>
  </section>
</template>

<style scoped>
.stage-dotted-grid {
  background-color: var(--paper-surface);
  background-image: radial-gradient(circle, var(--mist-line) 1.2px, transparent 1.2px);
  background-size: 20px 20px;
}
</style>
