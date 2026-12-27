<script setup lang="ts">
/**
 * 整书规划草稿编辑器（M12 DRAFT）：
 * 左栏卷脊导航 + 中栏故事骨架/分卷章卡（限宽）+ 右栏校验与约束 + 底部粘性操作条。
 * 与确认态三栏工作台共用栏宽节奏和纸卡语言；仅负责表单与内容装配，保存/确认由父级调用 useBookPlan。
 */
import { computed, nextTick, reactive, ref, watch } from 'vue'
import { ArrowDown, ArrowUp, Check, CheckCircle2, ChevronDown, ChevronUp, History, Lock, Plus, Trash2 } from 'lucide-vue-next'
import { Badge, Button, Input, Textarea } from '@/components/ui'
import type { BookChapterCard, BookPlanContent, BookPlanVo, BookVolumeSummary } from '@/api/wholeBook'
import { groupDraftChapters, type DraftChapterGroup } from '@/utils/planDraft'

const props = defineProps<{
  draftPlan: BookPlanVo
  bookName?: string
  savingDraft?: boolean
  confirming?: boolean
  refining?: boolean
}>()

const emit = defineEmits<{
  save: [content: BookPlanContent]
  confirm: [content: BookPlanContent]
  'refine-volume': [volumeKey?: string | null]
  history: []
  'new-version': []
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

/** 当前选中的章卡下标（中栏只展示这一章；左栏章目与上一章/下一章切换） */
const selectedIndex = ref(0)

/** 规划进入 DRAFT 或版本变化时同步一次表单（保存返回的新版本直接呈现服务端结果），保留仍合法的选中章 */
watch(
  () => props.draftPlan,
  (source) => {
    if (!source) return
    syncDraft(source)
    selectedIndex.value = Math.min(selectedIndex.value, Math.max(0, draftForm.chapters.length - 1))
  },
  { immediate: true },
)

/** 故事骨架默认收起为三行摘要，展开后输入框自动增高不出现内部滚动 */
const skeletonExpanded = ref(false)
const skeletonFieldsRef = ref<HTMLElement | null>(null)

const skeletonSummary = computed(() => [
  { key: 'mainPlot', label: '故事主线', value: draftForm.mainPlot.trim() },
  { key: 'arcs', label: '人物弧光', value: lines(draftForm.characterArcs).join('；') },
  { key: 'ending', label: '结局方向', value: draftForm.endingDirection.trim() },
])

function resizeSkeletonFields() {
  skeletonFieldsRef.value?.querySelectorAll<HTMLTextAreaElement>('textarea').forEach((field) => {
    field.style.height = 'auto'
    if (field.scrollHeight > 0) field.style.height = `${field.scrollHeight}px`
  })
}

watch(
  [skeletonExpanded, () => draftForm.mainPlot, () => draftForm.characterArcs, () => draftForm.endingDirection],
  () => resizeSkeletonFields(),
  { flush: 'post' },
)

const totalPlannedWords = computed(() =>
  draftForm.chapters.reduce((sum, card) => sum + (Number(card.targetWords) || 0), 0),
)

const issues = computed(() => props.draftPlan.validationIssues ?? [])
/** 续写规划从 continuation.startOrdinal 起算绝对章序 */
const nextOrdinal = computed(() => props.draftPlan.continuation?.startOrdinal ?? 1)
const lastOrdinal = computed(() => nextOrdinal.value + Math.max(0, draftForm.chapters.length - 1))
const volumes = computed(() => props.draftPlan.content?.volumes ?? [])
const groups = computed(() => groupDraftChapters(volumes.value, draftForm.chapters.length, nextOrdinal.value))
const selectedGroup = computed(
  () => groups.value.find((group) => group.indices.includes(selectedIndex.value)) ?? null,
)

const mainRef = ref<HTMLElement | null>(null)

/** 选中一章（不做长页滚动定位）：中栏只渲染选中的章卡，宽屏下回到中栏顶部 */
async function selectCard(index: number) {
  if (index < 0 || index >= draftForm.chapters.length) return
  selectedIndex.value = index
  await nextTick()
  mainRef.value?.scrollTo?.({ top: 0 })
}

function moveCard(index: number, delta: -1 | 1) {
  const target = index + delta
  if (target < 0 || target >= draftForm.chapters.length) return
  const cards = draftForm.chapters
  ;[cards[index], cards[target]] = [cards[target], cards[index]]
  if (selectedIndex.value === index) selectedIndex.value = target
  else if (selectedIndex.value === target) selectedIndex.value = index
}

function removeCard(index: number) {
  draftForm.chapters.splice(index, 1)
  selectedIndex.value = Math.min(selectedIndex.value, Math.max(0, draftForm.chapters.length - 1))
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
  void selectCard(draftForm.chapters.length - 1)
}

/** 当前卷 = 包含下一待写章序的卷（服务端同样校验） */
function isCurrentVolume(volume: BookVolumeSummary | null): boolean {
  if (!volume || volume.startOrdinal == null || volume.endOrdinal == null) return false
  return nextOrdinal.value >= volume.startOrdinal && nextOrdinal.value <= volume.endOrdinal
}

function groupTitle(group: DraftChapterGroup): string {
  if (group.volumeNo != null) return `第 ${group.volumeNo} 卷`
  return volumes.value.length ? '未归属卷' : '未分卷'
}

function groupWords(group: DraftChapterGroup): number {
  return group.indices.reduce((sum, index) => sum + (Number(draftForm.chapters[index]?.targetWords) || 0), 0)
}

const VOLUME_STATUS_LABEL: Record<string, string> = { SUMMARY: '概要', REFINED: '已细化' }

function volumeStatusLabel(status?: string | null): string {
  const key = status ?? 'SUMMARY'
  return VOLUME_STATUS_LABEL[key] ?? key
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
  <div data-plan-draft class="flex h-full min-h-0 flex-col bg-paper">
    <!-- 窄屏头（<lg）：版本与版本历史；宽屏由左栏卷脊头承载 -->
    <header class="flex shrink-0 items-center gap-2 border-b border-mist-line bg-paper-surface px-4 py-2 lg:hidden" data-draft-mobile-head>
      <span class="text-xs text-ink-secondary">规划第 {{ nextOrdinal }}–{{ lastOrdinal }} 章 · 第 {{ draftPlan.revision }} 版</span>
      <Button variant="ghost" size="sm" class="ml-auto" data-new-version-mobile @click="emit('new-version')">
        新建版本
      </Button>
      <Button variant="ghost" size="sm" data-plan-history-mobile @click="emit('history')">
        <History class="size-3.5" />
        版本历史
      </Button>
    </header>

    <!-- <lg 单列整体滚动；lg+ 三栏各自滚动 -->
    <div class="grid min-h-0 flex-1 grid-cols-1 overflow-y-auto lg:grid-cols-[240px_minmax(0,1fr)_300px] lg:overflow-hidden min-[1120px]:grid-cols-[280px_minmax(0,1fr)_360px] xl:grid-cols-[318px_minmax(0,1fr)_360px] 2xl:grid-cols-[340px_minmax(0,1fr)_380px]">
      <!-- 左栏：卷脊导航 -->
      <aside class="hidden min-h-0 flex-col overflow-hidden border-r border-mist-line bg-paper lg:flex" aria-label="规划卷目" data-draft-spine>
        <header class="shrink-0 border-b border-mist-line px-4 pb-3 pt-4">
          <p class="text-caption font-medium tracking-wide text-ink-tertiary">整书规划 · 草稿</p>
          <div class="mt-1 flex items-center gap-2">
            <span class="min-w-0 truncate font-book text-base font-semibold text-ink">{{ bookName || '整书规划' }}</span>
          </div>
          <div class="mt-2 flex flex-wrap items-center gap-2">
            <span class="rounded-sm bg-cinnabar-wash px-1.5 py-0.5 text-caption font-medium text-cinnabar">第 {{ draftPlan.revision }} 版 · 草稿</span>
            <span class="text-caption text-ink-tertiary">第 {{ nextOrdinal }}–{{ lastOrdinal }} 章</span>
          </div>
          <div class="mt-3 flex flex-wrap items-center gap-1.5">
            <Button variant="outline" size="sm" data-plan-history @click="emit('history')">
              <History class="size-3.5" />
              版本历史
            </Button>
            <Button
              variant="outline"
              size="sm"
              title="可修改章节数、字数等设定后生成新版"
              data-plan-new-version
              @click="emit('new-version')"
            >
              新建版本
            </Button>
          </div>
        </header>

        <nav class="min-h-0 flex-1 overflow-y-auto px-2 py-1.5" aria-label="草稿章目">
          <p v-if="!groups.length" class="px-2 py-4 text-xs leading-5 text-ink-tertiary">暂无章节卡，可在右侧追加。</p>
          <section v-for="group in groups" :key="group.key" class="mb-2 last:mb-0">
            <div class="flex items-baseline gap-2 px-2 pb-1 pt-2">
              <span class="size-1.5 shrink-0 self-center rounded-full bg-mist-line" aria-hidden="true" />
              <span class="min-w-0 truncate font-book text-xs font-semibold text-ink-secondary">{{ groupTitle(group) }}</span>
              <span class="ml-auto shrink-0 text-caption text-ink-tertiary">第 {{ group.startOrdinal }}–{{ group.endOrdinal }} 章</span>
            </div>
            <div class="space-y-0.5">
              <button
                v-for="index in group.indices"
                :key="draftForm.chapters[index]?.chapterKey ?? `spine-${index}`"
                type="button"
                class="relative flex w-full items-center gap-2 rounded-md border px-2 py-1.5 text-left transition-colors duration-150 ease-[var(--ease-paper)] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
                :class="index === selectedIndex
                  ? 'border-mist-line bg-paper-surface text-ink shadow-card before:absolute before:bottom-1.5 before:left-0 before:top-1.5 before:w-[3px] before:rounded-full before:bg-ink-indigo'
                  : 'border-transparent text-ink-secondary hover:bg-paper-surface/60 hover:text-ink'"
                :aria-label="`选择第 ${nextOrdinal + index} 章`"
                :aria-current="index === selectedIndex ? 'true' : undefined"
                :data-draft-spine-chapter="nextOrdinal + index"
                @click="selectCard(index)"
              >
                <span class="w-5 shrink-0 text-right font-mono text-caption tabular-nums text-ink-tertiary" aria-hidden="true">
                  {{ String(nextOrdinal + index).padStart(2, '0') }}
                </span>
                <span class="min-w-0 flex-1 truncate font-book text-body-sm font-medium">
                  {{ draftForm.chapters[index]?.title?.trim() || `第 ${nextOrdinal + index} 章` }}
                </span>
              </button>
            </div>
          </section>
        </nav>

        <footer class="flex shrink-0 items-center justify-between gap-2 border-t border-mist-line px-4 py-2 text-caption text-ink-tertiary">
          <span>{{ volumes.length }} 卷 · {{ draftForm.chapters.length }} 章</span>
          <span>确认后锁定</span>
        </footer>
      </aside>

      <!-- 中栏：故事骨架 + 分卷章节卡（限宽居中） -->
      <main ref="mainRef" class="min-h-0 min-w-0 lg:overflow-y-auto" data-draft-main>
        <div class="mx-auto w-full max-w-3xl space-y-4 px-4 py-4 lg:px-6 lg:py-5">
          <section class="rounded-lg border border-mist-line bg-paper-surface p-4 shadow-card" aria-label="故事骨架" data-draft-skeleton>
            <header class="flex flex-wrap items-center gap-2">
              <h3 class="font-book text-sm font-semibold text-ink">故事骨架</h3>
              <span class="text-caption text-ink-tertiary">故事主线、人物弧光与结局方向</span>
              <Button
                variant="ghost"
                size="sm"
                class="ml-auto"
                :aria-expanded="skeletonExpanded"
                aria-controls="plan-draft-skeleton-fields"
                data-skeleton-toggle
                @click="skeletonExpanded = !skeletonExpanded"
              >
                <ChevronUp v-if="skeletonExpanded" class="size-3.5" />
                <ChevronDown v-else class="size-3.5" />
                {{ skeletonExpanded ? '收起' : '展开编辑' }}
              </Button>
            </header>

            <!-- 收起态：三行摘要，超出省略号（悬停 title 看全文） -->
            <dl v-show="!skeletonExpanded" class="mt-2 space-y-1" data-skeleton-summary>
              <div v-for="item in skeletonSummary" :key="item.key" class="flex items-start gap-2 text-xs leading-5">
                <dt class="w-16 shrink-0 text-ink-tertiary">{{ item.label }}</dt>
                <dd
                  class="min-w-0 flex-1 truncate"
                  :class="item.value ? 'text-ink-secondary' : 'text-ink-tertiary'"
                  :title="item.value || undefined"
                >
                  {{ item.value || '未填写' }}
                </dd>
              </div>
            </dl>

            <!-- 展开态：输入框随内容自动增高，不截断 -->
            <div
              v-show="skeletonExpanded"
              id="plan-draft-skeleton-fields"
              ref="skeletonFieldsRef"
              class="mt-3 space-y-3"
              data-skeleton-fields
            >
              <label class="block">
                <span class="mb-1 block text-xs font-medium text-ink-secondary">故事主线</span>
                <Textarea v-model="draftForm.mainPlot" :rows="2" class="min-h-[4.5rem] resize-none overflow-hidden" data-draft-main-plot />
              </label>
              <label class="block">
                <span class="mb-1 block text-xs font-medium text-ink-secondary">人物弧光（每行一条）</span>
                <Textarea v-model="draftForm.characterArcs" :rows="2" class="min-h-[4.5rem] resize-none overflow-hidden" data-draft-arcs />
              </label>
              <label class="block">
                <span class="mb-1 block text-xs font-medium text-ink-secondary">结局方向</span>
                <Textarea v-model="draftForm.endingDirection" :rows="2" class="min-h-[4.5rem] resize-none overflow-hidden" data-draft-ending />
              </label>
            </div>
          </section>

          <p
            v-if="draftPlan.sourcePlanId"
            class="rounded-md border border-mist-line bg-paper px-3 py-2 text-xs leading-5 text-ink-secondary"
            role="status"
            data-refined-hint
          >
            细化草稿：下方章节卡已更新，保存并确认规划后生效。
          </p>

          <!-- 章节卡：单章展示（左栏章目 / 上一章 / 下一章切换），顺序即章序 -->
          <section aria-label="章节卡" data-draft-chapters>
            <header class="flex items-center gap-2">
              <h3 class="font-book text-sm font-semibold text-ink">章节卡（{{ draftForm.chapters.length }}）</h3>
              <Button variant="ghost" size="sm" class="ml-auto" data-append-card @click="appendCard">
                <Plus class="size-3.5" />
                追加
              </Button>
            </header>

            <template v-if="selectedGroup">
              <!-- 单章切换条 -->
              <div class="mt-2 flex flex-wrap items-center gap-2" data-chapter-switcher>
                <Button
                  variant="outline"
                  size="sm"
                  :disabled="selectedIndex === 0"
                  data-prev-chapter
                  @click="selectCard(selectedIndex - 1)"
                >
                  上一章
                </Button>
                <span class="text-caption text-ink-secondary" data-chapter-progress>
                  第 {{ nextOrdinal + selectedIndex }} 章 / 共 {{ draftForm.chapters.length }} 章
                </span>
                <Button
                  variant="outline"
                  size="sm"
                  :disabled="selectedIndex >= draftForm.chapters.length - 1"
                  data-next-chapter
                  @click="selectCard(selectedIndex + 1)"
                >
                  下一章
                </Button>
                <span class="ml-auto hidden text-caption text-ink-tertiary sm:inline">点左侧章目可切换</span>
              </div>

              <!-- 当前章所属分卷头 -->
              <section
                class="mt-3"
                :aria-label="groupTitle(selectedGroup)"
                :data-draft-volume="selectedGroup.volumeNo ?? selectedGroup.key"
              >
                <header class="flex flex-wrap items-center gap-2 px-0.5">
                  <h4 class="font-book text-xs font-semibold text-ink-secondary">{{ groupTitle(selectedGroup) }}</h4>
                  <span class="text-caption text-ink-tertiary">
                    第 {{ selectedGroup.startOrdinal }}–{{ selectedGroup.endOrdinal }} 章 · {{ selectedGroup.indices.length }} 章 / 约 {{ groupWords(selectedGroup).toLocaleString() }} 字
                  </span>
                  <Badge v-if="selectedGroup.volume" variant="outline">{{ volumeStatusLabel(selectedGroup.volume.status) }}</Badge>
                  <Button
                    v-if="isCurrentVolume(selectedGroup.volume)"
                    variant="outline"
                    size="sm"
                    class="ml-auto"
                    :loading="refining"
                    data-refine-volume
                    @click="handleRefineVolume(selectedGroup.volume?.volumeKey)"
                  >
                    细化本卷
                  </Button>
                </header>

                <article
                  :key="draftForm.chapters[selectedIndex]?.chapterKey ?? `new-${selectedIndex}`"
                  class="mt-2 rounded-lg border border-mist-line bg-paper-surface p-3 shadow-card"
                  :data-chapter-card="selectedIndex"
                >
                  <div class="flex items-center gap-2">
                    <span class="shrink-0 font-book text-xs font-semibold text-cinnabar" :data-card-ordinal="nextOrdinal + selectedIndex">
                      第 {{ nextOrdinal + selectedIndex }} 章
                    </span>
                    <Input v-model="draftForm.chapters[selectedIndex].title" class="h-8 flex-1" placeholder="章名" />
                    <div class="flex shrink-0 items-center gap-0.5">
                      <Button
                        variant="ghost"
                        size="sm"
                        :disabled="selectedIndex === 0"
                        :aria-label="`上移第 ${nextOrdinal + selectedIndex} 章`"
                        @click="moveCard(selectedIndex, -1)"
                      >
                        <ArrowUp class="size-3.5" />
                      </Button>
                      <Button
                        variant="ghost"
                        size="sm"
                        :disabled="selectedIndex === draftForm.chapters.length - 1"
                        :aria-label="`下移第 ${nextOrdinal + selectedIndex} 章`"
                        @click="moveCard(selectedIndex, 1)"
                      >
                        <ArrowDown class="size-3.5" />
                      </Button>
                      <Button
                        variant="ghost"
                        size="sm"
                        :aria-label="`删除第 ${nextOrdinal + selectedIndex} 章`"
                        @click="removeCard(selectedIndex)"
                      >
                        <Trash2 class="size-3.5" />
                      </Button>
                    </div>
                  </div>

                  <div class="mt-2 grid gap-2 sm:grid-cols-2">
                    <label class="block">
                      <span class="mb-1 block text-caption text-ink-secondary">本章目标</span>
                      <Textarea v-model="draftForm.chapters[selectedIndex].objective" :rows="2" placeholder="本章目标" />
                    </label>
                    <label class="block">
                      <span class="mb-1 block text-caption text-ink-secondary">本章转折</span>
                      <Textarea v-model="draftForm.chapters[selectedIndex].plotTurn" :rows="2" placeholder="本章转折" />
                    </label>
                  </div>

                  <div class="mt-2 grid grid-cols-3 gap-2">
                    <label class="block">
                      <span class="mb-1 block text-caption text-ink-secondary">目标字数</span>
                      <Input v-model="draftForm.chapters[selectedIndex].targetWords" inputmode="numeric" class="h-8" placeholder="2500" />
                    </label>
                    <label class="block">
                      <span class="mb-1 block text-caption text-ink-secondary">故事时间</span>
                      <Input v-model="draftForm.chapters[selectedIndex].storyTime" class="h-8" placeholder="例：第三天夜里" />
                    </label>
                    <label class="block">
                      <span class="mb-1 block text-caption text-ink-secondary">质量档（重点章提档）</span>
                      <select
                        v-model="draftForm.chapters[selectedIndex].qualityMode"
                        class="h-8 w-full rounded-md border border-mist-line bg-paper-surface px-2 text-xs text-ink focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
                        :data-card-quality="selectedIndex"
                      >
                        <option :value="null">标准</option>
                        <option value="REFINED">精修（规划+润色）</option>
                        <option value="PRECISE">精确（双稿择优）</option>
                      </select>
                    </label>
                  </div>
                </article>
              </section>
            </template>

            <p
              v-else
              class="mt-3 rounded-lg border border-dashed border-mist-line bg-paper-surface px-4 py-6 text-center text-xs text-ink-tertiary"
              data-draft-empty
            >
              暂无章节卡，点击「追加」新增第一章。
            </p>
          </section>
        </div>
      </main>

      <!-- 右栏：校验与锁定约束 -->
      <aside
        class="min-w-0 border-t border-mist-line bg-paper-surface lg:flex lg:min-h-0 lg:flex-col lg:overflow-y-auto lg:border-l lg:border-t-0"
        aria-label="校验与约束"
        data-draft-rail
      >
        <div class="space-y-3 p-3 lg:p-4">
          <section
            v-if="issues.length"
            class="rounded-lg border border-cinnabar-line bg-cinnabar-wash/50 p-3"
            aria-label="校验提示"
            data-plan-issues
          >
            <h4 class="text-xs font-semibold text-cinnabar">以下问题需要解决后才能确认：</h4>
            <ul class="mt-1 list-disc space-y-0.5 pl-4 text-xs leading-5 text-cinnabar">
              <li v-for="(issue, index) in issues" :key="index">{{ issue }}</li>
            </ul>
          </section>
          <section v-else class="rounded-lg border border-mist-line bg-paper p-3" aria-label="校验通过" data-plan-ok>
            <h4 class="text-xs font-semibold text-ink">校验</h4>
            <p class="mt-1 flex items-center gap-1 text-xs leading-5 text-ink-secondary">
              <CheckCircle2 class="size-3.5 shrink-0 text-success" aria-hidden="true" />
              校验通过，可确认规划
            </p>
          </section>

          <section v-if="draftPlan.intent.lockedConstraints?.length" aria-label="锁定约束">
            <h4 class="flex items-center gap-1 text-xs font-semibold text-ink-secondary">
              <Lock class="size-3" />锁定约束（确认后不可修改）
            </h4>
            <ul class="mt-2 space-y-1">
              <li
                v-for="(constraint, index) in draftPlan.intent.lockedConstraints"
                :key="index"
                class="rounded border border-mist-line bg-paper px-2.5 py-1.5 text-xs leading-5 text-ink"
                :data-locked-constraint="index"
              >
                {{ constraint }}
              </li>
            </ul>
          </section>
        </div>
      </aside>
    </div>

    <!-- 底部操作条：所有断点始终可见 -->
    <footer
      class="flex shrink-0 flex-wrap items-center gap-2 border-t border-mist-line bg-paper-surface px-4 py-2.5"
      data-draft-actions
    >
      <p class="min-w-0 text-xs leading-5 text-ink-secondary">
        共 <strong class="font-semibold text-ink">{{ draftForm.chapters.length }}</strong> 章 ·
        约 <strong class="font-semibold text-ink">{{ totalPlannedWords.toLocaleString() }}</strong> 字
        <span v-if="issues.length" class="ml-2 text-cinnabar" data-draft-issues-summary>
          还有 {{ issues.length }} 项校验问题
        </span>
      </p>
      <div class="ml-auto flex shrink-0 items-center gap-2">
        <Button variant="outline" :loading="savingDraft" :disabled="confirming" data-save-draft @click="handleSaveDraft">
          保存修改
        </Button>
        <Button
          variant="cinnabar"
          :disabled="issues.length > 0 || savingDraft"
          :loading="confirming || savingDraft"
          data-confirm-plan
          @click="handleConfirm"
        >
          <Check class="size-4" />
          确认规划
        </Button>
      </div>
    </footer>
  </div>
</template>
