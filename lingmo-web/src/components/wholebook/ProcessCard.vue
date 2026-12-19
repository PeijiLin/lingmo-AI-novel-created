<script setup lang="ts">
/**
 * 本章过程卡：复用统一 InkTrace 视图（P2），只展示最近 4 步；
 * 「查看完整步骤」在同一卡片内展开（最多 50 步），不把右栏堆成长列表。
 */
import { computed, ref } from 'vue'
import InkTrace from '@/components/base/InkTrace.vue'
import type { RunActivityEvent } from '@/api/wholeBook'
import { activityEventToTrace, type TraceEntry } from '@/utils/trace'

const props = withDefaults(defineProps<{ events: RunActivityEvent[]; running?: boolean }>(), {
  running: false,
})

const COLLAPSED_LIMIT = 4
const expanded = ref(false)

const trace = computed<TraceEntry[]>(() => props.events.map((event) => ({
  ...activityEventToTrace(event),
  nodeId: event.label,
  detail: event.detail ?? undefined,
})))
const visible = computed(() => (expanded.value ? trace.value : trace.value.slice(0, COLLAPSED_LIMIT)))
const expandable = computed(() => trace.value.length > COLLAPSED_LIMIT)
</script>

<template>
  <section
    v-if="trace.length"
    class="overflow-hidden rounded-md border border-mist-line bg-paper-surface"
    aria-label="本章过程"
    data-process-card
  >
    <header class="flex flex-wrap items-center gap-2 border-b border-mist-line px-3.5 py-2.5">
      <h3 class="text-xs font-semibold text-ink">本章过程</h3>
      <span class="text-caption text-ink-tertiary">{{ trace.length }} 步 · 只读</span>
      <span class="ml-auto text-caption text-ink-tertiary">统一 InkTrace 视图</span>
    </header>
    <div class="px-3.5 py-2">
      <InkTrace :entries="visible" :running="running" embedded :max="50" />
    </div>
    <footer class="flex flex-wrap items-center justify-between gap-2 border-t border-mist-line px-3.5 py-2">
      <span class="text-caption leading-4 text-ink-tertiary">来源：实时步骤与持久化活动归约后的同一份轨迹</span>
      <button
        v-if="expandable"
        type="button"
        class="rounded-sm text-caption font-semibold text-ink-indigo hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        data-process-expand
        :aria-expanded="expanded ? 'true' : 'false'"
        @click="expanded = !expanded"
      >
        {{ expanded ? '收起完整步骤' : '查看完整步骤 →' }}
      </button>
    </footer>
  </section>
</template>
