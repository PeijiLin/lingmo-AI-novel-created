<script setup lang="ts">
/**
 * 落地页多智能体架构动态流程图（纸墨 2.0）。
 * 1:1 映射后端 CreationPipelineService / CreationMode 真实拓扑，纯 CSS + SVG + 语义令牌渲染，
 * 零硬编码色值、零外部依赖、支持纸白 / 护眼 / 夜墨三套主题。
 */
import { computed, ref, type Component } from 'vue'
import {
  BookOpen,
  Check,
  GitFork,
  Minus,
  PenLine,
  RotateCcw,
  ScanSearch,
  ShieldCheck,
  Sparkles,
  Waypoints,
  Workflow,
} from 'lucide-vue-next'
import { Badge, SegmentedControl, type SegmentedOption } from '@/components/ui'
import { cn } from '@/utils/cn'

type ArchMode = 'FAST' | 'STANDARD' | 'REFINED' | 'PRECISE'
type ArchNodeId = 'intent' | 'planner' | 'writer' | 'critic' | 'polisher'

interface ArchNodeMeta {
  id: ArchNodeId
  order: string
  title: string
  role: string
  desc: string
  icon: Component
}

interface ArchModeMeta {
  value: ArchMode
  label: string
  cost: string
  costVariant: 'default' | 'success' | 'warning' | 'outline'
  activeNodes: ReadonlyArray<ArchNodeId>
  pathLabel: string
  summary: string
}

const MODE_OPTIONS: SegmentedOption[] = [
  { label: 'FAST', value: 'FAST', attrs: { 'data-arch-mode-fast': '' } },
  { label: 'STANDARD', value: 'STANDARD', attrs: { 'data-arch-mode-standard': '' } },
  { label: 'REFINED', value: 'REFINED', attrs: { 'data-arch-mode-refined': '' } },
  { label: 'PRECISE', value: 'PRECISE', attrs: { 'data-arch-mode-precise': '' } },
]

const NODES: ReadonlyArray<ArchNodeMeta> = [
  {
    id: 'intent',
    order: '01',
    title: '意图与门控',
    role: 'InputGuard',
    desc: '安全校验、预算守卫与上下文装配',
    icon: ShieldCheck,
  },
  {
    id: 'planner',
    order: '02',
    title: 'Planner',
    role: '章节规划',
    desc: '拆解大纲节点并声明本节伏笔',
    icon: Waypoints,
  },
  {
    id: 'writer',
    order: '03',
    title: 'Writer',
    role: '流式执笔',
    desc: '消费大纲与检索结果生成正文',
    icon: PenLine,
  },
  {
    id: 'critic',
    order: '04',
    title: 'Critic',
    role: '审校回路',
    desc: '质量评审与规则校验，按需打回重写',
    icon: ScanSearch,
  },
  {
    id: 'polisher',
    order: '05',
    title: 'Polisher',
    role: '润色定稿',
    desc: '文风抛光、终稿复核与产物落账',
    icon: Sparkles,
  },
]

const MODE_CONFIG: Record<ArchMode, ArchModeMeta> = {
  FAST: {
    value: 'FAST',
    label: 'FAST · 灵感速记',
    cost: '1× 成本',
    costVariant: 'success',
    activeNodes: ['intent', 'writer'],
    pathLabel: '意图与门控 → Writer',
    summary: '跳过规划、审校与润色，直达流式执笔，适合快速抓灵感与草拟段落。',
  },
  STANDARD: {
    value: 'STANDARD',
    label: 'STANDARD · 日常创作',
    cost: '2–4× 成本',
    costVariant: 'default',
    activeNodes: ['intent', 'writer', 'critic'],
    pathLabel: '意图与门控 → Writer ⇄ Critic',
    summary: '跳过前置规划，启用 Writer + Critic 重写闭环（1–3 轮），平衡速度与质量。',
  },
  REFINED: {
    value: 'REFINED',
    label: 'REFINED · 精修定稿',
    cost: '5–8× 成本',
    costVariant: 'default',
    activeNodes: ['intent', 'planner', 'writer', 'critic', 'polisher'],
    pathLabel: '意图与门控 → Planner → Writer ⇄ Critic → Polisher',
    summary: '五节点完整编排，覆盖规划、执笔、审校回路与润色复核，适合主力章节定稿。',
  },
  PRECISE: {
    value: 'PRECISE',
    label: 'PRECISE · 实验双稿',
    cost: '8–12× 成本',
    costVariant: 'warning',
    activeNodes: ['intent', 'planner', 'writer', 'critic', 'polisher'],
    pathLabel: '意图与门控 → Planner → Writer（甲/乙双稿并行）⇄ Critic → Polisher',
    summary: '在精修全链路基础上并发生成甲/乙双稿择优，适合高关键度转折章。',
  },
}

const mode = ref<ArchMode>('REFINED')

const activeMeta = computed(() => MODE_CONFIG[mode.value])
const isBypassActive = computed(() => mode.value === 'FAST' || mode.value === 'STANDARD')

function handleModeChange(value: string) {
  if (value === 'FAST' || value === 'STANDARD' || value === 'REFINED' || value === 'PRECISE') {
    mode.value = value
  }
}

function isNodeActive(id: ArchNodeId): boolean {
  return activeMeta.value.activeNodes.includes(id)
}

/** 相邻节点连线（索引 i 表示 NODES[i] → NODES[i+1]）是否处于激活状态。 */
function isDirectEdgeActive(index: number): boolean {
  const from = NODES[index]?.id
  const to = NODES[index + 1]?.id
  if (!from || !to) return false
  return isNodeActive(from) && isNodeActive(to)
}

/** 底座总线分叉：Planner / Writer / Critic 激活时点亮对应的下行虚线。 */
const isPlannerBusActive = computed(() => isNodeActive('planner'))
const isWriterBusActive = computed(() => isNodeActive('writer'))
const isCriticBusActive = computed(() => isNodeActive('critic'))
const isLedgerBusActive = computed(() => isNodeActive('planner') || isNodeActive('critic'))
</script>

<template>
  <section
    data-architecture-flow
    :data-active-mode="mode"
    aria-labelledby="arch-flow-title"
    class="rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card sm:p-6"
  >
    <!-- 顶部标题与模式切换 -->
    <div class="flex flex-col gap-3 border-b border-mist-line pb-4 lg:flex-row lg:items-end lg:justify-between">
      <div class="min-w-0">
        <p class="inline-flex items-center gap-1.5 text-caption font-medium text-ink-indigo">
          <Workflow class="size-3.5 shrink-0" aria-hidden="true" />
          <span>多智能体编排拓扑 · CreationMode</span>
        </p>
        <h2
          id="arch-flow-title"
          class="mt-1 font-book text-title font-semibold text-ink sm:text-h2"
        >
          四档流水线，阶段顺序由业务代码锁死
        </h2>
        <p class="mt-1 text-body-sm text-ink-secondary">
          切换档位预览真实节点启用、跳过直连与底座检索联动；模型只负责生成，不接管流程控制权。
        </p>
      </div>

      <div class="max-w-full overflow-x-auto pb-0.5 lg:shrink-0">
        <SegmentedControl
          :model-value="mode"
          :options="MODE_OPTIONS"
          size="sm"
          aria-label="切换多智能体创作模式"
          @update:model-value="handleModeChange"
        />
      </div>
    </div>

    <!-- 桌面端跳过连线轨（FAST / STANDARD：意图与门控 越过 Planner 直连 Writer） -->
    <div class="mt-4 hidden md:block" aria-hidden="true">
      <div class="relative h-8">
        <svg
          v-if="isBypassActive"
          viewBox="0 0 1000 32"
          preserveAspectRatio="none"
          class="h-8 w-full overflow-visible"
          fill="none"
        >
          <path
            d="M 100 30 L 100 10 L 500 10 L 500 28"
            stroke="var(--ink-indigo)"
            stroke-width="2"
            stroke-dasharray="6 6"
            stroke-linejoin="round"
            vector-effect="non-scaling-stroke"
            class="motion-flow-dash"
          />
        </svg>
        <div
          v-if="isBypassActive"
          class="pointer-events-none absolute left-[30%] top-0 -translate-x-1/2 rounded-sm border border-ink-indigo/25 bg-paper-surface px-2 py-0.5 text-caption font-medium text-ink-indigo"
        >
          跳过 Planner · 直达 Writer
        </div>
        <div
          v-else
          class="flex h-full items-center justify-between text-caption text-ink-tertiary"
        >
          <span>完整五阶段顺序执行 · 阶段产物实时落库</span>
          <span class="tabular-nums">重写回路上限 1–3 轮</span>
        </div>
      </div>
    </div>

    <!-- 五节点流水线主体（桌面横向 / 移动纵向零横向溢出） -->
    <div class="mt-3 flex flex-col md:mt-1 md:flex-row md:items-stretch">
      <template v-for="(node, index) in NODES" :key="node.id">
        <article
          :data-arch-node="node.id"
          :data-active="String(isNodeActive(node.id))"
          :class="cn(
            'relative flex min-w-0 flex-1 flex-col rounded-md border p-3 transition-all duration-200 md:px-2.5 md:py-3 lg:p-3.5',
            isNodeActive(node.id)
              ? 'border-ink-indigo/40 bg-paper-surface shadow-card'
              : 'border-dashed border-mist-line bg-paper/70 text-ink-tertiary',
          )"
        >
          <!-- 节点序号 + 双通道启用态 -->
          <div class="flex items-center justify-between gap-1.5">
            <span
              :class="cn(
                'text-caption font-medium tabular-nums',
                isNodeActive(node.id) ? 'text-ink-indigo' : 'text-ink-tertiary',
              )"
            >
              {{ node.order }}
            </span>

            <span
              v-if="isNodeActive(node.id)"
              class="inline-flex shrink-0 items-center gap-0.5 rounded-sm bg-success-wash px-1.5 py-0.5 text-caption font-medium text-success"
            >
              <Check class="size-3 shrink-0" aria-hidden="true" />
              <span>启用</span>
            </span>
            <span
              v-else
              class="inline-flex shrink-0 items-center gap-0.5 rounded-sm border border-mist-line bg-paper px-1.5 py-0.5 text-caption font-medium text-ink-tertiary"
            >
              <Minus class="size-3 shrink-0" aria-hidden="true" />
              <span>跳过</span>
            </span>
          </div>

          <!-- 图标 + 名称 -->
          <div class="mt-2.5 flex items-start gap-2 md:flex-col md:gap-1.5 lg:flex-row lg:items-center lg:gap-2">
            <span
              :class="cn(
                'flex size-7 shrink-0 items-center justify-center rounded-sm border',
                isNodeActive(node.id)
                  ? 'border-ink-indigo/25 bg-ink-indigo/10 text-ink-indigo'
                  : 'border-mist-line bg-paper text-ink-tertiary',
              )"
              aria-hidden="true"
            >
              <component :is="node.icon" class="size-4" />
            </span>

            <div class="min-w-0">
              <h3
                :class="cn(
                  'truncate text-body-sm font-semibold md:text-caption lg:text-body-sm',
                  isNodeActive(node.id) ? 'text-ink' : 'text-ink-secondary',
                )"
              >
                {{ node.title }}
              </h3>
              <p class="truncate text-caption text-ink-tertiary">
                {{ node.role }}
              </p>
            </div>
          </div>

          <!-- 职责描述 -->
          <p class="mt-2 text-caption leading-relaxed text-ink-secondary">
            {{ node.desc }}
          </p>

          <!-- PRECISE 双稿并行标识（仅 PRECISE 渲染于 Writer 节点） -->
          <div
            v-if="node.id === 'writer' && mode === 'PRECISE'"
            data-arch-dual-draft
            class="mt-2.5 inline-flex w-fit max-w-full items-center gap-1 rounded-sm border border-warning/35 bg-warning-wash px-1.5 py-0.5 text-caption font-medium text-warning"
          >
            <GitFork class="size-3 shrink-0" aria-hidden="true" />
            <span class="truncate">甲/乙双稿并行</span>
          </div>

          <!-- Critic 重写回路标识 -->
          <div
            v-else-if="node.id === 'critic' && isNodeActive('critic')"
            class="mt-2.5 inline-flex w-fit max-w-full items-center gap-1 rounded-sm bg-ink-indigo/10 px-1.5 py-0.5 text-caption font-medium text-ink-indigo"
          >
            <RotateCcw class="size-3 shrink-0" aria-hidden="true" />
            <span class="truncate">重写回路 1–3 轮</span>
          </div>

          <!-- 移动端跳过直连提示 -->
          <p
            v-if="node.id === 'writer' && isBypassActive"
            class="mt-2 text-caption font-medium text-ink-indigo md:hidden"
          >
            ↳ 已跳过 Planner，由意图与门控直达
          </p>
        </article>

        <!-- 节点间连接箭头：桌面端横向 / 移动端纵向 -->
        <template v-if="index < NODES.length - 1">
          <!-- 桌面横向虚线连接器 -->
          <div
            class="hidden shrink-0 items-center justify-center md:flex md:w-4 lg:w-7"
            aria-hidden="true"
          >
            <svg viewBox="0 0 28 24" class="h-6 w-full overflow-visible" fill="none">
              <line
                x1="0"
                y1="12"
                x2="23"
                y2="12"
                :stroke="isDirectEdgeActive(index) ? 'var(--ink-indigo)' : 'var(--mist-line)'"
                stroke-width="2"
                stroke-dasharray="6 6"
                stroke-linecap="round"
                :class="isDirectEdgeActive(index) ? 'motion-flow-dash' : ''"
              />
              <path
                d="M19 8L24 12L19 16"
                :stroke="isDirectEdgeActive(index) ? 'var(--ink-indigo)' : 'var(--mist-line)'"
                stroke-width="1.8"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </div>

          <!-- 移动纵向虚线连接器 -->
          <div class="flex justify-center py-0.5 md:hidden" aria-hidden="true">
            <svg viewBox="0 0 24 22" class="h-5 w-6" fill="none">
              <line
                x1="12"
                y1="0"
                x2="12"
                y2="17"
                :stroke="isDirectEdgeActive(index) ? 'var(--ink-indigo)' : 'var(--mist-line)'"
                stroke-width="2"
                stroke-dasharray="6 6"
                stroke-linecap="round"
                :class="isDirectEdgeActive(index) ? 'motion-flow-dash' : ''"
              />
              <path
                d="M8 14L12 19L16 14"
                :stroke="isDirectEdgeActive(index) ? 'var(--ink-indigo)' : 'var(--mist-line)'"
                stroke-width="1.8"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </div>
        </template>
      </template>
    </div>

    <!-- 桌面端下行总线 SVG 连接 -->
    <div class="hidden md:block" aria-hidden="true">
      <svg viewBox="0 0 1000 36" preserveAspectRatio="none" class="h-9 w-full" fill="none">
        <!-- Planner / Writer / Critic 汇入共享总线 -->
        <line
          x1="300"
          y1="0"
          x2="300"
          y2="18"
          :stroke="isPlannerBusActive ? 'var(--ink-indigo)' : 'var(--mist-line)'"
          stroke-width="1.5"
          stroke-dasharray="6 6"
          vector-effect="non-scaling-stroke"
          :class="isPlannerBusActive ? 'motion-flow-dash' : ''"
        />
        <line
          x1="500"
          y1="0"
          x2="500"
          y2="18"
          :stroke="isWriterBusActive ? 'var(--ink-indigo)' : 'var(--mist-line)'"
          stroke-width="1.5"
          stroke-dasharray="6 6"
          vector-effect="non-scaling-stroke"
          :class="isWriterBusActive ? 'motion-flow-dash' : ''"
        />
        <line
          x1="700"
          y1="0"
          x2="700"
          y2="18"
          :stroke="isCriticBusActive ? 'var(--ink-indigo)' : 'var(--mist-line)'"
          stroke-width="1.5"
          stroke-dasharray="6 6"
          vector-effect="non-scaling-stroke"
          :class="isCriticBusActive ? 'motion-flow-dash' : ''"
        />
        <!-- 水平总轨 -->
        <line
          x1="250"
          y1="18"
          x2="750"
          y2="18"
          stroke="var(--ink-indigo)"
          stroke-width="1.5"
          stroke-opacity="0.45"
          stroke-dasharray="6 6"
          vector-effect="non-scaling-stroke"
          class="motion-flow-dash"
        />
        <!-- 分流至左 / 右底座卡 -->
        <line
          x1="250"
          y1="18"
          x2="250"
          y2="36"
          :stroke="isWriterBusActive ? 'var(--ink-indigo)' : 'var(--mist-line)'"
          stroke-width="1.5"
          stroke-dasharray="6 6"
          vector-effect="non-scaling-stroke"
        />
        <line
          x1="750"
          y1="18"
          x2="750"
          y2="36"
          :stroke="isLedgerBusActive ? 'var(--success)' : 'var(--mist-line)'"
          stroke-width="1.5"
          stroke-dasharray="6 6"
          vector-effect="non-scaling-stroke"
        />
      </svg>
    </div>

    <!-- 移动端总线过渡 -->
    <div class="flex justify-center py-2 md:hidden" aria-hidden="true">
      <span class="h-4 w-px border-l border-dashed border-ink-indigo/40" />
    </div>

    <!-- 双底座能力总线 -->
    <div class="grid grid-cols-1 gap-3 md:grid-cols-2">
      <div class="flex items-start gap-3 rounded-md border border-mist-line bg-paper p-3.5">
        <span
          class="flex size-8 shrink-0 items-center justify-center rounded-sm bg-ink-indigo/10 text-ink-indigo"
          aria-hidden="true"
        >
          <BookOpen class="size-4" />
        </span>
        <div class="min-w-0 flex-1">
          <div class="flex flex-wrap items-center gap-2">
            <h3 class="text-body-sm font-semibold text-ink">
              Wiki 正典 + pgvector RAG 路由
            </h3>
            <Badge variant="default" size="sm">检索底座</Badge>
          </div>
          <p class="mt-1 text-caption leading-relaxed text-ink-secondary">
            别名实体定位 → SETTING 设定切片 → 向量相似度回退，输出带 [wiki:id] 来源溯源。
          </p>
        </div>
      </div>

      <div class="flex items-start gap-3 rounded-md border border-mist-line bg-paper p-3.5">
        <span
          class="flex size-8 shrink-0 items-center justify-center rounded-sm bg-success-wash text-success"
          aria-hidden="true"
        >
          <ShieldCheck class="size-4" />
        </span>
        <div class="min-w-0 flex-1">
          <div class="flex flex-wrap items-center gap-2">
            <h3 class="text-body-sm font-semibold text-ink">
              世界观规则台账 · 时间线/状态/冲突拦截
            </h3>
            <Badge :variant="isLedgerBusActive ? 'success' : 'mist'" size="sm">
              {{ isLedgerBusActive ? '校验联动' : '终稿记账' }}
            </Badge>
          </div>
          <p class="mt-1 text-caption leading-relaxed text-ink-secondary">
            人物属性账本与伏笔 PLANT/RESOLVE 记账联动，在审校阶段拦截时间线与设定出入。
          </p>
        </div>
      </div>
    </div>

    <!-- 底部当前模式摘要栏（随模式切换执行 motion-content-in） -->
    <div
      :key="mode"
      class="motion-content-in mt-4 flex flex-col gap-2.5 rounded-md border border-mist-line bg-paper px-3.5 py-3 sm:flex-row sm:items-center sm:justify-between"
    >
      <div class="min-w-0 space-y-1">
        <div class="flex flex-wrap items-center gap-2">
          <span class="text-body-sm font-semibold text-ink">{{ activeMeta.label }}</span>
          <Badge :variant="activeMeta.costVariant" size="sm" class="tabular-nums">
            {{ activeMeta.cost }}
          </Badge>
        </div>
        <p class="text-caption text-ink-secondary">
          执行路径：<span class="font-medium text-ink">{{ activeMeta.pathLabel }}</span>
        </p>
        <p class="text-caption text-ink-secondary">
          {{ activeMeta.summary }}
        </p>
      </div>

      <p class="shrink-0 text-caption text-ink-tertiary sm:max-w-[230px] sm:text-right">
        Planner / Critic / Polisher 异常时自动优雅降级，不阻塞执笔主链路。
      </p>
    </div>
  </section>
</template>
