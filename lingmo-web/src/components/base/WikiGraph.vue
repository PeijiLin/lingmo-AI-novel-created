<script setup lang="ts">
/**
 * Wiki 知识图谱（纯 SVG + 三角函数布局，不引入 d3/echarts）
 * 中心模式：当前页一跳/二跳；全景模式：类型分簇。节点 > 80 自动聚合为类型节点。
 */
import { computed, ref } from 'vue'
import type { WikiGraphData, WikiGraphEdge, WikiGraphNode } from '@/api/types'
import { Button } from '@/components/ui'
import InkEmpty from './InkEmpty.vue'

const props = withDefaults(
  defineProps<{
    data: WikiGraphData | null
    centerId?: number
    /** P2 v2：只显示指定实体类型；空/未传显示全部 */
    entityTypes?: string[]
    /** P2 v2：「只看本章」——只保留 presentPageIds 命中的节点 */
    onlyChapter?: boolean
    presentPageIds?: Set<number>
  }>(),
  { data: null, entityTypes: undefined, onlyChapter: false, presentPageIds: undefined },
)

const emit = defineEmits<{ select: [pageId: number] }>()

const AGGREGATE_THRESHOLD = 80
const mode = ref<'center' | 'panorama'>('center')
const scale = ref(1)

/** P2 v2：实体类型筛选 + 本章出现过滤，先于聚合与布局。 */
const baseData = computed<WikiGraphData>(() => {
  const source = props.data ?? { nodes: [], edges: [] }
  let nodes = source.nodes
  let edges = source.edges
  if (props.entityTypes && props.entityTypes.length > 0) {
    const allow = new Set(props.entityTypes)
    nodes = nodes.filter((n) => allow.has(n.entityType ?? ''))
    const kept = new Set<number>()
    for (const n of nodes) if (n.id != null) kept.add(n.id)
    edges = edges.filter((e) => e.from != null && e.to != null && kept.has(e.from) && kept.has(e.to))
  }
  if (props.onlyChapter) {
    const present = props.presentPageIds ?? new Set<number>()
    nodes = nodes.filter((n) => n.id != null && present.has(n.id))
    const kept = new Set<number>()
    for (const n of nodes) if (n.id != null) kept.add(n.id)
    edges = edges.filter((e) => e.from != null && e.to != null && kept.has(e.from) && kept.has(e.to))
  }
  return { nodes, edges }
})

const aggregated = computed(() => baseData.value.nodes.length > AGGREGATE_THRESHOLD)

const display = computed<WikiGraphData>(() => {
  const data = baseData.value
  if (!aggregated.value) return data
  const counts = new Map<string, number>()
  for (const node of data.nodes) {
    const type = node.entityType || 'OTHER'
    counts.set(type, (counts.get(type) ?? 0) + 1)
  }
  const typeIds = new Map<string, number>()
  const typeLabels: Record<string, string> = {
    CHARACTER: '角色', LOCATION: '地点', FACTION: '势力', ITEM: '物品', WORLD_RULE: '世界规则',
  }
  const nodes: WikiGraphNode[] = [...counts.entries()].map(([type, count]) => {
    const id = -(type.charCodeAt(0) * 1000 + type.length)
    typeIds.set(type, id)
    return { id, pageId: id, entityType: type, title: `${typeLabels[type] ?? type} (${count})`, status: 'CANON' }
  })
  const pairCount = new Map<string, number>()
  for (const edge of data.edges) {
    const fromType = data.nodes.find((n) => n.id === edge.from)?.entityType || 'OTHER'
    const toType = data.nodes.find((n) => n.id === edge.to)?.entityType || 'OTHER'
    if (fromType === toType) continue
    const key = [fromType, toType].sort().join('|')
    pairCount.set(key, (pairCount.get(key) ?? 0) + 1)
  }
  const edges: WikiGraphEdge[] = [...pairCount.entries()].map(([key, count]) => {
    const [a, b] = key.split('|')
    return { from: typeIds.get(a), to: typeIds.get(b), relationType: `${count} 条关系`, source: 'WIKI' }
  })
  return { nodes, edges }
})

const layout = computed(() => {
  const nodes = display.value.nodes
  const edges = display.value.edges
  const positions = new Map<number, { x: number; y: number; ring: number }>()
  if (nodes.length === 0) return { nodes: [] as Array<WikiGraphNode & { x: number; y: number }>, edges }

  if (mode.value === 'panorama') {
    const groups = new Map<string, WikiGraphNode[]>()
    for (const node of nodes) {
      const type = node.entityType || 'OTHER'
      groups.set(type, [...(groups.get(type) ?? []), node])
    }
    const types = [...groups.keys()]
    types.forEach((type, typeIndex) => {
      const members = groups.get(type) ?? []
      const sector = (Math.PI * 2) / types.length
      const base = typeIndex * sector - Math.PI / 2
      members.forEach((node, index) => {
        const angle = base + (index + 1) * sector / (members.length + 1)
        const radius = 150 + (index % 3) * 46
        positions.set(node.id!, {
          x: Math.cos(angle) * radius,
          y: Math.sin(angle) * radius,
          ring: 1,
        })
      })
    })
  } else {
    const centerId = props.centerId ?? nodes[0]?.id
    const adjacency = new Map<number, number[]>()
    for (const edge of edges) {
      if (edge.from == null || edge.to == null) continue
      adjacency.set(edge.from, [...(adjacency.get(edge.from) ?? []), edge.to])
      adjacency.set(edge.to, [...(adjacency.get(edge.to) ?? []), edge.from])
    }
    const distance = new Map<number, number>([[centerId!, 0]])
    const queue = [centerId!]
    while (queue.length) {
      const current = queue.shift()!
      const d = distance.get(current) ?? 0
      if (d >= 2) continue
      for (const next of adjacency.get(current) ?? []) {
        if (!distance.has(next)) {
          distance.set(next, d + 1)
          queue.push(next)
        }
      }
    }
    const rings = new Map<number, WikiGraphNode[]>()
    for (const node of nodes) {
      const ring = Math.min(3, distance.get(node.id!) ?? 3)
      rings.set(ring, [...(rings.get(ring) ?? []), node])
    }
    for (const [ring, members] of rings) {
      const radius = ring === 0 ? 0 : ring * 118
      members.forEach((node, index) => {
        const angle = (Math.PI * 2 * index) / Math.max(1, members.length) - Math.PI / 2
        positions.set(node.id!, {
          x: ring === 0 ? 0 : Math.cos(angle) * radius,
          y: ring === 0 ? 0 : Math.sin(angle) * radius,
          ring,
        })
      })
    }
  }

  return {
    nodes: nodes.map((node) => ({ ...node, ...(positions.get(node.id!) ?? { x: 0, y: 0 }) })),
    edges,
  }
})

const TYPE_COLOR: Record<string, string> = {
  CHARACTER: '#2e4054', LOCATION: '#b4443b', FACTION: '#8a6d3b', ITEM: '#4f6f63', WORLD_RULE: '#6b5b8a',
}

function nodeColor(type?: string): string {
  return TYPE_COLOR[type || ''] ?? '#97a0a8'
}

function edgeClass(relation?: string): string {
  const type = (relation || 'OTHER').toUpperCase()
  if (type.includes('ENEMY') || type.includes('敌')) return 'stroke-cinnabar stroke-dasharray="5 4"'
  if (type.includes('FAMILY') || type.includes('ROMANCE') || type.includes('亲') || type.includes('情')) return 'stroke-cinnabar'
  return 'stroke-ink-indigo/45'
}

const emptyHint = computed(() =>
  props.onlyChapter
    ? '这一章还没有实体出现。'
    : '还没有正典页。初始化或新建设定页后，这里会显示关系图谱。',
)

function select(node: WikiGraphNode & { id?: number }) {
  if (node.id == null || node.id < 0 || node.pageId == null || node.pageId < 0) return
  emit('select', node.pageId)
}

function label(node: WikiGraphNode): string {
  const text = node.title ?? '未命名'
  return text.length > 8 ? `${text.slice(0, 8)}…` : text
}
</script>

<template>
  <div class="flex h-full min-h-0 flex-col">
    <div class="flex items-center gap-2 border-b border-mist-line px-3 py-2">
      <span class="font-book text-xs font-semibold text-ink">知识图谱</span>
      <span v-if="aggregated" class="rounded-full bg-cinnabar-wash px-2 py-0.5 text-caption text-cinnabar">按类型聚合</span>
      <div class="ml-auto flex items-center gap-1">
        <Button variant="ghost" size="sm" :aria-pressed="mode === 'center'" @click="mode = 'center'">中心</Button>
        <Button variant="ghost" size="sm" :aria-pressed="mode === 'panorama'" @click="mode = 'panorama'">全景</Button>
        <Button variant="ghost" size="sm" aria-label="放大" @click="scale = Math.min(1.6, scale + 0.2)">+</Button>
        <Button variant="ghost" size="sm" aria-label="缩小" @click="scale = Math.max(0.6, scale - 0.2)">−</Button>
        <Button variant="ghost" size="sm" @click="scale = 1">重置</Button>
      </div>
    </div>

    <div class="min-h-0 flex-1 overflow-hidden bg-paper">
      <InkEmpty v-if="display.nodes.length === 0" :text="emptyHint" />
      <svg v-else viewBox="-300 -260 600 520" class="size-full" role="img" aria-label="Wiki 知识图谱">
        <g :transform="`scale(${scale})`">
          <line
            v-for="(edge, index) in layout.edges"
            :key="`e-${index}`"
            :x1="layout.nodes.find((n) => n.id === edge.from)?.x ?? 0"
            :y1="layout.nodes.find((n) => n.id === edge.from)?.y ?? 0"
            :x2="layout.nodes.find((n) => n.id === edge.to)?.x ?? 0"
            :y2="layout.nodes.find((n) => n.id === edge.to)?.y ?? 0"
            :class="edgeClass(edge.relationType)"
            class="stroke-1"
            fill="none"
          >
            <title>{{ edge.relationType }}{{ edge.description ? ` · ${edge.description}` : '' }}</title>
          </line>
          <g
            v-for="node in layout.nodes"
            :key="`n-${node.id}`"
            :data-node-id="node.id"
            :transform="`translate(${node.x}, ${node.y})`"
            role="button"
            tabindex="0"
            class="cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            @click="select(node)"
            @keydown.enter="select(node)"
            @keydown.space.prevent="select(node)"
          >
            <circle r="22" :fill="nodeColor(node.entityType)" fill-opacity="0.12" :stroke="nodeColor(node.entityType)" stroke-width="1.5" />
            <text y="4" text-anchor="middle" class="fill-ink text-caption">{{ label(node) }}</text>
            <title>{{ node.title }} · {{ node.entityType }}</title>
          </g>
        </g>
      </svg>
    </div>

    <div class="flex flex-wrap items-center gap-3 border-t border-mist-line px-3 py-2 text-caption text-ink-tertiary">
      <span v-for="entry in [['角色', '#2e4054'], ['地点', '#b4443b'], ['势力', '#8a6d3b'], ['物品', '#4f6f63'], ['规则', '#6b5b8a']]" :key="entry[0]" class="flex items-center gap-1">
        <span class="size-2 rounded-full" :style="{ backgroundColor: entry[1] }" />{{ entry[0] }}
      </span>
      <span class="ml-auto">中心模式默认 · 超过 80 页自动聚合</span>
    </div>
  </div>
</template>
