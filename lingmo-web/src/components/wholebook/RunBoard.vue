<script setup lang="ts">
/**
 * 中栏阅读流水线（阅读优先）：
 * - 顶部注意力条（AttentionBar：仅最高 1 项待办，其余折叠）；
 * - 独立滚动的稿纸区：ChapterWorkbench（章头 sticky＋稿纸）＋ 正文下方次级卡片
 *   （批量采用 / 卷末审查 / 续写段）；
 * - 底部 36px 生成动态细条：播报后台生成中的章节进度，不占用正文流（窄屏隐藏）；
 * - 待裁定连续性与换版重写弹窗已迁往右栏 WorkRail 待办页签与 StudioWorkspace 根级。
 */
import { computed, ref } from 'vue'
import { Check } from 'lucide-vue-next'
import { Button, SegmentedControl, type SegmentedOption } from '@/components/ui'
import { stageLabel, useWholeBook } from '@/composables/useWholeBookStore'
import AttentionBar from './AttentionBar.vue'
import RunMatrixView from './RunMatrixView.vue'
import RunStartForm from './RunStartForm.vue'
import ChapterWorkbench from './ChapterWorkbench.vue'
import RunVolumeReview from './RunVolumeReview.vue'

const props = withDefaults(defineProps<{
  narrow?: boolean
  highlightQuery?: string | null
  highlightSeq?: number
}>(), {
  narrow: false,
  highlightQuery: null,
  highlightSeq: 0,
})
const emit = defineEmits<{
  (e: 'locate'): void
  (e: 'open-dialogue'): void
  (e: 'open-evidence'): void
  (e: 'open-todo'): void
  (e: 'select-chapter', ordinal: number): void
}>()

const store = useWholeBook()
const {
  run, runLoading, runBusy, nextSegment, planExhausted, activity, currentLine, planSpine,
  firstAdoptableOrdinal, selectedOrdinals, selectionComplete, conflicts,
} = store

/** 批量全选/取消全选：走 store 连续选择语义（从首个待采用章起连续、单次上限 12 章） */
function toggleSelectAll() {
  if (selectionComplete.value && selectedOrdinals.value.length) selectedOrdinals.value = []
  else store.selectAllAdoptable()
}

/* ---------------- 生成动态细条 ---------------- */

const runningChapter = computed(
  () => (run.value?.chapters ?? []).find((chapter) => chapter.status === 'RUNNING') ?? null,
)

const runningTitle = computed(() => {
  const chapter = runningChapter.value
  if (!chapter) return ''
  for (const group of planSpine.value) {
    const hit = group.chapters.find((item) => item.ordinal === chapter.ordinal)
    if (hit && hit.title && hit.title !== `第 ${chapter.ordinal} 章`) return hit.title
  }
  return ''
})

const runningPercent = computed(() => {
  const chapter = runningChapter.value
  if (!chapter || !chapter.targetWords) return 0
  return Math.max(0, Math.min(100, Math.round((chapter.actualWords / chapter.targetWords) * 100)))
})

const liveStage = computed(() => {
  const chapter = runningChapter.value
  if (!chapter) return ''
  const current = activity.value?.current
  const stage = current?.chapterOrdinal === chapter.ordinal ? current?.stage : chapter.currentStage
  const label = stageLabel(stage ?? null)
  return label === '准备中' ? '准备中' : `${label}中`
})

const liveLabel = computed(() => {
  const chapter = runningChapter.value
  if (chapter) {
    const title = runningTitle.value ? `「${runningTitle.value}」` : ''
    return `后台 · 第 ${chapter.ordinal} 章${title} ${liveStage.value}`
  }
  return currentLine.value
})

function formatNumber(value: number | null | undefined): string {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '0'
  return value.toLocaleString('en-US')
}

/* ---------------- 视图切换：章节审阅 | 全景进度表 ---------------- */

type BoardViewMode = 'reader' | 'matrix'
const viewMode = ref<BoardViewMode>('reader')
const viewOptions: SegmentedOption[] = [
  { label: '章节审阅', value: 'reader', attrs: { 'data-view-mode-reader': '' } },
  { label: '全景进度表', value: 'matrix', attrs: { 'data-view-mode-matrix': '' } },
]
const totalChapterCount = computed(() =>
  planSpine.value.reduce((sum, group) => sum + group.chapters.length, 0),
)

function onViewModeChange(value: string) {
  viewMode.value = value === 'matrix' ? 'matrix' : 'reader'
}

function onMatrixInspect(ordinal: number) {
  viewMode.value = 'reader'
  emit('select-chapter', ordinal)
}

function onMatrixConflict(ordinal: number) {
  viewMode.value = 'reader'
  emit('select-chapter', ordinal)
  emit('open-todo')
}

/* ---------------- 卡点提醒「去处理」：直达右栏待办页签 -------- */

function handleBlocked() {
  emit('open-todo')
}
</script>

<template>
  <div class="flex h-full min-h-0 min-w-0 flex-col bg-paper" data-run-panel>
    <!-- 初始加载 -->
    <p v-if="runLoading && !run" class="py-6 text-center text-sm text-ink-secondary" data-run-loading>
      正在恢复整书任务…
    </p>

    <!-- 无任务：从确认规划创建（开卷卡居中，右栏已收起） -->
    <div v-else-if="!run" class="min-h-0 flex-1 overflow-y-auto">
      <div class="mx-auto w-full max-w-[640px] px-4 pb-10 pt-5 sm:pt-8">
        <RunStartForm />
      </div>
    </div>

    <template v-else>
      <!-- 注意力条：只展示最高优先级 1 项 -->
      <AttentionBar
        @open-dialogue="emit('open-dialogue')"
        @open-todo="emit('open-todo')"
        @locate="(ordinal: number) => emit('select-chapter', ordinal)"
      />

      <!-- 视图切换栏：章节审阅 | 全景进度表 -->
      <div
        class="flex shrink-0 items-center justify-between gap-2 border-b border-mist-line bg-paper-surface/70 px-4 py-1.5"
        data-run-view-switch
      >
        <SegmentedControl
          :model-value="viewMode"
          :options="viewOptions"
          size="sm"
          aria-label="切换阅读与全景进度表视图"
          @update:model-value="onViewModeChange"
        />
        <span class="shrink-0 text-caption tabular-nums text-ink-tertiary">
          共 {{ totalChapterCount }} 章
        </span>
      </div>

      <!-- 全景进度表 -->
      <div v-if="viewMode === 'matrix'" class="min-h-0 flex-1 overflow-hidden px-4 py-3" data-run-matrix-pane>
        <RunMatrixView
          @inspect-chapter="onMatrixInspect"
          @handle-conflict="onMatrixConflict"
          @rewrite-chapter="(chapter) => void store.openRewrite(chapter)"
          @adopt-chapter="(chapter) => void store.adoptChapter(chapter)"
        />
      </div>

      <!-- 稿纸独立滚动区 -->
      <div v-else class="min-h-0 flex-1 overflow-y-auto" data-run-scroll>
        <div class="mx-auto w-full max-w-[760px] px-4">
          <ChapterWorkbench
            :highlight-query="props.highlightQuery"
            :highlight-seq="props.highlightSeq"
            @handle="handleBlocked"
            @open-todo="emit('open-todo')"
            @locate="emit('locate')"
          />
        </div>

        <!-- 正文下方次级卡片 -->
        <div class="mx-auto w-full max-w-[760px] space-y-4 px-4 pb-10 pt-4">
          <!-- 批量采用：连续选中可采用章节后一次采用（单章采用在章头） -->
          <section
            v-if="firstAdoptableOrdinal != null"
            class="rounded-lg border border-mist-line bg-paper-surface p-3"
            aria-label="批量采用"
            data-batch-adopt
          >
            <div class="flex flex-wrap items-center gap-2">
              <h4 class="text-xs font-semibold text-ink-secondary">批量采用</h4>
              <button
                type="button"
                class="rounded border border-mist-line px-1.5 py-0.5 text-caption text-ink-secondary hover:border-ink-indigo/40 hover:text-ink"
                data-batch-select-all
                @click="toggleSelectAll"
              >
                {{ selectionComplete && selectedOrdinals.length ? '取消全选' : '全选可采用的章节' }}
              </button>
              <span v-if="selectionComplete" class="text-caption text-cinnabar" data-batch-selection-hint>
                已选 {{ selectedOrdinals.length }} 章（连续）
              </span>
            </div>
            <Button
              v-if="selectionComplete && selectedOrdinals.length > 0"
              class="mt-2 w-full"
              variant="cinnabar"
              :loading="runBusy === 'adopting'"
              data-batch-adopt-run
              @click="store.adoptSelected()"
            >
              <Check class="size-4" />
              采用 {{ selectedOrdinals.length }} 章（第 {{ selectedOrdinals[0] }}–{{ selectedOrdinals[selectedOrdinals.length - 1] }} 章）
            </Button>
            <ul v-if="conflicts.length" class="mt-2 space-y-1" data-batch-conflicts>
              <li v-for="(conflict, index) in conflicts" :key="index" class="text-xs leading-5 text-cinnabar">
                {{ conflict.ordinal ? `第 ${conflict.ordinal} 章：` : '' }}{{ conflict.message }}
              </li>
            </ul>
            <p v-if="conflicts.some((c) => c.type === 'DRAFT_VERSION')" class="mt-1 text-caption leading-5 text-ink-secondary">
              草稿已被手动编辑或填入正文，修订号不匹配。请到章节创作台删除该章草稿后重新采用，或换版重写该章。
            </p>
          </section>

          <!-- 卷末审查（L5） -->
          <RunVolumeReview />

          <!-- 继续生成 / 规划已写完 -->
          <section
            v-if="nextSegment || planExhausted"
            class="rounded-lg border border-mist-line bg-paper-surface p-3"
            aria-label="继续生成"
          >
            <Button
              v-if="nextSegment"
              class="w-full"
              variant="outline"
              :loading="runBusy === 'creating'"
              data-next-volume
              @click="store.startNextSegment()"
            >
              继续生成第 {{ nextSegment.start }}–{{ nextSegment.end }} 章
            </Button>
            <Button
              v-if="planExhausted"
              class="mt-2 w-full"
              variant="outline"
              data-plan-exhausted
            >
              规划已写完 · 到左栏扩展规划续写
            </Button>
          </section>
        </div>
      </div>

      <!-- 生成动态细条：后台章节进度，点击进右栏依据（窄屏隐藏） -->
      <div
        v-if="!props.narrow"
        class="flex h-9 shrink-0 items-center gap-2.5 border-t border-mist-line bg-paper-surface px-4 text-caption text-ink-secondary"
        data-run-live
      >
        <span
          v-if="runningChapter"
          class="inline-block size-3 shrink-0 rounded-full border-2 border-ink-indigo/25 border-t-ink-indigo motion-safe:animate-spin"
          aria-hidden="true"
        />
        <span v-else class="size-1.5 shrink-0 rounded-full bg-mist" aria-hidden="true" />
        <span class="min-w-0 truncate" data-run-live-label>{{ liveLabel }}</span>
        <template v-if="runningChapter">
          <span class="hidden h-1 w-24 overflow-hidden rounded-full bg-mist-line/60 sm:block" aria-hidden="true">
            <span class="block h-full rounded-full bg-ink-indigo" :style="{ width: `${runningPercent}%` }" />
          </span>
          <span class="hidden shrink-0 tabular-nums text-ink-tertiary sm:inline" data-run-live-words>
            {{ formatNumber(runningChapter.actualWords) }} / {{ formatNumber(runningChapter.targetWords) }} 字
          </span>
        </template>
        <button
          type="button"
          class="ml-auto shrink-0 rounded-sm px-1.5 py-0.5 text-caption font-semibold text-ink-indigo transition-colors hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          data-run-live-link
          @click="emit('open-evidence')"
        >
          查看过程 ▸
        </button>
      </div>
    </template>
  </div>
</template>