<script setup lang="ts">
/**
 * Wiki 正典页工作台：类型/状态筛选 + 页卡编辑 + 别名覆盖 + 依据时间线 + 关系图谱
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { Badge, Button, ConfirmDialog, Dialog, Input, Select, Textarea } from '@/components/ui'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import WikiGraph from '@/components/base/WikiGraph.vue'
import EventTimeline from '@/components/base/EventTimeline.vue'
import { getBookInfo } from '@/api/books'
import * as worldApi from '@/api/world'
import * as wikiApi from '@/api/wiki'
import type { WikiAnchor, WikiGraphData, WikiPage, WikiPageDetail } from '@/api/types'
import { useToast } from '@/composables/useToast'
import { useConfirm } from '@/composables/useConfirm'
import { useAuth } from '@/composables/useAuth'
import { loadChapterIndex } from '@/utils/wikiGraphV2'
import { describeBootstrapResult } from '@/utils/wikiBootstrap'
import { wikiBootstrapErrorMessage } from '@/utils/wikiError'

const route = useRoute()
const router = useRouter()
const toast = useToast()
const { store } = useAuth()
const props = defineProps<{ bookId?: number }>()
const bookId = props.bookId ?? Number(route.params.bookId)
const bookTitle = ref('')
/** DEF-14：写操作仅作者可见；以服务端下发的 owned 为准（store.authorId 无填充流程） */
const owned = ref(false)
const canEdit = computed(() => owned.value && store.isLoggedIn)

const pages = ref<WikiPage[]>([])
const graph = ref<WikiGraphData | null>(null)
const typeFilter = ref('ALL')
const statusFilter = ref('CANON')
const keyword = ref('')
const selectedId = ref<number | null>(null)
const detail = ref<WikiPageDetail | null>(null)
const aliases = ref<string[]>([])
const anchors = ref<WikiAnchor[]>([])
const loading = ref(false)
const saving = ref(false)
const bootstrapping = ref(false)
const editing = ref(false)
const showGraph = ref(true)
const graphTab = ref(false)
const timelineTab = ref(false)
const worldEvents = ref<import('@/api/types').WorldEventVo[]>([])
const aliasInput = ref('')
const { state: deleteConfirm, confirm: openDeleteConfirm, settle: settleDelete } = useConfirm()
const form = reactive({ title: '', canonical: '', attrsText: '' })

/* ---------------- P2 v2 图谱筛选 ---------------- */
const graphEntityTypes = ref<string[]>([])
const graphOnlyChapter = ref(false)
const graphChapter = ref(1)
const chapterIndex = ref<Map<number, Set<number>>>(new Map())
/** 章节滑杆重载的防抖计时器与请求序号（丢弃过期响应） */
let graphTimer: ReturnType<typeof setTimeout> | null = null
let graphSeq = 0
const GRAPH_ENTITY_TYPES = [
  { label: '角色', value: 'CHARACTER' },
  { label: '地点', value: 'LOCATION' },
  { label: '势力', value: 'FACTION' },
  { label: '物品', value: 'ITEM' },
  { label: '规则', value: 'WORLD_RULE' },
]
const presentPageIds = computed(() => chapterIndex.value.get(graphChapter.value) ?? new Set<number>())
const maxChapter = computed(() => {
  let max = 0
  for (const k of chapterIndex.value.keys()) max = Math.max(max, k)
  for (const e of graph.value?.edges ?? []) max = Math.max(max, e.chapterNum ?? 0)
  return Math.max(1, max)
})
function toggleGraphType(value: string) {
  graphEntityTypes.value = graphEntityTypes.value.includes(value)
    ? graphEntityTypes.value.filter((v) => v !== value)
    : [...graphEntityTypes.value, value]
}

const typeOptions = [
  { label: '全部', value: 'ALL' },
  { label: '角色', value: 'CHARACTER' },
  { label: '地点', value: 'LOCATION' },
  { label: '势力', value: 'FACTION' },
  { label: '物品', value: 'ITEM' },
  { label: '世界规则', value: 'WORLD_RULE' },
]
const statusOptions = [
  { label: '正典', value: 'CANON' },
  { label: '草稿', value: 'DRAFT' },
  { label: '全部', value: 'ALL' },
  { label: '已废弃', value: 'DEPRECATED' },
]
const createTypes = [
  { label: '地点', value: 'LOCATION' },
  { label: '势力', value: 'FACTION' },
  { label: '物品', value: 'ITEM' },
  { label: '世界规则', value: 'WORLD_RULE' },
]
const createOpen = ref(false)
const createForm = reactive({ entityType: 'LOCATION', title: '', canonical: '', aliases: '' })

const filteredPages = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return pages.value.filter((page) => {
    if (typeFilter.value !== 'ALL' && page.entityType !== typeFilter.value) return false
    if (kw && !`${page.title ?? ''} ${aliasesOf(page.id ?? -1).join(' ')}`.toLowerCase().includes(kw)) return false
    return true
  })
})

function aliasesOf(pageId: number): string[] {
  if (pageId === selectedId.value) return aliases.value
  return []
}

const selectedPage = computed(() => pages.value.find((p) => p.id === selectedId.value) ?? null)
const sortedAnchors = computed(() =>
  [...anchors.value].sort((a, b) => (a.chapterNum ?? 0) - (b.chapterNum ?? 0)),
)
const attrEntries = computed(() => {
  const raw = detail.value?.page.attrs
  const parsed = typeof raw === 'string' ? JSON.parse(raw || '{}') : (raw ?? {})
  return parsed && typeof parsed === 'object'
    ? Object.entries(parsed as Record<string, unknown>).map(([key, value]) => ({ key, value: String(value) }))
    : []
})

const TYPE_LABEL: Record<string, string> = {
  CHARACTER: '角色', LOCATION: '地点', FACTION: '势力', ITEM: '物品', WORLD_RULE: '世界规则',
}

async function loadBook() {
  try {
    const book = await getBookInfo(bookId)
    bookTitle.value = book.bookName ?? ''
    owned.value = !!book.owned
  } catch {
    bookTitle.value = '作品'
    owned.value = false
  }
}

const pagesError = ref<string | null>(null)
const worldEventsError = ref<string | null>(null)
const graphError = ref<string | null>(null)

async function loadPages() {
  loading.value = true
  pagesError.value = null
  try {
    pages.value = await wikiApi.listWikiPages(bookId, {
      entityType: typeFilter.value === 'ALL' ? undefined : typeFilter.value,
      status: statusFilter.value,
    })
    if (!pages.value.some((p) => p.id === selectedId.value)) {
      selectedId.value = pages.value[0]?.id ?? null
    }
  } catch (err) {
    pagesError.value = err instanceof Error ? err.message : '请稍后重试'
    toast.error('正典页加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    loading.value = false
  }
}

async function loadWorldEvents() {
  worldEventsError.value = null
  try {
    worldEvents.value = await worldApi.listWorldEvents(bookId)
  } catch (err) {
    worldEventsError.value = err instanceof Error ? err.message : '请稍后重试'
  }
}

async function loadGraph() {
  const seq = ++graphSeq
  graphError.value = null
  let nextGraph: WikiGraphData
  try {
    const chapter = graphOnlyChapter.value ? graphChapter.value : undefined
    nextGraph = await wikiApi.getWikiGraph(bookId, { chapter })
  } catch (err) {
    graphError.value = err instanceof Error ? err.message : '请稍后重试'
    nextGraph = { nodes: [], edges: [] }
  }
  // 滑杆连续拖动会产生多次请求：只认最后一次，避免旧响应覆盖新章
  if (seq !== graphSeq) return
  graph.value = nextGraph
  const index = await buildChapterIndexFor(nextGraph)
  if (seq !== graphSeq) return
  chapterIndex.value = index
}

async function buildChapterIndexFor(data: WikiGraphData | null): Promise<Map<number, Set<number>>> {
  const nodes = data?.nodes ?? []
  const pagesForAnchors: WikiPage[] = nodes.map((n) => ({
    id: n.pageId ?? n.id,
    title: n.title,
    entityType: n.entityType,
    status: n.status,
  }))
  try {
    return await loadChapterIndex(pagesForAnchors, (pageId) => wikiApi.listWikiAnchors(pageId))
  } catch {
    return new Map()
  }
}

/** 滑杆每格都触发重载会打爆 anchors 请求：250ms 防抖，拖动停下再取数 */
watch([graphOnlyChapter, graphChapter], () => {
  if (graphTimer) clearTimeout(graphTimer)
  graphTimer = setTimeout(() => {
    graphTimer = null
    void loadGraph()
  }, 250)
})

onBeforeUnmount(() => {
  if (graphTimer) clearTimeout(graphTimer)
})

async function selectPage(pageId: number) {
  selectedId.value = pageId
  editing.value = false
  try {
    const [data, list] = await Promise.all([wikiApi.getWikiPage(pageId), wikiApi.listWikiAnchors(pageId)])
    detail.value = data
    aliases.value = [...data.aliases]
    anchors.value = list
    form.title = data.page.title ?? ''
    form.canonical = data.page.canonical ?? ''
    form.attrsText = JSON.stringify(data.page.attrs ?? {}, null, 2)
  } catch (err) {
    toast.error('页卡加载失败', err instanceof Error ? err.message : undefined)
  }
}

watch([typeFilter, statusFilter], () => { void loadPages() })
watch(selectedId, (id) => { if (id != null) void selectPage(id) })

async function savePage() {
  if (!selectedId.value) return
  saving.value = true
  try {
    let attrs: Record<string, unknown> = {}
    try { attrs = JSON.parse(form.attrsText || '{}') } catch { throw new Error('硬事实必须是合法 JSON') }
    await wikiApi.updateWikiPage(selectedId.value, {
      title: form.title.trim(),
      canonical: form.canonical,
      attrs,
    })
    editing.value = false
    toast.success('已保存，版本已更新')
    await Promise.all([loadPages(), selectPage(selectedId.value), loadGraph()])
  } catch (err) {
    toast.error('保存失败', err instanceof Error ? err.message : undefined)
  } finally {
    saving.value = false
  }
}

async function saveAliases() {
  if (!selectedId.value) return
  saving.value = true
  try {
    const result = await wikiApi.replaceWikiAliases(selectedId.value, aliases.value)
    if (result.skipped.length) {
      toast.warning(`${result.skipped.length} 个别名已被其他页占用，已跳过`)
    } else {
      toast.success('别名已保存')
    }
    await selectPage(selectedId.value)
  } catch (err) {
    toast.error('别名保存失败', err instanceof Error ? err.message : undefined)
  } finally {
    saving.value = false
  }
}

function addAlias() {
  const value = aliasInput.value.trim()
  if (value && !aliases.value.includes(value)) aliases.value.push(value)
  aliasInput.value = ''
}

async function changeStatus(status: string) {
  if (!selectedId.value) return
  try {
    await wikiApi.changeWikiPageStatus(selectedId.value, status)
    toast.success(status === 'DEPRECATED' ? '已废弃，该设定不再进入检索' : '已转为正典')
    await Promise.all([loadPages(), selectPage(selectedId.value), loadGraph()])
  } catch (err) {
    toast.error('状态更新失败', err instanceof Error ? err.message : undefined)
  }
}

async function removePage() {
  if (!selectedId.value) return
  try {
    await wikiApi.deleteWikiPage(selectedId.value)
    settleDelete(false)
    selectedId.value = null
    detail.value = null
    toast.success('设定页已删除')
    await Promise.all([loadPages(), loadGraph()])
  } catch (err) {
    toast.error('删除失败', err instanceof Error ? err.message : undefined)
  }
}

async function createPage() {
  try {
    const result = await wikiApi.createWikiPage(bookId, {
      entityType: createForm.entityType,
      title: createForm.title.trim(),
      canonical: createForm.canonical,
      aliases: createForm.aliases.split(/[,，\n]/).map((s) => s.trim()).filter(Boolean),
    })
    createOpen.value = false
    createForm.title = ''
    createForm.canonical = ''
    createForm.aliases = ''
    toast.success('设定页已创建')
    await loadPages()
    if (result.id) await selectPage(result.id)
    await loadGraph()
  } catch (err) {
    toast.error('新建失败', err instanceof Error ? err.message : undefined)
  }
}

async function bootstrap() {
  if (bootstrapping.value) return
  bootstrapping.value = true
  try {
    const result = await wikiApi.bootstrapWiki(bookId)
    const hint = describeBootstrapResult(result)
    if (hint.kind === 'empty') toast.warning('没有可初始化的设定', hint.detail)
    else if (hint.kind === 'no-chunks') toast.warning('设定页已就绪，检索片段未生成', hint.detail)
    else toast.success('初始化完成', hint.detail)
    await Promise.all([loadPages(), loadGraph()])
  } catch (err) {
    toast.error('初始化失败', wikiBootstrapErrorMessage(err))
  } finally {
    bootstrapping.value = false
  }
}

function jumpToChapter(anchor: WikiAnchor) {
  if (!anchor.chapterNum && !anchor.sourceId) {
    toast.warning('该依据没有关联章节')
    return
  }
  void router.push(`/creator/${bookId}?chapter=${anchor.sourceId ?? anchor.chapterNum}`)
}

/** P2：角色卡拖到稿纸，插入角色名 */
function onPageDragStart(event: DragEvent, page: WikiPage) {
  if (page.entityType !== 'CHARACTER') return
  const name = page.title?.trim()
  if (!name || !event.dataTransfer) return
  event.dataTransfer.setData('application/x-novel-character', name)
  event.dataTransfer.effectAllowed = 'copy'
}

function onGraphSelect(pageId: number) {
  void selectPage(pageId)
}

onMounted(async () => {
  await Promise.all([loadBook(), loadPages(), loadGraph(), loadWorldEvents()])
  // P4 引文角标深链：?page=<id> 直达对应正典页（id 不在当前筛选列表也直接按 id 加载）
  const focusPage = Number(route?.query?.page)
  if (Number.isFinite(focusPage) && focusPage > 0) {
    await selectPage(focusPage)
  } else if (selectedId.value != null) await selectPage(selectedId.value)
})
</script>

<template>
  <div class="flex h-full min-h-0 flex-col bg-paper">
    <header class="flex shrink-0 flex-wrap items-center gap-2 border-b border-mist-line bg-paper-surface px-4 py-3">
      <h1 class="font-book text-lg font-semibold text-ink">{{ bookTitle || '作品' }} · 正典设定</h1>
      <span class="text-xs text-ink-tertiary">正典页为 AI 写作的权威来源；动态状态仍在世界状态账本</span>
      <div class="ml-auto flex items-center gap-2">
        <Button v-if="canEdit" variant="outline" size="sm" :loading="bootstrapping" @click="bootstrap">初始化正典</Button>
        <Button variant="outline" size="sm" @click="router.push(`/graph/${bookId}`)">关系谱</Button>
        <Button variant="outline" size="sm" @click="timelineTab = !timelineTab">时间图</Button>
        <Button v-if="canEdit && !editing" variant="default" size="sm" @click="createOpen = true">新建设定页</Button>
        <Button variant="ghost" size="sm" class="xl:hidden" @click="graphTab = !graphTab">图谱</Button>
      </div>
    </header>

    <div class="flex min-h-0 flex-1">
      <aside class="hidden w-[280px] shrink-0 flex-col border-r border-mist-line bg-paper-surface/50 md:flex">
        <div class="space-y-2 border-b border-mist-line px-3 py-3">
          <Select v-model="typeFilter" :options="typeOptions" />
          <Select v-model="statusFilter" :options="statusOptions" />
          <Input v-model="keyword" placeholder="搜索标题…" />
        </div>
        <nav class="min-h-0 flex-1 overflow-y-auto p-2" aria-label="正典页列表">
          <p v-if="loading" class="px-2 py-3 text-xs text-ink-tertiary">装载中…</p>
          <InkError
            v-else-if="pagesError"
            compact
            title="正典页加载失败"
            :description="pagesError"
            @retry="loadPages"
          />
          <InkEmpty
            v-else-if="filteredPages.length === 0"
            title="还没有设定页"
            description="点右上角「初始化正典」从作品简介与角色卡生成，或手动新建。"
          />
          <button
            v-for="page in filteredPages"
            :key="page.id"
            type="button"
            class="mb-1 w-full rounded-md px-2.5 py-2 text-left transition-colors hover:bg-paper"
            :class="page.id === selectedId ? 'bg-ink-indigo/8 text-ink-indigo' : 'text-ink-secondary'"
            :draggable="canEdit && page.entityType === 'CHARACTER'"
            @dragstart="onPageDragStart($event, page)"
            @click="selectedId = page.id ?? null"
          >
            <span class="flex items-center gap-1.5">
              <Badge variant="outline" class="text-caption">{{ TYPE_LABEL[page.entityType || ''] || page.entityType }}</Badge>
              <span class="truncate text-[13px]">{{ page.title || '未命名' }}</span>
              <span class="ml-auto text-caption text-ink-tertiary">v{{ page.version ?? 1 }}</span>
            </span>
          </button>
        </nav>
      </aside>

      <main class="min-h-0 flex-1 overflow-y-auto p-4">
        <InkEmpty v-if="!selectedPage" title="从左侧选择一页正典设定。" />
        <template v-else>
          <div class="flex flex-wrap items-start gap-2">
            <div class="min-w-0 flex-1">
              <div class="flex flex-wrap items-center gap-2">
                <Badge variant="outline">{{ TYPE_LABEL[selectedPage.entityType || ''] || selectedPage.entityType }}</Badge>
                <h2 class="font-book text-xl font-semibold text-ink">{{ selectedPage.title }}</h2>
                <Badge :variant="selectedPage.status === 'CANON' ? 'default' : selectedPage.status === 'DRAFT' ? 'outline' : 'cinnabar'">
                  {{ selectedPage.status === 'CANON' ? '正典' : selectedPage.status === 'DRAFT' ? '草稿' : '已废弃' }}
                </Badge>
                <span class="text-xs text-ink-tertiary">v{{ selectedPage.version }} · {{ selectedPage.updatedAt?.slice(0, 10) }}</span>
              </div>
            </div>
            <div v-if="canEdit" class="flex items-center gap-2">
              <Button v-if="!editing" variant="outline" size="sm" @click="editing = true">编辑</Button>
              <template v-else>
                <Button variant="ghost" size="sm" @click="editing = false">取消</Button>
                <Button variant="default" size="sm" :loading="saving" @click="savePage">保存</Button>
              </template>
              <Button v-if="selectedPage.status === 'DRAFT'" variant="outline" size="sm" @click="changeStatus('CANON')">恢复为正典</Button>
              <Button v-else-if="selectedPage.status === 'CANON'" variant="ghost" size="sm" @click="changeStatus('DEPRECATED')">废弃</Button>
              <Button v-if="selectedPage.entityType !== 'CHARACTER'" variant="ghost" size="sm" @click="openDeleteConfirm({ title: '删除设定页', danger: true, confirmText: '确认删除' })">删除</Button>
            </div>
          </div>

          <section class="mt-4 rounded-lg border border-mist-line bg-paper-surface p-4">
            <h3 class="font-book text-sm font-semibold text-ink">硬事实</h3>
            <div v-if="!editing && attrEntries.length" class="mt-2 flex flex-wrap gap-2">
              <span v-for="entry in attrEntries" :key="entry.key" class="rounded-md border border-mist-line bg-paper px-2 py-1 text-xs text-ink-secondary">
                <span class="text-ink-tertiary">{{ entry.key }}</span> · {{ entry.value }}
              </span>
            </div>
            <p v-else-if="!editing" class="mt-2 text-xs text-ink-tertiary">暂无硬事实。</p>
            <Textarea v-else v-model="form.attrsText" :rows="4" placeholder='{"gender": "男"}' />
          </section>

          <section class="mt-4 rounded-lg border border-mist-line bg-paper-surface p-4">
            <h3 class="font-book text-sm font-semibold text-ink">正典正文</h3>
            <p v-if="!editing" class="mt-2 whitespace-pre-wrap text-sm leading-relaxed text-ink-secondary">{{ selectedPage.canonical || '（暂无正文）' }}</p>
            <Textarea v-else v-model="form.canonical" :rows="10" maxlength="4000" placeholder="这条设定的权威描述…" />
          </section>

          <section class="mt-4 rounded-lg border border-mist-line bg-paper-surface p-4">
            <div class="flex items-center justify-between">
              <h3 class="font-book text-sm font-semibold text-ink">别名</h3>
              <span class="text-caption text-ink-tertiary">全量覆盖 · 冲突项会跳过并提示</span>
            </div>
            <div class="mt-2 flex flex-wrap gap-2">
              <span v-for="(alias, index) in aliases" :key="alias" class="flex items-center gap-1 rounded-full bg-paper px-2 py-1 text-xs text-ink-secondary">
                {{ alias }}
                <button v-if="canEdit" type="button" class="text-cinnabar" :aria-label="`删除别名 ${alias}`" @click="aliases.splice(index, 1)">×</button>
              </span>
              <span v-if="!aliases.length" class="text-xs text-ink-tertiary">暂无别名</span>
            </div>
            <div v-if="canEdit" class="mt-3 flex gap-2">
              <Input v-model="aliasInput" placeholder="输入别名后回车添加" @keydown.enter.prevent="addAlias" />
              <Button variant="outline" size="sm" @click="addAlias">添加</Button>
              <Button variant="outline" size="sm" :loading="saving" @click="saveAliases">保存别名</Button>
            </div>
          </section>

          <section class="mt-4 rounded-lg border border-mist-line bg-paper-surface p-4">
            <h3 class="font-book text-sm font-semibold text-ink">章节依据</h3>
            <ol v-if="sortedAnchors.length" class="mt-2 space-y-2">
              <li v-for="anchor in sortedAnchors" :key="anchor.id" class="rounded-md border border-mist-line/60 bg-paper/60 px-3 py-2 text-xs text-ink-secondary">
                <div class="flex items-center gap-2">
                  <Badge variant="outline" class="text-caption">{{ anchor.sourceType }}</Badge>
                  <span v-if="anchor.chapterNum">第 {{ anchor.chapterNum }} 章</span>
                  <span v-if="anchor.confidence != null" class="text-ink-tertiary">置信度 {{ anchor.confidence }}</span>
                  <button v-if="canEdit && (anchor.sourceId || anchor.chapterNum)" type="button" class="ml-auto text-cinnabar hover:underline" @click="jumpToChapter(anchor)">跳创作台</button>
                </div>
                <p class="mt-1 leading-relaxed">{{ anchor.quote || '（无引文）' }}</p>
              </li>
            </ol>
            <p v-else class="mt-2 text-xs text-ink-tertiary">暂无依据。作者录入的设定可留空，章节策展后会自动追加。</p>
          </section>
        </template>
      </main>

      <aside v-show="showGraph && !graphTab" class="hidden w-[380px] shrink-0 border-l border-mist-line bg-paper-surface xl:block">
        <div class="space-y-2 border-b border-mist-line p-2">
          <div class="flex flex-wrap gap-1">
            <button
              v-for="t in GRAPH_ENTITY_TYPES"
              :key="t.value"
              type="button"
              class="rounded-full border px-2 py-0.5 text-caption transition-colors"
              :class="graphEntityTypes.includes(t.value) ? 'border-cinnabar bg-cinnabar-wash text-cinnabar' : 'border-mist-line text-ink-tertiary hover:text-ink'"
              :aria-pressed="graphEntityTypes.includes(t.value)"
              @click="toggleGraphType(t.value)"
            >{{ t.label }}</button>
          </div>
          <label class="flex items-center gap-2 text-caption text-ink-tertiary">
            <input v-model="graphOnlyChapter" type="checkbox" />
            只看本章
          </label>
          <label v-if="graphOnlyChapter" class="flex items-center gap-2 text-caption text-ink-tertiary">
            第 {{ graphChapter }} 章
            <input v-model.number="graphChapter" type="range" min="1" :max="maxChapter" class="flex-1" />
          </label>
        </div>
        <InkError
          v-if="graphError"
          compact
          class="m-2"
          title="图谱加载失败"
          :description="graphError"
          @retry="loadGraph"
        />
        <WikiGraph
          v-else
          :data="graph"
          :center-id="selectedId ?? undefined"
          :entity-types="graphEntityTypes"
          :only-chapter="graphOnlyChapter"
          :present-page-ids="presentPageIds"
          @select="onGraphSelect"
        />
      </aside>
      <div v-if="graphTab" class="fixed inset-0 z-30 bg-paper-surface p-3 xl:hidden">
        <Button variant="ghost" size="sm" class="mb-2" @click="graphTab = false">关闭图谱</Button>
        <div class="h-[calc(100vh-6rem)]">
          <InkError
            v-if="graphError"
            title="图谱加载失败"
            :description="graphError"
            @retry="loadGraph"
          />
          <WikiGraph
            v-else
            :data="graph"
            :center-id="selectedId ?? undefined"
            :entity-types="graphEntityTypes"
            :only-chapter="graphOnlyChapter"
            :present-page-ids="presentPageIds"
            @select="onGraphSelect"
          />
        </div>
      </div>
      <Dialog :open="timelineTab" title="事件时间图" width="lg" @update:open="timelineTab = $event">
        <div class="h-[70vh] w-full">
          <InkError
            v-if="worldEventsError"
            title="时间图加载失败"
            :description="worldEventsError"
            @retry="loadWorldEvents"
          />
          <EventTimeline v-else :events="worldEvents" @jump="(c) => canEdit && router.push(`/creator/${bookId}?chapter=${c}`)" />
        </div>
      </Dialog>
    </div>

    <Dialog :open="createOpen" title="新建设定页" width="md" content-class="max-h-[86vh] overflow-y-auto" @update:open="createOpen = $event">
      <div class="space-y-3">
        <label class="block">
          <span class="mb-1 block text-xs text-ink-secondary">类型</span>
          <Select v-model="createForm.entityType" :options="createTypes" />
        </label>
        <label class="block">
          <span class="mb-1 block text-xs text-ink-secondary">标题</span>
          <Input v-model="createForm.title" placeholder="青云山" />
        </label>
        <label class="block">
          <span class="mb-1 block text-xs text-ink-secondary">正典正文</span>
          <Textarea v-model="createForm.canonical" :rows="5" placeholder="这条设定的权威描述…" />
        </label>
        <label class="block">
          <span class="mb-1 block text-xs text-ink-secondary">别名（逗号分隔）</span>
          <Input v-model="createForm.aliases" placeholder="青云, 青云山脉" />
        </label>
      </div>
      <template #footer>
        <Button variant="ghost" @click="createOpen = false">取消</Button>
        <Button variant="default" :disabled="!createForm.title.trim()" @click="createPage">创建</Button>
      </template>
    </Dialog>

    <ConfirmDialog
      v-bind="deleteConfirm"
      @update:open="(v) => !v && settleDelete(false)"
      @confirm="removePage"
    >
      <p class="text-sm leading-relaxed text-ink-secondary">
        删除「{{ selectedPage?.title }}」会同时清理别名、依据锚点与图谱边，不可恢复。角色页请通过删除角色卡清理。
      </p>
    </ConfirmDialog>
  </div>
</template>
