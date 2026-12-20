<script setup lang="ts">
/**
 * 章节创作台右栏 · 任务页签：本章任务卡、关键节拍、连续性状态与版本绑定。
 * 只读展示运行中已冻结的章卡信息，不修改任务。
 */
import { computed } from 'vue'
import type { ChapterStudioVo } from '@/api/chapterStudio'
import type { BookRunChapter } from '@/api/wholeBook'

const props = defineProps<{
  studio: ChapterStudioVo
  chapter?: BookRunChapter | null
}>()

const chapter = computed(() => props.studio.chapter)
const blockers = computed(() => props.studio.capabilities.blockedReasons)
const continuityReady = computed(() => props.chapter?.continuityReady ?? false)
const statusLabel = computed(() => {
  if (props.chapter?.status === 'ADOPTED') return '已定稿'
  if (props.chapter?.status === 'READY') return '待采用'
  if (props.chapter?.status === 'RUNNING') return '生成中'
  if (props.chapter?.status === 'NEEDS_ATTENTION') return '需处理'
  return props.chapter?.status ?? chapter.value.status
})
</script>

<template>
  <div class="h-full overflow-y-auto p-4" data-studio-task-pane>
    <section class="rounded-lg border border-mist-line bg-paper-surface p-3">
      <div class="flex items-center gap-2">
        <h2 class="font-book text-sm font-semibold text-ink">本章任务</h2>
        <span class="rounded-full border border-mist-line px-2 py-0.5 text-caption text-ink-secondary" data-task-status>
          {{ statusLabel }}
        </span>
        <span v-if="chapter.qualityMode" class="rounded-full bg-paper px-2 py-0.5 text-caption text-ink-tertiary">
          {{ chapter.qualityMode }}
        </span>
      </div>
      <h3 class="mt-2 text-xs font-semibold text-ink" data-task-title>
        {{ chapter.title || `第 ${chapter.ordinal} 章` }}
      </h3>
      <p v-if="chapter.objective" class="mt-1 text-caption leading-5 text-ink-secondary" data-task-objective>
        {{ chapter.objective }}
      </p>
      <p class="mt-2 text-caption text-ink-tertiary">
        目标 {{ chapter.targetWords }} 字 · 当前 {{ chapter.actualWords }} 字
      </p>
    </section>

    <section v-if="chapter.plotTurn" class="mt-3 rounded-lg border border-mist-line bg-paper-surface p-3">
      <h3 class="text-caption font-semibold tracking-wide text-ink-tertiary">关键节拍</h3>
      <p class="mt-1.5 border-l-2 border-cinnabar-line pl-2 text-xs leading-5 text-ink" data-task-plot-turn>
        {{ chapter.plotTurn }}
      </p>
    </section>

    <section class="mt-3 rounded-lg border border-mist-line bg-paper-surface p-3" data-task-continuity>
      <div class="flex items-center gap-2">
        <h3 class="text-caption font-semibold tracking-wide text-ink-tertiary">连续性依赖</h3>
        <span
          class="ml-auto rounded-full border px-2 py-0.5 text-caption"
          :class="continuityReady
            ? 'border-success/30 bg-success-wash text-success'
            : 'border-warning/30 bg-warning-wash text-warning'"
          :data-continuity-ready="continuityReady ? 'true' : 'false'"
        >
          {{ continuityReady ? '已通过' : '未就绪' }}
        </span>
      </div>
      <p class="mt-1.5 text-caption leading-5 text-ink-tertiary">
        采用前会核对前文正文版本、章卡与候选绑定的证据快照；任一变化都会要求定向重写。
      </p>
      <ul v-if="blockers.length" class="mt-2 space-y-1">
        <li v-for="blocker in blockers" :key="blocker.code" class="text-caption leading-5 text-ink-secondary">
          · {{ blocker.message }}
        </li>
      </ul>
    </section>

    <section class="mt-3 rounded-lg border border-mist-line bg-paper p-3">
      <h3 class="text-caption font-semibold tracking-wide text-ink-tertiary">版本绑定</h3>
      <dl class="mt-1.5 grid grid-cols-2 gap-x-3 gap-y-1 text-caption">
        <dt class="text-ink-tertiary">候选</dt>
        <dd class="text-right tabular-nums text-ink-secondary" data-task-candidate>
          {{ studio.versions.candidateId ? `v${studio.versions.candidateRevision}` : '—' }}
        </dd>
        <dt class="text-ink-tertiary">定稿</dt>
        <dd class="text-right tabular-nums text-ink-secondary" data-task-final>
          {{ studio.versions.finalDraftId ? `#${studio.versions.finalDraftId} · v${studio.versions.finalRevision}` : '—' }}
        </dd>
        <dt class="text-ink-tertiary">工作副本</dt>
        <dd class="text-right tabular-nums text-ink-secondary" data-task-working-revision>
          r{{ studio.workingCopy.revision }}
        </dd>
      </dl>
    </section>
  </div>
</template>
