<script setup lang="ts">
/**
 * 创作卷轴（清单 §4.2）：横向四段墨线替代纵向阶段列表。
 * 已过段填墨、当前段笔锋扫开、回锋线标注重写轮次；断笔/墨尽/中止各有墨语。
 * 计算全部委托 utils/pipelineScroll 纯函数；动效只动 transform/opacity。
 */
import { computed } from 'vue'
import type { StreamStage } from '@/composables/sseReducer'
import { buildScrollSegments, scrollOutcome } from '@/utils/pipelineScroll'
import { cn } from '@/utils/cn'

const props = withDefaults(
  defineProps<{
    /** 创作模式决定拓扑（审校强制 REFINED 由调用方换算后传入） */
    mode?: string
    stages: StreamStage[]
    currentStage: StreamStage | null
    running: boolean
    error?: string | null
    degraded?: boolean
    aborted?: boolean
    /** 章节弹窗等窄场景用 */
    compact?: boolean
  }>(),
  { mode: 'REFINED', error: null, degraded: false, aborted: false, compact: false },
)

const outcome = computed(() =>
  scrollOutcome({
    running: props.running,
    error: props.error,
    degraded: props.degraded,
    aborted: props.aborted,
  }),
)

const segments = computed(() =>
  buildScrollSegments(props.mode, props.stages, props.currentStage, outcome.value),
)

/** 回锋轮次：挂在落笔段，弧线从审校回勾 */
const returnRound = computed(() => segments.value.find((s) => s.code === 'WRITING')?.round ?? 0)

const booting = computed(
  () => outcome.value === 'running' && !segments.value.some((s) => s.state === 'active'),
)

const ariaLabel = computed(() => {
  const active = segments.value.find((s) => s.state === 'active')
  if (outcome.value === 'done' || outcome.value === 'faded') return '流水线已完成'
  if (outcome.value === 'broken') return '流水线失败'
  if (outcome.value === 'stopped') return '流水线已中止'
  if (active) {
    return `流水线：${active.name}进行中${active.round ? `，第${active.round}轮重写` : ''}`
  }
  return '流水线启动中'
})

/** 墨线状态：指向下一段（i → i+1），下一段 active 时笔锋扫开 */
function barClass(i: number): string {
  const current = segments.value[i]
  const next = segments.value[i + 1]
  if (!next) return 'scroll-bar--mist'
  if (!next.inTopology || !current.inTopology) return 'scroll-bar--folded'
  if (next.state === 'active') return cn('scroll-bar--ink', 'motion-brush-sweep')
  if (next.state === 'done') return 'scroll-bar--ink'
  return 'scroll-bar--mist'
}

function nodeClass(seg: (typeof segments.value)[number]): string {
  if (!seg.inTopology) return 'scroll-node--folded'
  if (seg.state === 'active') return 'scroll-node--active'
  if (seg.state === 'done') return 'scroll-node--done'
  return 'scroll-node--pending'
}
</script>

<template>
  <div
    data-pipeline-scroll
    :data-outcome="outcome"
    :data-variant="compact ? 'compact' : 'full'"
    class="relative w-full select-none"
    :class="returnRound ? 'pb-4' : ''"
    role="img"
    :aria-label="ariaLabel"
  >
    <ol class="m-0 flex list-none p-0">
      <li
        v-for="(seg, i) in segments"
        :key="seg.code"
        class="relative flex flex-1 flex-col items-center"
        :data-seg-code="seg.code"
        :data-seg-state="seg.inTopology ? seg.state : 'pending'"
        :data-seg-folded="seg.inTopology ? undefined : 'true'"
      >
        <!-- 墨线：从本段节点中心伸向下一段节点中心 -->
        <span
          v-if="i < segments.length - 1"
          class="scroll-bar"
          :class="barClass(i)"
          aria-hidden="true"
        />
        <span class="scroll-node" :class="nodeClass(seg)" aria-hidden="true" />
        <span class="scroll-label" :class="{ 'scroll-label--folded': !seg.inTopology }">
          {{ seg.name }}
        </span>
        <span v-if="seg.code === 'WRITING' && seg.round" data-round-badge class="scroll-round">
          回 {{ seg.round }}
        </span>
        <span v-if="outcome === 'broken' && seg.state === 'active'" class="scroll-break">断</span>
      </li>
    </ol>

    <!-- 回锋弧线：审校 → 落笔 -->
    <svg
      v-if="returnRound"
      :key="returnRound"
      class="scroll-arc motion-ink-land"
      viewBox="0 0 24 12"
      preserveAspectRatio="none"
      aria-hidden="true"
    >
      <path d="M 23.5 1 C 18.5 10.5, 5.5 10.5, 0.5 1" />
    </svg>

    <span v-if="outcome === 'faded'" class="scroll-faded" aria-hidden="true">墨尽</span>

    <p v-if="booting" data-boot class="m-0 mt-1.5 animate-pulse text-center text-caption text-ink-tertiary">
      管道启动中…
    </p>
  </div>
</template>

<style scoped>
.scroll-bar {
  position: absolute;
  top: 4px;
  left: 50%;
  width: 100%;
  height: 2px;
  border-radius: 1px;
}

.scroll-bar--ink {
  background: var(--ink-indigo);
}

.scroll-bar--mist {
  background: var(--mist-line);
}

.scroll-bar--folded {
  background: repeating-linear-gradient(90deg, var(--mist-line) 0 3px, transparent 3px 6px);
}

.scroll-node {
  width: 9px;
  height: 9px;
  border-radius: 9999px;
}

.scroll-node--done {
  background: var(--ink-indigo);
}

.scroll-node--active {
  background: var(--cinnabar);
  box-shadow: 0 0 0 3px rgba(180, 68, 59, 0.16);
}

.scroll-node--pending {
  background: transparent;
  border: 1.5px solid var(--mist);
}

.scroll-node--folded {
  width: 5px;
  height: 5px;
  background: var(--mist-line);
}

.scroll-label {
  margin-top: 6px;
  font-size: 11px;
  line-height: 1.4;
  color: var(--ink-secondary);
}

.scroll-label--folded {
  visibility: hidden;
}

.scroll-round {
  font-size: 10px;
  line-height: 1.2;
  color: var(--cinnabar);
}

.scroll-break {
  font-size: 10px;
  line-height: 1.2;
  color: var(--cinnabar);
}

/* 断笔：当前段节点变空心朱圈 */
[data-outcome='broken'] .scroll-node--active {
  background: transparent;
  border: 1.5px solid var(--cinnabar);
  box-shadow: none;
}

/* 中止：墨线收虚线 */
[data-outcome='stopped'] .scroll-bar--ink {
  background: repeating-linear-gradient(90deg, var(--ink-indigo) 0 5px, transparent 5px 9px);
}

/* 墨尽：线尾淡化 */
[data-outcome='faded'] .scroll-bar--ink {
  opacity: 0.45;
}

.scroll-faded {
  position: absolute;
  right: 0;
  bottom: 0;
  font-size: 10px;
  color: var(--mist);
}

.scroll-arc {
  position: absolute;
  bottom: 0;
  left: 37.5%;
  width: 25%;
  height: 12px;
}

.scroll-arc path {
  fill: none;
  stroke: var(--cinnabar-line);
  stroke-width: 1;
}

/* 章节弹窗紧凑变体 */
[data-variant='compact'] .scroll-node {
  width: 7px;
  height: 7px;
}

[data-variant='compact'] .scroll-node--folded {
  width: 4px;
  height: 4px;
}

[data-variant='compact'] .scroll-bar {
  top: 3px;
}

[data-variant='compact'] .scroll-label {
  margin-top: 4px;
  font-size: 10px;
}
</style>
