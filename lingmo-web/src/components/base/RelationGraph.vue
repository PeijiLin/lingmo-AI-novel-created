<script setup lang="ts">
/**
 * 人物关系谱画布（纯 SVG + 稳定布局，不引入 d3）。
 * 节点=角色印章，边=关系墨线；章节演化由外层传入 edge.state，画布本身不重排节点。
 */
import { computed, ref } from 'vue'
import { Button } from '@/components/ui'
import InkEmpty from './InkEmpty.vue'
import {
  edgeWidth,
  nodeRadius,
  relationTone,
  type RelationEdgeView,
  type RelationNodeView,
} from '@/utils/relationGraph'

const props = withDefaults(
  defineProps<{
    nodes: RelationNodeView[]
    edges: RelationEdgeView[]
    /** 聚焦时的一跳集合；为 null 表示不聚焦 */
    highlightIds?: number[] | null
    /** 有人审待办的角色 ID，显示朱砂脉冲环 */
    conflictIds?: number[]
  }>(),
  { highlightIds: null, conflictIds: () => [] },
)

const emit = defineEmits<{
  select: [characterId: number]
  review: [characterId: number]
  /** 空态动作：去建角色卡（由外层面板决定落点） */
  gotoCards: []
}>()

const scale = ref(1)
const EMPTY_HINT = '还没有关系边。去角色卡补一条关系，图谱会自己长出来。'

const positions = computed(() => new Map(props.nodes.map((node) => [node.id, node])))
const highlighted = computed(() =>
  props.highlightIds == null ? null : new Set(props.highlightIds),
)
const conflicts = computed(() => new Set(props.conflictIds))
/** 未来边（chapterFrom 未到）不画笔；历史边保留虚线 */
const visibleEdges = computed(() => props.edges.filter((edge) => edge.state !== 'future'))

function toneStroke(type?: string): string {
  const tone = relationTone(type)
  if (tone === 'enemy') return 'var(--cinnabar)'
  if (tone === 'bond') return 'var(--ink-indigo)'
  return 'var(--ink-secondary)'
}

function nodeDim(id: number): boolean {
  return highlighted.value != null && !highlighted.value.has(id)
}

function edgeDim(edge: RelationEdgeView): boolean {
  return highlighted.value != null && (!highlighted.value.has(edge.from) || !highlighted.value.has(edge.to))
}

function titleOf(edge: RelationEdgeView): string {
  return `${edge.type ?? '关系'}${edge.description ? ` · ${edge.description}` : ''}`
}
</script>

<template>
  <div class="flex h-full min-h-0 flex-col">
    <div class="flex items-center gap-2 border-b border-mist-line px-3 py-2">
      <span class="font-book text-xs font-semibold text-ink">人物关系谱</span>
      <span class="text-caption text-ink-tertiary">{{ nodes.length }} 位角色 · {{ visibleEdges.length }} 条关系</span>
      <div class="ml-auto flex items-center gap-1">
        <Button variant="ghost" size="sm" aria-label="放大" @click="scale = Math.min(1.8, scale + 0.2)">+</Button>
        <Button variant="ghost" size="sm" aria-label="缩小" @click="scale = Math.max(0.6, scale - 0.2)">−</Button>
        <Button variant="ghost" size="sm" @click="scale = 1">重置</Button>
      </div>
    </div>

    <div class="relative min-h-0 flex-1 overflow-hidden bg-paper">
      <InkEmpty v-if="nodes.length === 0" :text="EMPTY_HINT">
        <template #action>
          <Button variant="outline" size="sm" @click="emit('gotoCards')">去建角色卡</Button>
        </template>
      </InkEmpty>
      <template v-else>
        <svg viewBox="-300 -260 600 520" class="size-full" role="img" aria-label="人物关系谱">
          <g data-graph-canvas :transform="`scale(${scale})`">
            <line
              v-for="edge in visibleEdges"
              :key="`e-${edge.id ?? `${edge.from}-${edge.to}`}`"
              :data-edge-id="edge.id"
              :data-edge-state="edge.state"
              :x1="positions.get(edge.from)?.x ?? 0"
              :y1="positions.get(edge.from)?.y ?? 0"
              :x2="positions.get(edge.to)?.x ?? 0"
              :y2="positions.get(edge.to)?.y ?? 0"
              :stroke="toneStroke(edge.type)"
              :stroke-width="edgeWidth(edge.intensity)"
              :stroke-dasharray="edge.state === 'historical' ? '5 4' : undefined"
              :opacity="edge.state === 'historical' ? 0.55 : 1"
              :class="edgeDim(edge) ? 'relation-dim' : ''"
              class="transition-opacity duration-150"
              fill="none"
            >
              <title>{{ titleOf(edge) }}</title>
            </line>

            <g
              v-for="node in nodes"
              :key="`n-${node.id}`"
              :data-node-id="node.id"
              :data-synced="String(node.synced)"
              :data-conflict="conflicts.has(node.id) ? 'true' : undefined"
              :transform="`translate(${node.x}, ${node.y})`"
              :class="nodeDim(node.id) ? 'relation-dim' : ''"
              class="cursor-pointer outline-none transition-opacity duration-150 focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              role="button"
              tabindex="0"
              @click="emit('select', node.id)"
              @keydown.enter="emit('select', node.id)"
              @keydown.space.prevent="emit('select', node.id)"
            >
              <circle
                v-if="conflicts.has(node.id)"
                data-conflict-ring
                class="motion-conflict-pulse cursor-pointer"
                :r="nodeRadius(node.degree) + 7"
                fill="none"
                stroke="var(--cinnabar)"
                stroke-width="1.5"
                role="button"
                tabindex="0"
                :aria-label="`查看 ${node.name} 的人审待办`"
                @click.stop="emit('review', node.id)"
                @keydown.enter.stop="emit('review', node.id)"
              />
              <circle
                :r="nodeRadius(node.degree)"
                :fill="node.synced ? 'var(--ink-indigo)' : 'var(--paper-surface)'"
                fill-opacity="0.14"
                :stroke="node.synced ? 'var(--ink-indigo)' : 'var(--mist)'"
                stroke-width="1.5"
                :stroke-dasharray="node.synced ? undefined : '3 3'"
              />
              <text :y="nodeRadius(node.degree) + 14" text-anchor="middle" class="fill-ink font-book text-caption">
                {{ node.name }}
              </text>
              <title>{{ node.name }} · {{ node.degree }} 条关系</title>
            </g>
          </g>
        </svg>
        <p
          v-if="visibleEdges.length === 0"
          class="pointer-events-none absolute inset-x-4 bottom-4 text-center text-caption leading-relaxed text-ink-tertiary"
        >
          {{ EMPTY_HINT }}
        </p>
      </template>
    </div>

    <div class="flex flex-wrap items-center gap-3 border-t border-mist-line px-3 py-2 text-caption text-ink-tertiary">
      <span class="flex items-center gap-1"><span class="h-px w-4 bg-ink-indigo" />当前</span>
      <span class="flex items-center gap-1"><span class="h-px w-4 border-t border-dashed border-mist" />历史失效</span>
      <span class="flex items-center gap-1"><span class="size-2 rounded-full border border-dashed border-mist" />未同步正典</span>
      <span class="flex items-center gap-1"><span class="size-2 rounded-full border border-cinnabar" />朱砂脉冲 = 人审待办</span>
      <span class="ml-auto">线宽 = 关系强度</span>
    </div>
  </div>
</template>

<style scoped>
.relation-dim {
  opacity: 0.16;
}
</style>
