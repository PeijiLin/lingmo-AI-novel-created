<script setup lang="ts">
/**
 * 整书规划草稿编辑器（M12 DRAFT）：
 * 章节卡编辑 + 锁定约束 + 分卷概要 + 细化本卷 + 保存/确认。
 * 仅负责表单与内容装配；保存/确认由父级调用 useBookPlan。
 */
import { computed, reactive, watch } from 'vue'
import { ArrowDown, ArrowUp, Check, Lock, Plus, Trash2 } from 'lucide-vue-next'
import { Badge, Button, Input, Textarea } from '@/components/ui'
import type { BookChapterCard, BookPlanContent, BookPlanVo, BookVolumeSummary } from '@/api/wholeBook'

const props = defineProps<{
  draftPlan: BookPlanVo
  savingDraft?: boolean
  confirming?: boolean
  refining?: boolean
}>()

const emit = defineEmits<{
  save: [content: BookPlanContent]
  confirm: [content: BookPlanContent]
  'refine-volume': [volumeKey?: string | null]
}>()

const draftForm = reactive({
  mainPlot: '',
  characterArcs: '',
  endingDirection: '',
  chapters: [] as Array<Omit<BookChapterCard, 'targetWords' | 'storyTime'> & { targetWords: string; storyTime: string }>,
})

function syncDraft(source: BookPlanVo) {
  const content = source.content
  draftForm.mainPlot = content?.mainPlot ?? ''
  draftForm.characterArcs = (content?.characterArcs ?? []).join('\n')
  draftForm.endingDirection = content?.endingDirection ?? ''
  draftForm.chapters = (content?.chapters ?? []).map((card) => ({
    ...card,
    targetWords: String(card.targetWords ?? ''),
    storyTime: card.storyTime ?? '',
  }))
}

/** 规划进入 DRAFT 或版本变化时同步一次表单（保存返回的新版本直接呈现服务端结果） */
watch(
  () => props.draftPlan,
  (source) => {
    if (source) syncDraft(source)
  },
  { immediate: true },
)

const totalPlannedWords = computed(() =>
  draftForm.chapters.reduce((sum, card) => sum + (Number(card.targetWords) || 0), 0),
)

const issues = computed(() => props.draftPlan.validationIssues ?? [])
const nextOrdinal = computed(() => props.draftPlan.continuation?.startOrdinal ?? 1)
const volumes = computed(() => props.draftPlan.content?.volumes ?? [])

function moveCard(index: number, delta: -1 | 1) {
  const target = index + delta
  if (target < 0 || target >= draftForm.chapters.length) return
  const cards = draftForm.chapters
  ;[cards[index], cards[target]] = [cards[target], cards[index]]
}

function removeCard(index: number) {
  draftForm.chapters.splice(index, 1)
}

function appendCard() {
  const previous = draftForm.chapters[draftForm.chapters.length - 1]
  draftForm.chapters.push({
    // 新卡不带服务端标识：后端在编辑路径为 chapterKey=null 的卡分配新键
    chapterKey: null,
    title: `第${draftForm.chapters.length + 1}章`,
    objective: '',
    plotTurn: '',
    targetWords: previous?.targetWords ?? '2500',
    storyTime: '',
    qualityMode: null,
  })
}

/** 当前卷 = 包含下一待写章序的卷（服务端同样校验） */
function isCurrentVolume(volume: BookVolumeSummary): boolean {
  return volume.startOrdinal != null && volume.endOrdinal != null
    && nextOrdinal.value >= volume.startOrdinal && nextOrdinal.value <= volume.endOrdinal
}

/** L7 卷定位：滚动到该卷首章的章节卡（卡序自续写起点起） */
function jumpToVolumeCards(volume: BookVolumeSummary) {
  if (volume.startOrdinal == null) return
  const start = props.draftPlan.continuation?.startOrdinal ?? 1
  const index = volume.startOrdinal - start
  if (index < 0) return
  document.querySelector(`[data-chapter-card="${index}"]`)
    ?.scrollIntoView?.({ behavior: 'smooth', block: 'center' })
}

function lines(text: string): string[] {
  return text
    .split('\n')
    .map((line) => line.trim())
    .filter(Boolean)
}

function buildContent(): BookPlanContent {
  return {
    mainPlot: draftForm.mainPlot.trim() || null,
    characterArcs: lines(draftForm.characterArcs),
    endingDirection: draftForm.endingDirection.trim() || null,
    chapters: draftForm.chapters.map((card) => ({
      chapterKey: card.chapterKey ?? null,
      title: card.title.trim(),
      objective: card.objective.trim(),
      plotTurn: card.plotTurn.trim(),
      targetWords: Number(card.targetWords) || 0,
      storyTime: card.storyTime.trim() || null,
      qualityMode: card.qualityMode === 'REFINED' || card.qualityMode === 'PRECISE' ? card.qualityMode : null,
    })),
  }
}

function handleSaveDraft() {
  emit('save', buildContent())
}

function handleConfirm() {
  emit('confirm', buildContent())
}

function handleRefineVolume(volumeKey?: string | null) {
  emit('refine-volume', volumeKey)
}
</script>

<template>
  <div data-plan-draft>
    <header class="flex items-center gap-2">
      <h3 class="font-book text-sm font-semibold text-ink">规划草稿（第 {{ draftPlan.revision }} 版）</h3>
      <Badge variant="outline" class="ml-auto">{{ draftForm.chapters.length }} 章 / {{ totalPlannedWords }} 字</Badge>
    </header>

    <section class="mt-3 space-y-3">
      <label class="block">
        <span class="mb-1 block text-xs font-medium text-ink-secondary">故事主线</span>
        <Textarea v-model="draftForm.mainPlot" :rows="2" data-draft-main-plot />
      </label>
      <label class="block">
        <span class="mb-1 block text-xs font-medium text-ink-secondary">人物弧光（每行一条）</span>
        <Textarea v-model="draftForm.characterArcs" :rows="2" data-draft-arcs />
      </label>
      <label class="block">
        <span class="mb-1 block text-xs font-medium text-ink-secondary">结局方向</span>
        <Textarea v-model="draftForm.endingDirection" :rows="2" data-draft-ending />
      </label>
    </section>

    <!-- 锁定约束：意图的一部分，确认后不可修改（修改需要重新规划） -->
    <section v-if="draftPlan.intent.lockedConstraints?.length" class="mt-4" aria-label="锁定约束">
      <h4 class="flex items-center gap-1 text-xs font-semibold text-ink-secondary">
        <Lock class="size-3" />锁定约束（确认后不可修改）
      </h4>
      <ul class="mt-2 space-y-1">
        <li
          v-for="(constraint, index) in draftPlan.intent.lockedConstraints"
          :key="index"
          class="rounded border border-mist-line bg-paper px-3 py-1.5 text-xs leading-5 text-ink"
          :data-locked-constraint="index"
        >
          {{ constraint }}
        </li>
      </ul>
    </section>

    <!-- 分卷概要（L1）：卷键稳定，区间连续覆盖章节 -->
    <section v-if="volumes.length" class="mt-4" aria-label="分卷概要" data-plan-volumes>
      <h4 class="text-xs font-semibold text-ink-secondary">分卷（{{ volumes.length }} 卷）</h4>
      <ol class="mt-2 space-y-1">
        <li
          v-for="volume in volumes"
          :key="volume.volumeKey ?? String(volume.volumeNo ?? volume.startOrdinal)"
          class="flex items-center gap-2 rounded border border-mist-line bg-paper px-3 py-1.5 text-xs text-ink"
        >
          <span class="font-book font-semibold text-cinnabar">第 {{ volume.volumeNo }} 卷</span>
          <span class="text-ink-secondary">第 {{ volume.startOrdinal }}–{{ volume.endOrdinal }} 章</span>
          <Button variant="ghost" size="sm" :data-volume-locate="volume.volumeNo" @click="jumpToVolumeCards(volume)">
            定位
          </Button>
          <Badge variant="outline" :class="isCurrentVolume(volume) ? '' : 'ml-auto'">{{ volume.status ?? 'SUMMARY' }}</Badge>
          <Button
            v-if="isCurrentVolume(volume)"
            variant="outline"
            size="sm"
            class="ml-auto"
            :loading="refining"
            data-refine-volume
            @click="handleRefineVolume(volume.volumeKey)"
          >
            细化本卷
          </Button>
        </li>
      </ol>
      <p v-if="draftPlan.sourcePlanId" class="mt-2 text-caption text-ink-tertiary" data-refined-hint>
        细化草稿：下方章节卡已更新，保存并确认规划后生效。
      </p>
    </section>

    <!-- 章节卡：顺序即章序 -->
    <section class="mt-4" aria-label="章节卡">
      <div class="flex items-center gap-2">
        <h4 class="text-xs font-semibold text-ink-secondary">章节卡（{{ draftForm.chapters.length }}）</h4>
        <Button variant="ghost" size="sm" class="ml-auto" data-append-card @click="appendCard">
          <Plus class="size-3.5" />
          追加
        </Button>
      </div>
      <div class="mt-2 space-y-3">
        <article
          v-for="(card, index) in draftForm.chapters"
          :key="card.chapterKey ?? `new-${index}`"
          class="rounded border border-mist-line bg-paper/60 p-3"
          :data-chapter-card="index"
        >
          <div class="flex items-center gap-2">
            <span class="font-book text-xs font-semibold text-cinnabar">第 {{ index + 1 }} 章</span>
            <Input v-model="card.title" class="h-7 flex-1" placeholder="章名" />
            <div class="flex items-center gap-0.5">
              <Button variant="ghost" size="sm" :disabled="index === 0" :aria-label="`上移第 ${index + 1} 章`" @click="moveCard(index, -1)">
                <ArrowUp class="size-3.5" />
              </Button>
              <Button variant="ghost" size="sm" :disabled="index === draftForm.chapters.length - 1" :aria-label="`下移第 ${index + 1} 章`" @click="moveCard(index, 1)">
                <ArrowDown class="size-3.5" />
              </Button>
              <Button variant="ghost" size="sm" :aria-label="`删除第 ${index + 1} 章`" @click="removeCard(index)">
                <Trash2 class="size-3.5" />
              </Button>
            </div>
          </div>
          <Textarea v-model="card.objective" class="mt-2" :rows="2" placeholder="本章目标" />
          <Textarea v-model="card.plotTurn" class="mt-2" :rows="2" placeholder="本章转折" />
          <div class="mt-2 grid grid-cols-3 gap-2">
            <label class="block">
              <span class="mb-1 block text-caption text-ink-secondary">目标字数</span>
              <Input v-model="card.targetWords" inputmode="numeric" class="h-7" placeholder="2500" />
            </label>
            <label class="block">
              <span class="mb-1 block text-caption text-ink-secondary">故事时间</span>
              <Input v-model="card.storyTime" class="h-7" placeholder="例：第三天夜里" />
            </label>
            <label class="block">
              <span class="mb-1 block text-caption text-ink-secondary">质量档（重点章提档）</span>
              <select
                v-model="card.qualityMode"
                class="h-8 w-full rounded-sm border border-mist-line bg-paper-surface px-2 text-xs text-ink"
                :data-card-quality="index"
              >
                <option :value="null">标准</option>
                <option value="REFINED">精修（规划+润色）</option>
                <option value="PRECISE">精确（双稿择优）</option>
              </select>
            </label>
          </div>
        </article>
      </div>
    </section>

    <!-- 校验提示：确认前必须清空 -->
    <section v-if="issues.length" class="mt-4" aria-label="校验提示" data-plan-issues>
      <h4 class="text-xs font-semibold text-cinnabar">以下问题需要解决后才能确认：</h4>
      <ul class="mt-1 list-disc space-y-0.5 pl-4 text-xs leading-5 text-cinnabar">
        <li v-for="(issue, index) in issues" :key="index">{{ issue }}</li>
      </ul>
    </section>

    <div class="mt-4 flex gap-2">
      <Button variant="outline" class="flex-1" :loading="savingDraft" data-save-draft @click="handleSaveDraft">
        保存修改
      </Button>
      <Button variant="cinnabar" class="flex-1" :disabled="issues.length > 0" :loading="confirming" data-confirm-plan @click="handleConfirm">
        <Check class="size-4" />
        确认规划
      </Button>
    </div>
  </div>
</template>
