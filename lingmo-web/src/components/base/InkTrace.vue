<script setup lang="ts">
/**
 * 步骤轨迹（下钻第二层）：消费统一 TraceEntry，按 kind 渲染节点，
 * 默认折叠详情，失败项以 role="alert" 播报；无条目时由调用方不渲染本组件。
 */
import { computed, ref } from 'vue'
import { ChevronDown, Circle, CircleCheck, CircleX, Loader2 } from 'lucide-vue-next'
import type { TraceEntry } from '@/utils/trace'

const props = withDefaults(
  defineProps<{
    entries: TraceEntry[]
    running?: boolean
    source?: 'live' | 'persisted'
    /** 超过上限折叠（防轨迹变噪音） */
    max?: number
    /** 嵌入过程卡：去掉外框与自带标题（调用方提供卡片头与展开入口） */
    embedded?: boolean
  }>(),
  { running: false, source: 'live', max: 50, embedded: false },
)

const KIND_LABEL: Record<string, string> = {
  STEP: '步骤',
  TOOL: '工具',
  DECISION: '决策',
  SETTLEMENT: '结算',
  CANON: '正典',
  STAGE: '阶段',
}

const STATUS_LABEL: Record<string, string> = {
  running: '进行中',
  done: '完成',
  failed: '失败',
  info: '记录',
}

function kindLabel(kind: string): string {
  return KIND_LABEL[kind] ?? kind
}

const expanded = ref<Record<string, boolean>>({})

function toggle(key: string) {
  expanded.value = { ...expanded.value, [key]: !expanded.value[key] }
}

const visible = computed(() => props.entries.slice(0, props.max))
const folded = computed(() => Math.max(0, props.entries.length - visible.value.length))
</script>

<template>
  <section
    data-ink-trace
    :data-source="source"
    :class="embedded ? '' : 'rounded-md border border-mist-line bg-paper/60 p-2.5'"
    aria-label="步骤轨迹"
  >
    <div v-if="!embedded" class="flex flex-wrap items-center gap-2 text-caption text-ink-tertiary">
      <span class="font-book text-xs font-semibold text-ink">步骤轨迹</span>
      <span>{{ entries.length }} 步</span>
      <span v-if="running" class="inline-flex items-center gap-1 text-cinnabar">
        <Loader2 class="size-3 motion-safe:animate-spin" aria-hidden="true" />
        进行中
      </span>
      <span class="ml-auto">过程只读</span>
    </div>

    <ol role="list" :class="embedded ? 'space-y-1' : 'mt-2 space-y-1'">
      <li v-for="entry in visible" :key="entry.key" role="listitem" :data-trace-entry="entry.key" :data-status="entry.status">
        <div
          class="flex items-start gap-1.5 rounded-sm px-1 py-1"
          :role="entry.status === 'failed' ? 'alert' : undefined"
        >
          <CircleCheck
            v-if="entry.status === 'done'"
            class="mt-0.5 size-3 shrink-0 text-success"
            aria-hidden="true"
          />
          <CircleX
            v-else-if="entry.status === 'failed'"
            class="mt-0.5 size-3 shrink-0 text-cinnabar"
            aria-hidden="true"
          />
          <Loader2
            v-else-if="entry.status === 'running'"
            class="mt-0.5 size-3 shrink-0 text-cinnabar motion-safe:animate-spin"
            aria-hidden="true"
          />
          <Circle v-else class="mt-0.5 size-3 shrink-0 text-ink-tertiary" aria-hidden="true" />

          <div class="min-w-0 flex-1">
            <button
              v-if="entry.detail"
              type="button"
              class="flex w-full items-center gap-1.5 rounded-sm text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              :aria-expanded="expanded[entry.key] ? 'true' : 'false'"
              @click="toggle(entry.key)"
            >
              <span class="shrink-0 text-caption font-medium text-ink-secondary">{{ kindLabel(entry.kind) }}</span>
              <span class="min-w-0 truncate text-xs text-ink">
                {{ entry.tool ?? entry.nodeId ?? '步骤' }}<template v-if="entry.step"> · 第 {{ entry.step }} 步</template>
              </span>
              <span class="shrink-0 text-caption" :class="entry.status === 'failed' ? 'text-cinnabar' : 'text-ink-tertiary'">
                {{ STATUS_LABEL[entry.status] ?? entry.status }}
              </span>
              <ChevronDown
                class="ml-auto size-3 shrink-0 text-ink-tertiary transition-transform duration-150"
                :class="expanded[entry.key] ? 'rotate-180' : ''"
                aria-hidden="true"
              />
            </button>
            <div v-else class="flex items-center gap-1.5 text-xs text-ink">
              <span class="text-caption font-medium text-ink-secondary">{{ kindLabel(entry.kind) }}</span>
              <span class="min-w-0 truncate">
                {{ entry.tool ?? entry.nodeId ?? '步骤' }}<template v-if="entry.step"> · 第 {{ entry.step }} 步</template>
              </span>
            </div>
            <p
              v-if="entry.detail && expanded[entry.key]"
              class="mt-0.5 whitespace-pre-wrap text-caption leading-4 text-ink-tertiary"
            >{{ entry.detail }}</p>
          </div>
        </div>
      </li>
    </ol>

    <p v-if="folded > 0" class="mt-1.5 text-caption text-ink-tertiary">
      另有 {{ folded }} 步较早记录已折叠
    </p>
  </section>
</template>
