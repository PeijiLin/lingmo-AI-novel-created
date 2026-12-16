<script setup lang="ts">
/**
 * 任务活动流：只读展示过程事件（阶段 / 工具 / 决策 / 正典 / 结算）。
 * 输入接口冻结（activity / events / 筛选状态由父级传入），供后续 InkTrace 可视化替换。
 */
import type { RunActivity, RunActivityEvent } from '@/api/wholeBook'
import { canonPages, formatTime } from './runShared'

defineProps<{
  activity: RunActivity | null
  loading: boolean
  error: boolean
  tab: 'all' | 'chapter' | 'tools' | 'canon'
  chapter: number | null
  events: RunActivityEvent[]
  knowledgeBaseHref: string
}>()

const emit = defineEmits<{
  'update:tab': [tab: 'all' | 'chapter' | 'tools' | 'canon']
  'clear-chapter': []
}>()

const activityTabs = [
  { key: 'all' as const, label: '全部' },
  { key: 'chapter' as const, label: '当前章' },
  { key: 'tools' as const, label: '工具与决策' },
  { key: 'canon' as const, label: '正典' },
]
</script>

<template>
  <section class="rounded border border-mist-line bg-paper/60 p-3" aria-label="任务活动" data-run-activity>
    <div class="flex flex-wrap items-center gap-2">
      <h4 class="text-xs font-semibold text-ink">过程</h4>
      <div class="ml-auto flex flex-wrap gap-1">
        <button
          v-for="item in activityTabs"
          :key="item.key"
          type="button"
          class="rounded px-2 py-1 text-caption transition-colors"
          :class="tab === item.key ? 'bg-cinnabar-wash text-cinnabar' : 'text-ink-secondary hover:bg-paper'"
          :data-activity-tab="item.key"
          @click="emit('update:tab', item.key)"
        >
          {{ item.label }}
        </button>
        <button
          v-if="chapter"
          type="button"
          class="rounded px-2 py-1 text-caption text-ink-tertiary hover:text-ink"
          data-activity-clear-chapter
          @click="emit('clear-chapter')"
        >
          清除第 {{ chapter }} 章筛选
        </button>
      </div>
    </div>
    <p v-if="error && !activity" class="mt-2 text-caption text-cinnabar">过程信息暂不可用，任务本身不受影响。</p>
    <ul v-else-if="events.length" class="mt-2 max-h-72 space-y-1.5 overflow-y-auto pr-1" data-activity-list>
      <li
        v-for="event in events"
        :key="event.id"
        class="rounded border border-mist-line/60 bg-paper px-2 py-1.5"
        :data-activity-kind="event.kind"
      >
        <div class="flex flex-wrap items-center gap-1.5">
          <span class="rounded px-1.5 py-0.5 text-caption font-semibold" :class="{
            'bg-cinnabar-wash text-cinnabar': event.kind === 'STAGE',
            'bg-mist-line/40 text-ink-secondary': event.kind === 'TOOL' || event.kind === 'DECISION',
            'bg-ink-indigo/10 text-ink-indigo': event.kind === 'CANON',
            'bg-amber-100 text-amber-800': event.kind === 'SETTLEMENT',
          }">
            {{ event.kind === 'STAGE' ? '阶段' : event.kind === 'TOOL' ? '工具' : event.kind === 'DECISION' ? '决策' : event.kind === 'CANON' ? '正典' : '结算' }}
          </span>
          <span class="text-xs text-ink">{{ event.label }}</span>
          <span v-if="event.chapterOrdinal" class="text-caption text-ink-secondary">第 {{ event.chapterOrdinal }} 章</span>
          <span class="ml-auto text-caption text-ink-tertiary">{{ formatTime(event.at) }}</span>
        </div>
        <p v-if="event.detail" class="mt-0.5 line-clamp-2 text-caption leading-4 text-ink-secondary">{{ event.detail }}</p>
        <div v-if="event.kind === 'CANON' && canonPages(event).length" class="mt-1 flex flex-wrap gap-1">
          <a
            v-for="page in canonPages(event)"
            :key="String(page.id ?? page.title)"
            :href="knowledgeBaseHref"
            class="rounded border border-mist-line px-1.5 py-0.5 text-caption text-ink-secondary hover:border-ink-indigo/40 hover:text-ink"
            data-activity-canon
          >
            {{ page.title ?? '正典页' }}<template v-if="page.version"> · v{{ page.version }}</template>
          </a>
        </div>
        <p v-if="event.kind === 'SETTLEMENT'" class="mt-1 text-caption text-ink-tertiary">
          摘要 {{ event.data?.core ?? '-' }} · RAG {{ event.data?.rag ?? '-' }} · Wiki {{ event.data?.wiki ?? '-' }}
        </p>
      </li>
    </ul>
    <p v-else class="mt-2 text-caption text-ink-tertiary">
      {{ loading ? '正在读取过程…' : '暂无过程记录；任务开始后会显示阶段、工具与正典。' }}
    </p>
  </section>
</template>
