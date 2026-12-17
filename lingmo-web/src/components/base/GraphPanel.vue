<script setup lang="ts">
/**
 * 人物关系谱（清单 §5.2）：角色卡 + 全量关系边 + 章节滑杆。
 * 节点布局只算一次；滑杆只改变边的章节状态，抽屉展示角色卡与正典依据。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, ChevronLeft, ChevronRight, Pause, Play } from 'lucide-vue-next'
import { Badge, Button, Sheet } from '@/components/ui'
import RelationGraph from '@/components/base/RelationGraph.vue'
import ReviewSheet from '@/components/base/ReviewSheet.vue'
import InkError from '@/components/base/InkError.vue'
import { listCharacterCards, listCharacterRelationships } from '@/api/knowledge'
import { listWikiAnchors, listWikiPages } from '@/api/wiki'
import { pageChapterDrafts } from '@/api/chapters'
import { getReviewOverview } from '@/api/governance'
import type { CharacterCardVo, CharacterRelationship, WikiAnchor } from '@/api/types'
import {
  chapterDomain,
  degreeByCharacter,
  edgeStateAt,
  layoutGraph,
  neighborsOf,
  reviewFlags,
  wikiPageByCharacter,
  type RelationEdgeView,
  type RelationNodeView,
} from '@/utils/relationGraph'
import { useToast } from '@/composables/useToast'
import { buildContextSnippet, setPendingContext } from '@/utils/wikiGraphV2'
import type { WikiGraphEdge, WikiGraphNode } from '@/api/types'

const route = useRoute()
const router = useRouter()
const toast = useToast()
const props = defineProps<{ bookId?: number }>()
const bookId = props.bookId ?? Number(route.params.bookId)

const cards = ref<CharacterCardVo[]>([])
const relations = ref<CharacterRelationship[]>([])
const wikiPages = ref([] as Awaited<ReturnType<typeof listWikiPages>>)
const chapterCount = ref(0)
const chapter = ref(1)

const loading = ref(false)
const error = ref<string | null>(null)
const playing = ref(false)
let playTimer: ReturnType<typeof setInterval> | null = null

const selectedId = ref<number | null>(null)
const highlightIds = ref<number[] | null>(null)

/* P2 联动写作：多选 2–3 个节点，把关系带入本章上下文 */
const multiSelectMode = ref(false)
const multiSelected = ref<Set<number>>(new Set())
const drawerOpen = ref(false)
const anchors = ref<WikiAnchor[]>([])
const anchorsLoading = ref(false)
/** 人审待办（正典冲突 + 待证断言）按角色聚合，供朱砂脉冲环使用 */
const conflictIds = ref<number[]>([])
const reviewOpen = ref(false)
const reviewInitialType = ref<'conflict' | 'assertion'>('conflict')
const reviewCharacterId = ref<number | null>(null)

const maxChapter = computed(() => chapterDomain(chapterCount.value, relations.value))
const degrees = computed(() => degreeByCharacter(relations.value))
const positions = computed(() => new Map(layoutGraph(cards.value, relations.value).map((p) => [p.id, p])))
const wikiByCharacter = computed(() => wikiPageByCharacter(wikiPages.value))

const nodes = computed<RelationNodeView[]>(() =>
  cards.value.map((card) => ({
    id: card.id!,
    name: card.name ?? '未命名',
    x: positions.value.get(card.id!)?.x ?? 0,
    y: positions.value.get(card.id!)?.y ?? 0,
    degree: degrees.value.get(card.id!) ?? 0,
    synced: wikiByCharacter.value.has(card.id!),
  })),
)

const edges = computed<RelationEdgeView[]>(() =>
  relations.value.map((rel) => ({
    id: rel.id,
    from: rel.fromCharacterId!,
    to: rel.toCharacterId!,
    state: edgeStateAt(rel, chapter.value),
    intensity: rel.intensity,
    type: rel.relationshipType,
    description: rel.description,
  })),
)

const selectedCard = computed(() => cards.value.find((c) => c.id === selectedId.value) ?? null)
const selectedWikiPage = computed(() =>
  selectedId.value == null ? null : wikiByCharacter.value.get(selectedId.value) ?? null,
)
const selectedRelations = computed(() =>
  relations.value.filter(
    (rel) => rel.fromCharacterId === selectedId.value || rel.toCharacterId === selectedId.value,
  ),
)
const sortedAnchors = computed(() =>
  [...anchors.value].sort((a, b) => (a.chapterNum ?? 0) - (b.chapterNum ?? 0)),
)

function otherName(rel: CharacterRelationship): string {
  const otherId = rel.fromCharacterId === selectedId.value ? rel.toCharacterId : rel.fromCharacterId
  return cards.value.find((c) => c.id === otherId)?.name ?? `角色 ${otherId ?? '?'}`
}

function rangeLabel(rel: CharacterRelationship): string {
  const from = rel.chapterFrom != null ? `第${rel.chapterFrom}章` : '开篇'
  const to = rel.chapterTo != null ? `第${rel.chapterTo}章` : '至今'
  return `${from} — ${to}`
}

/** 只需最大章号：先探 total 再取末页（后端按 number 升序），避免为计数拉全量且无固定上限 */
async function loadChapterMaxNumber(id: number): Promise<number> {
  const first = await pageChapterDrafts({ bookId: id, pageNum: 1, pageSize: 1 })
  const total = first.total ?? 0
  if (total <= 0) return Math.max(0, ...(first.records ?? []).map((c) => c.number ?? 0))
  const lastNum = Math.ceil(total / 200)
  const last = lastNum === 1 ? first : await pageChapterDrafts({ bookId: id, pageNum: lastNum, pageSize: 200 })
  return Math.max(
    0,
    ...(last.records ?? []).map((c) => c.number ?? 0),
    ...(first.records ?? []).map((c) => c.number ?? 0),
  )
}

async function load() {
  loading.value = true
  error.value = null
  try {
    const [cardList, edgeList, pageList, chapterMax] = await Promise.all([
      listCharacterCards(bookId),
      listCharacterRelationships(bookId),
      listWikiPages(bookId, { entityType: 'CHARACTER' }),
      loadChapterMaxNumber(bookId),
    ])
    // 角色卡 id 是雪花 id，HTTP 层以字符串返回以免丢精度；关系边的角色 id 是数值，
    // 图谱内部按数值聚合，这里统一归一化（两侧都按同一规则取整，节点与边才能对上）。
    cards.value = (cardList ?? []).map((card) => ({ ...card, id: Number(card.id) }))
    relations.value = edgeList ?? []
    wikiPages.value = pageList ?? []
    chapterCount.value = chapterMax
    chapter.value = maxChapter.value
  } catch (err) {
    error.value = err instanceof Error ? err.message : String(err)
    toast.error('关系谱加载失败', error.value ?? undefined)
  } finally {
    loading.value = false
  }
  // 人审待办不阻塞图谱；失败时只是不画脉冲环
  try {
    const overview = await getReviewOverview(bookId)
    conflictIds.value = [
      ...reviewFlags([...(overview?.conflict ?? []), ...(overview?.assertion ?? [])]).keys(),
    ]
  } catch {
    conflictIds.value = []
  }
}

async function onSelect(id: number) {
  if (multiSelectMode.value) {
    const next = new Set(multiSelected.value)
    if (next.has(id)) next.delete(id)
    else if (next.size < 3) next.add(id)
    multiSelected.value = next
    return
  }
  selectedId.value = id
  highlightIds.value = [...neighborsOf(id, relations.value)]
  drawerOpen.value = true
  anchors.value = []
  const page = wikiByCharacter.value.get(id)
  if (!page?.id) return
  anchorsLoading.value = true
  try {
    anchors.value = await listWikiAnchors(page.id)
  } catch {
    anchors.value = []
  } finally {
    anchorsLoading.value = false
  }
}

function closeDrawer() {
  drawerOpen.value = false
  selectedId.value = null
  highlightIds.value = null
}

/** 把选中的 2–3 节点及其之间的边生成上下文，sessionStorage 交接后跳创作台 */
function bringContextToChapter() {
  const ids = [...multiSelected.value]
  const selectedNodes: WikiGraphNode[] = ids.map((id) => {
    const card = cards.value.find((c) => c.id === id)
    return {
      id,
      pageId: wikiByCharacter.value.get(id)?.id ?? id,
      title: card?.name ?? `#${id}`,
      entityType: 'CHARACTER',
    }
  })
  const kept = new Set(ids)
  const selectedEdges: WikiGraphEdge[] = relations.value
    .filter((r) => r.fromCharacterId != null && r.toCharacterId != null
      && kept.has(r.fromCharacterId) && kept.has(r.toCharacterId))
    .map((r) => ({
      from: r.fromCharacterId,
      to: r.toCharacterId,
      relationType: r.relationshipType,
      description: r.description,
      source: 'RELATIONSHIP' as const,
    }))
  const snippet = buildContextSnippet(selectedNodes, selectedEdges)
  if (!snippet) return
  setPendingContext(snippet)
  void router.push(`/creator/${bookId}`)
}

function openReview(characterId: number) {
  reviewCharacterId.value = characterId
  reviewInitialType.value = 'conflict'
  reviewOpen.value = true
}

function stopPlay() {
  if (playTimer) clearInterval(playTimer)
  playTimer = null
  playing.value = false
}

function togglePlay() {
  if (playing.value) {
    stopPlay()
    return
  }
  if (chapter.value >= maxChapter.value) chapter.value = 1
  playing.value = true
  playTimer = setInterval(() => {
    if (chapter.value >= maxChapter.value) {
      stopPlay()
      return
    }
    chapter.value += 1
  }, 1200)
}

function onSliderInput(event: Event) {
  stopPlay()
  chapter.value = Number((event.target as HTMLInputElement).value)
}

function step(delta: number) {
  stopPlay()
  chapter.value = Math.min(maxChapter.value, Math.max(1, chapter.value + delta))
}

function jumpToChapter(anchor: WikiAnchor) {
  if (!anchor.chapterNum && !anchor.sourceId) return
  void router.push(`/creator/${bookId}?chapter=${anchor.sourceId ?? anchor.chapterNum}`)
}

onMounted(load)
onBeforeUnmount(stopPlay)
</script>

<template>
      <div class="flex h-full min-h-0 flex-col bg-paper">
      <header class="flex shrink-0 flex-wrap items-center gap-2 border-b border-mist-line bg-paper-surface px-4 py-3">
        <h1 class="font-book text-lg font-semibold text-ink">人物关系谱</h1>
        <span class="text-xs text-ink-tertiary">角色印章与关系墨线随章节生长</span>
        <Button variant="ghost" size="sm" class="ml-auto" @click="router.push(`/knowledgeBase/${bookId}`)">
          <ArrowLeft class="size-3.5" />
          知识库
        </Button>
      </header>

      <main class="min-h-0 flex-1 p-4">
        <p v-if="loading" class="px-4 py-10 text-center text-xs text-ink-tertiary">装载中…</p>
        <InkError v-else-if="error" class="my-10" title="关系谱加载失败" :description="error" @retry="load" />
        <div v-else class="h-full overflow-hidden rounded-lg border border-mist-line bg-paper-surface">
          <div class="flex flex-wrap items-center gap-2 border-b border-mist-line px-3 py-2 text-caption text-ink-tertiary">
            <Button variant="ghost" size="sm" :aria-pressed="multiSelectMode" @click="multiSelectMode = !multiSelectMode; multiSelected = new Set()">
              {{ multiSelectMode ? '退出多选' : '多选带入' }}
            </Button>
            <span v-if="multiSelectMode">已选 {{ multiSelected.size }}/3（⌘/Ctrl 之外的点击切换）</span>
            <Button
              v-if="multiSelectMode"
              variant="default"
              size="sm"
              :disabled="multiSelected.size < 2"
              @click="bringContextToChapter"
            >把这几条关系带入本章上下文</Button>
          </div>
          <RelationGraph
            :nodes="nodes"
            :edges="edges"
            :highlight-ids="highlightIds"
            :conflict-ids="conflictIds"
            @select="onSelect"
            @review="openReview"
            @goto-cards="router.push(`/knowledgeBase/${bookId}`)"
          />
        </div>
      </main>

      <footer class="flex shrink-0 flex-wrap items-center gap-3 border-t border-mist-line bg-paper-surface px-4 py-3">
        <Button variant="ghost" size="sm" aria-label="上一章" :disabled="chapter <= 1" @click="step(-1)">
          <ChevronLeft class="size-4" />
        </Button>
        <span class="w-20 shrink-0 font-book text-sm text-ink">第 {{ chapter }} 章</span>
        <input
          data-chapter-slider
          type="range"
          min="1"
          :max="maxChapter"
          :value="chapter"
          class="min-w-32 flex-1 accent-cinnabar"
          :aria-label="`章节滑杆，共 ${maxChapter} 章`"
          @input="onSliderInput"
        />
        <Button variant="ghost" size="sm" aria-label="下一章" :disabled="chapter >= maxChapter" @click="step(1)">
          <ChevronRight class="size-4" />
        </Button>
        <Button variant="outline" size="sm" @click="togglePlay">
          <Pause v-if="playing" class="size-3.5" />
          <Play v-else class="size-3.5" />
          {{ playing ? '暂停' : '播放演化' }}
        </Button>
        <span class="text-caption text-ink-tertiary">1 — {{ maxChapter }} 章</span>
      </footer>
    </div>

    <Sheet
      :open="drawerOpen"
      :title="selectedCard?.name ?? '角色'"
      :description="`${selectedRelations.length} 条关系 · ${selectedWikiPage ? '已同步正典' : '未同步正典'}`"
      @update:open="(v) => !v && closeDrawer()"
    >
      <div class="space-y-4">
        <section v-if="selectedCard">
          <h3 class="font-book text-sm font-semibold text-ink">角色卡</h3>
          <div class="mt-2 flex flex-wrap gap-1.5">
            <Badge v-if="selectedCard.gender" variant="outline">{{ selectedCard.gender }}</Badge>
            <Badge v-if="selectedCard.age" variant="outline">{{ selectedCard.age }} 岁</Badge>
            <Badge v-if="selectedCard.occupation" variant="outline">{{ selectedCard.occupation }}</Badge>
          </div>
          <p class="mt-2 whitespace-pre-wrap text-xs leading-relaxed text-ink-secondary">
            {{ selectedCard.description || selectedCard.personality || '（暂无描述）' }}
          </p>
          <p v-if="selectedCard.goals" class="mt-1 text-xs text-ink-secondary">目标：{{ selectedCard.goals }}</p>
        </section>

        <section>
          <h3 class="font-book text-sm font-semibold text-ink">关系</h3>
          <ul v-if="selectedRelations.length" class="mt-2 space-y-2">
            <li
              v-for="rel in selectedRelations"
              :key="rel.id"
              class="rounded-md border border-mist-line bg-paper px-3 py-2 text-xs text-ink-secondary"
            >
              <div class="flex items-center gap-2">
                <span class="font-book text-[13px] text-ink">{{ otherName(rel) }}</span>
                <Badge variant="outline" class="text-caption">{{ rel.relationshipType ?? '关系' }}</Badge>
                <span v-if="rel.intensity != null" class="ml-auto text-ink-tertiary">强度 {{ rel.intensity }}</span>
              </div>
              <p class="mt-1">{{ rangeLabel(rel) }}</p>
              <p v-if="rel.description" class="mt-0.5 leading-relaxed">{{ rel.description }}</p>
            </li>
          </ul>
          <p v-else class="mt-2 text-xs text-ink-tertiary">暂无关系边。</p>
        </section>

        <section>
          <h3 class="font-book text-sm font-semibold text-ink">正典与章节</h3>
          <Button v-if="selectedWikiPage" variant="outline" size="sm" class="mt-2" @click="router.push(`/wiki/${bookId}`)">
            查看正典页
          </Button>
          <p v-else class="mt-2 text-xs text-ink-tertiary">该角色尚未同步正典页。</p>
          <Button
            v-if="selectedId != null && conflictIds.includes(selectedId)"
            data-open-review
            variant="outline"
            size="sm"
            class="mt-2 border-cinnabar/40 text-cinnabar"
            @click="openReview(selectedId!)"
          >
            查看冲突
          </Button>
          <p v-if="anchorsLoading" class="mt-2 text-xs text-ink-tertiary">依据装载中…</p>
          <ul v-else-if="sortedAnchors.length" class="mt-2 space-y-1">
            <li v-for="anchor in sortedAnchors" :key="anchor.id" class="rounded-md bg-paper px-2.5 py-1.5 text-xs text-ink-secondary">
              <span v-if="anchor.chapterNum">第 {{ anchor.chapterNum }} 章 · </span>
              {{ anchor.quote }}
              <button
                v-if="anchor.sourceId || anchor.chapterNum"
                type="button"
                class="ml-1 text-cinnabar hover:underline"
                @click="jumpToChapter(anchor)"
              >
                跳创作台
              </button>
            </li>
          </ul>
          <p v-else class="mt-2 text-xs text-ink-tertiary">暂无章节依据。</p>
        </section>
      </div>
    </Sheet>

    <ReviewSheet
      :open="reviewOpen"
      :book-id="bookId"
      :initial-type="reviewInitialType"
      :focus-character-id="reviewCharacterId"
      @update:open="reviewOpen = $event"
    />
  </template>
