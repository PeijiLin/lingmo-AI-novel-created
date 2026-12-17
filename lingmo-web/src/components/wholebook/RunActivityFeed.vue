<script setup lang="ts">
/**
 * 任务活动流（原 RunActivityFeed 并入 RunBoard 后的独立展示块）：
 * 阶段 / 工具 / 决策 / 正典 / 结算过程事件，只读；数据与页签状态来自 useWholeBook store。
 */
import { SegmentedControl } from '@/components/ui'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { canonPages, formatTime, useWholeBook } from '@/composables/useWholeBookStore'

const store = useWholeBook()
const { activity, activityError, activityTab, activityChapter, filteredEvents } = store

const tabOptions = (['all', 'chapter', 'tools', 'canon'] as const).map((key) => ({
  label: { all: '全部', chapter: '当前章', tools: '工具与决策', canon: '正典' }[key],
  value: key,
  attrs: { 'data-activity-tab': key },
}))

function setTab(value: string) {
  store.activityTab.value = value as typeof store.activityTab.value
}

const kindLabel: Record<string, string> = { STAGE: '阶段', TOOL: '工具', DECISION: '决策', CANON: '正典', SETTLEMENT: '结算' }
</script>

<template>
  <section class="rounded border border-mist-line bg-paper/60 p-3" aria-label="任务活动" data-run-activity>
    <div class="flex flex-wrap items-center gap-2">
      <h4 class="text-xs font-semibold text-ink">过程</h4>
      <div class="ml-auto flex flex-wrap items-center gap-2">
        <SegmentedControl
          :model-value="activityTab"
          :options="tabOptions"
          aria-label="过程筛选"
          size="sm"
          @update:model-value="setTab"
        />
        <button
          v-if="activityChapter"
          type="button"
          class="rounded px-2 py-1 text-caption text-ink-tertiary hover:text-ink"
          data-activity-clear-chapter
          @click="activityChapter = null"
        >
          清除第 {{ activityChapter }} 章筛选
        </button>
      </div>
    </div>
    <InkError
      v-if="activityError && !activity"
      compact
      class="mt-2"
      title="过程信息暂不可用"
      description="任务本身不受影响。"
      :retryable="false"
    />
    <ul v-else-if="filteredEvents.length" class="mt-2 max-h-72 space-y-1.5 overflow-y-auto pr-1" data-activity-list>
      <li
        v-for="event in filteredEvents"
        :key="event.id"
        class="rounded border border-mist-line/60 bg-paper px-2 py-1.5"
        :data-activity-kind="event.kind"
      >
        <div class="flex flex-wrap items-center gap-1.5">
          <span
            class="rounded px-1.5 py-0.5 text-caption font-semibold"
            :class="{
              'bg-cinnabar-wash text-cinnabar': event.kind === 'STAGE',
              'bg-mist-line/40 text-ink-secondary': event.kind === 'TOOL' || event.kind === 'DECISION',
              'bg-ink-indigo/10 text-ink-indigo': event.kind === 'CANON',
              'bg-amber-100 text-amber-800': event.kind === 'SETTLEMENT',
            }"
          >
            {{ kindLabel[event.kind] ?? event.kind }}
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
            :href="store.knowledgeBaseHref.value"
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
    <InkEmpty v-else text="暂无过程记录；任务开始后会显示阶段、工具与正典。" />
    <p v-if="activity" class="sr-only">已加载过程事件</p>
  </section>
</template>
