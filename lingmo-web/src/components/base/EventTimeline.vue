<script setup lang="ts">
import InkEmpty from '@/components/base/InkEmpty.vue'
import type { WorldEventVo } from '@/api/types'

withDefaults(defineProps<{ events: WorldEventVo[] }>(), { events: () => [] })
const emit = defineEmits<{ jump: [chapterNum: number] }>()

function chapterOf(e: WorldEventVo): number | null {
  return e.chapterNum ?? null
}
function dayLabel(e: WorldEventVo): string {
  if (e.dayIndex == null) return '未锚定'
  return `第 ${e.dayIndex} 天`
}
function narrativeLabel(e: WorldEventVo): string {
  return e.narrativeMode === 'DREAM' ? '梦' : e.narrativeMode === 'FLASHBACK' ? '闪回' : ''
}
/** 优先展示角色名；服务端未映射时退回角色 ID，避免整行消失 */
function participantsLabel(e: WorldEventVo): string {
  const names = e.participantNames ?? []
  if (names.length) return names.join('、')
  return (e.participants ?? []).join('、')
}
</script>

<template>
  <div class="flex h-full min-h-0 flex-col">
    <div class="flex-1 overflow-y-auto p-3">
      <InkEmpty
        v-if="events.length === 0"
        title="还没有事件。"
        description="章节定稿后，这里会显示事件时间图。"
      />
      <div v-else class="space-y-2">
        <button
          v-for="e in events"
          :key="e.id"
          type="button"
          :data-event-id="e.id"
          class="w-full rounded-md border border-mist-line bg-paper-surface p-2.5 text-left transition-colors hover:bg-paper"
          @click="chapterOf(e) != null && emit('jump', chapterOf(e) as number)"
        >
          <div class="flex items-center gap-2">
            <span class="text-caption text-ink-tertiary">第 {{ e.chapterNum ?? '?' }} 章</span>
            <span class="text-caption text-cinnabar">{{ dayLabel(e) }}</span>
            <span v-if="narrativeLabel(e)" class="rounded-full bg-cinnabar-wash px-1.5 py-0.5 text-caption text-cinnabar">
              {{ narrativeLabel(e) }}
            </span>
            <span v-if="e.location" class="ml-auto text-caption text-ink-tertiary">{{ e.location }}</span>
          </div>
          <p class="mt-1 text-sm text-ink">{{ e.eventDesc }}</p>
          <p v-if="participantsLabel(e)" class="mt-1 text-caption text-ink-tertiary">
            参与者：{{ participantsLabel(e) }}
          </p>
        </button>
      </div>
    </div>
  </div>
</template>
