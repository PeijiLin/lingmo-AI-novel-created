<script setup lang="ts">
/**
 * 创作工作台聚合页（规范 4.1：登录后第一落点）
 * 我的作品陈列 + 新建作品引导；无作品时首屏即引导新建。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { BookOpen, Feather, Plus, RefreshCw } from 'lucide-vue-next'
import { Button, Combobox, ConfirmDialog, Dialog, Input, PageHeader, SegmentedControl, Skeleton, Textarea } from '@/components/ui'
import BookScrollCard from '@/components/base/BookScrollCard.vue'
import BookEditDialog from '@/components/base/BookEditDialog.vue'
import WorkbenchHero from '@/components/workbench/WorkbenchHero.vue'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useToast } from '@/composables/useToast'
import { useAuth } from '@/composables/useAuth'
import { createBook, deleteBook as deleteBookApi, exportBook as exportBookApi, getWorkbenchSummary, listAuthorBooks, listCategories, updateBook } from '@/api/books'
import type { BookWorkbenchSummaryItem, WorkbenchSummaryVo } from '@/api/books'
import { downloadBlobFile } from '@/utils/download'
import { createBookPlan, isWholeBookUnavailable } from '@/api/wholeBook'
import { clearStoredPlanId, writeStoredPlanId } from '@/composables/useWholeBookStore'
import { toCategoryOptions, toCategorySelectOptions } from '@/utils/categoryOptions'
import { parseTagsInput } from '@/utils/tags'
import { isServiceUnavailable } from '@/utils/serviceStatus'
import { estimateWholeBookWords } from '@/utils/wholeBookWords'
import { clearWholeBookPrefill, writeWholeBookPrefill } from '@/utils/wholeBookPrefill'
import type { ComboboxOption } from '@/components/ui'
import type { BookCategoryVo, BookInfoVo } from '@/api/types'

const router = useRouter()
const toast = useToast()
const { store } = useAuth()

const books = ref<BookInfoVo[]>([])
const workbenchSummary = ref<WorkbenchSummaryVo | null>(null)
const summaryMap = computed<Record<number, BookWorkbenchSummaryItem>>(() => {
  const map: Record<number, BookWorkbenchSummaryItem> = {}
  for (const item of workbenchSummary.value?.items ?? []) {
    map[item.bookId] = item
  }
  return map
})
const heroBook = computed<BookInfoVo | null>(() => {
  if (books.value.length === 0) return null
  const lastEditedBookId = workbenchSummary.value?.lastEditedBookId
  if (lastEditedBookId != null) {
    const matched = books.value.find((book) => book.id === lastEditedBookId)
    if (matched) return matched
  }
  return books.value[0] ?? null
})
const loading = ref(false)
const loadError = ref<string | null>(null)
const creating = ref(false)
const directionOptions = ref<ComboboxOption[]>([])
/** B3 分类分组（方向 → 分类列表），建书/编辑的分类下拉同源 */
const categoryGroups = ref<Record<string, BookCategoryVo[]>>({})
/** 编辑弹窗的分类选项：全部分类摊平（方向前缀标注） */
const editCategoryOptions = computed(() => toCategorySelectOptions(categoryGroups.value))

/* ---------------- 服务连接态（后端未就绪/代理 500 时退避重试） ---------------- */

const serviceUnavailable = ref(false)
const serviceRetryExhausted = ref(false)
const retryAttempt = ref(0)
const RETRY_DELAYS = [1000, 2000, 4000]
let retryTimer: ReturnType<typeof setTimeout> | null = null

function clearRetry() {
  if (retryTimer !== null) {
    clearTimeout(retryTimer)
    retryTimer = null
  }
}

function scheduleRetry() {
  if (retryAttempt.value >= RETRY_DELAYS.length) {
    // 退避耗尽：不再假装「正在自动重试」，给出终态与手动入口
    serviceRetryExhausted.value = true
    return
  }
  retryTimer = setTimeout(() => {
    retryTimer = null
    void loadBooks()
  }, RETRY_DELAYS[retryAttempt.value])
  retryAttempt.value += 1
}

/** 手动重试：重置退避预算，重新进入连接态 */
function retryNow() {
  retryAttempt.value = 0
  serviceRetryExhausted.value = false
  void loadBooks()
}

onBeforeUnmount(clearRetry)

/* ---------------- 新建作品 ---------------- */

const createOpen = ref(false)
/** 统一新建弹窗模式：自己写（普通建书）/ AI 整书（建书并生成章节卡规划） */
const createMode = ref<'self' | 'ai'>('self')
const CREATE_MODE_OPTIONS = [
  { label: '自己写', value: 'self' },
  { label: 'AI 整书', value: 'ai' },
]

function syncFormBetweenModes(target: 'self' | 'ai') {
  if (target === 'ai') {
    wholeForm.bookName = createForm.bookName
    wholeForm.bookDesc = createForm.bookDesc
    wholeForm.workDirection = createForm.workDirection
  } else {
    createForm.bookName = wholeForm.bookName
    createForm.bookDesc = wholeForm.bookDesc
    createForm.workDirection = wholeForm.workDirection
  }
}

function setCreateMode(mode: string) {
  const next = mode === 'ai' ? 'ai' : 'self'
  if (next === createMode.value) return
  syncFormBetweenModes(next)
  createMode.value = next
}

/** 新建作品入口：默认自己写；整书入口走 AI 整书分支 */
function openCreate(mode: 'self' | 'ai' = 'self') {
  if (mode === 'ai') {
    openWholeCreate()
    return
  }
  createMode.value = 'self'
  createOpen.value = true
}

const createDialogOpen = computed({
  get: () => createOpen.value || wholeCreateOpen.value,
  set: (value: boolean) => {
    createOpen.value = value
    wholeCreateOpen.value = value
  },
})

const createForm = reactive({
  bookName: '',
  bookDesc: '',
  workDirection: '',
  /** B3 分类 id 字符串（'' = 不分类） */
  categoryId: '',
  /** B5 标签文本（逗号分隔，提交时解析为数组） */
  tagsText: '',
  // M12：创建后直接进入整书规划（意图表单在创作台整书面板中填写）
  planAfterCreate: false,
})

/** 建书分类选项：随方向联动——方向命中分组时只列该方向分类 */
const createCategoryOptions = computed(() =>
  toCategorySelectOptions(categoryGroups.value, createForm.workDirection.trim() || undefined),
)

watch(
  () => createForm.workDirection,
  () => {
    if (createForm.categoryId && !createCategoryOptions.value.some((o) => o.value === createForm.categoryId)) {
      createForm.categoryId = ''
    }
  },
)

async function loadCategories() {
  try {
    const groups = await listCategories()
    categoryGroups.value = groups ?? {}
    directionOptions.value = toCategoryOptions(groups)
  } catch (err) {
    categoryGroups.value = {}
    directionOptions.value = []
    if (!isServiceUnavailable(err)) {
      toast.warning('分类列表加载失败，可手动输入方向', err instanceof Error ? err.message : undefined)
    }
  }
}

async function fetchWorkbenchSummarySafe(): Promise<WorkbenchSummaryVo | null> {
  try {
    return await getWorkbenchSummary()
  } catch {
    // 摘要接口失败不影响作品列表展示与基础创作入口
    return null
  }
}

async function loadBooks() {
  if (!store.userId) return
  clearRetry()
  loading.value = true
  loadError.value = null
  try {
    const [list, summary] = await Promise.all([
      listAuthorBooks(store.userId),
      fetchWorkbenchSummarySafe(),
    ])
    await loadCategories()
    books.value = list ?? []
    workbenchSummary.value = summary
    serviceUnavailable.value = false
    serviceRetryExhausted.value = false
    retryAttempt.value = 0
  } catch (err) {
    books.value = []
    workbenchSummary.value = null
    if (isServiceUnavailable(err)) {
      // 后端还没起来/代理 500：不弹技术黑话，给连接态并自动退避重试
      serviceUnavailable.value = true
      scheduleRetry()
    } else {
      serviceUnavailable.value = false
      loadError.value = err instanceof Error ? err.message : '请稍后重试'
      toast.error('作品列表加载失败', err instanceof Error ? err.message : undefined)
    }
  } finally {
    loading.value = false
  }
}

onMounted(() => {
  void loadBooks()
})

async function handleCreate() {
  const name = createForm.bookName.trim()
  if (!name) {
    toast.warning('请填写书名')
    return
  }
  creating.value = true
  try {
    // 后端 POST /book/create 已就绪：authorId 缺省时后端从登录态自动解析/创建作者档案
    const book = await createBook({
      bookName: name,
      bookDesc: createForm.bookDesc.trim(),
      workDirection: createForm.workDirection.trim() || null,
      categoryId: createForm.categoryId ? Number(createForm.categoryId) : null,
      tags: parseTagsInput(createForm.tagsText),
    })
    toast.success('作品已创建，进入创作台')
    createOpen.value = false
    wholeCreateOpen.value = false
    createForm.bookName = ''
    createForm.bookDesc = ''
    createForm.workDirection = ''
    createForm.categoryId = ''
    createForm.tagsText = ''
    createForm.planAfterCreate = false
    if (book?.id) {
      router.push(`/creator/${book.id}`)
    } else {
      await loadBooks()
    }
  } catch (err) {
    toast.error('创建作品失败', err instanceof Error ? err.message : undefined)
  } finally {
    creating.value = false
  }
}

/** 成本账本与规则豁免（质量治理页）：此前无站内入口，只能直输 URL。 */
function openGovernance(book: BookInfoVo) {
  if (!book.id) return
  router.push(`/governance/${book.id}`)
}

/* ---------------- 编辑作品（A2） ---------------- */

const editTarget = ref<BookInfoVo | null>(null)
const editSaving = ref(false)
function openEdit(book: BookInfoVo) {
  editTarget.value = book
}

async function handleEditSave(payload: {
  bookId: number
  bookName: string
  bookDesc: string
  workDirection: string | null
  bookStatus: number
  categoryId: number
  tags: string[]
}) {
  editSaving.value = true
  try {
    const updated = await updateBook(payload)
    // 就地替换列表项：不整页重拉，保留滚动位置与其它卡状态
    const idx = books.value.findIndex((b) => b.id === payload.bookId)
    if (idx !== -1 && updated) {
      books.value.splice(idx, 1, { ...books.value[idx], ...updated })
    } else {
      await loadBooks()
    }
    editTarget.value = null
    toast.success('作品信息已更新')
  } catch (err) {
    toast.error('更新失败', err instanceof Error ? err.message : undefined)
  } finally {
    editSaving.value = false
  }
}

/* ---------------- 全书导出（B4/T13：四选项统一，发布/草稿 × TXT/MD） ---------------- */

const exportingId = ref<number | null>(null)
const exportTarget = ref<BookInfoVo | null>(null)
const exportOpen = ref(false)

function handleExport(book: BookInfoVo) {
  if (!book.id) return
  exportTarget.value = book
  exportOpen.value = true
}

async function confirmExport(format: 'txt' | 'md', source: 'published' | 'draft') {
  const book = exportTarget.value
  if (!book?.id || exportingId.value != null) return
  exportingId.value = book.id
  try {
    const blob = await exportBookApi(book.id, format, source)
    downloadBlobFile(blob, `${book.bookName}-${source === 'draft' ? '草稿版' : '发布版'}.${format}`)
    toast.success(`全书已导出（${source === 'draft' ? '草稿版' : '发布版'}）`)
    exportOpen.value = false
  } catch (err) {
    toast.error('导出失败', err instanceof Error ? err.message : undefined)
  } finally {
    exportingId.value = null
  }
}

/** 封面上传成功（B1）：就地更新列表项 picUrl，不整页重拉；弹窗不关闭，方便连续确认效果 */
function handleCoverUploaded(payload: { bookId: number; picUrl: string }) {
  const idx = books.value.findIndex((b) => b.id === payload.bookId)
  if (idx !== -1) {
    books.value.splice(idx, 1, { ...books.value[idx], picUrl: payload.picUrl })
  }
  if (editTarget.value?.id === payload.bookId) {
    editTarget.value = { ...editTarget.value, picUrl: payload.picUrl }
  }
  toast.success('封面已更新')
}

/* ---------------- 删除作品（A3：软删除，二次确认） ---------------- */

const deleteTarget = ref<BookInfoVo | null>(null)
const deleting = ref(false)

function openDelete(book: BookInfoVo) {
  deleteTarget.value = book
}

async function confirmDelete() {
  const target = deleteTarget.value
  if (!target?.id || deleting.value) return
  deleting.value = true
  try {
    await deleteBookApi(target.id)
    // 就地移除，不整页重拉
    const idx = books.value.findIndex((b) => b.id === target.id)
    if (idx !== -1) books.value.splice(idx, 1)
    if (workbenchSummary.value) {
      workbenchSummary.value = {
        lastEditedBookId:
          workbenchSummary.value.lastEditedBookId === target.id
            ? null
            : workbenchSummary.value.lastEditedBookId,
        items: workbenchSummary.value.items.filter((item) => item.bookId !== target.id),
      }
    }
    // 清理整书规划恢复键，避免残留指向已删书的入口
    clearStoredPlanId(target.id)
    deleteTarget.value = null
    toast.success('作品已删除', '仅从你的工作台与展示侧隐藏，数据不再对外可见')
  } catch (err) {
    toast.error('删除失败', err instanceof Error ? err.message : undefined)
  } finally {
    deleting.value = false
  }
}

/* ---------------- AI 整书创作（一站式：建书 + 发起规划 → 整书工作室） ---------------- */

const wholeCreateOpen = ref(false)
const wholeCreating = ref(false)

/** Input 为文本控件：数字字段按字符串收集，提交时转换 */
const wholeForm = reactive({
  bookName: '',
  bookDesc: '',
  workDirection: '',
  chapterCount: '12',
  targetTotalWords: '30000',
  targetChapterWords: '2500',
  pov: '',
  style: '',
})

/** T18 字数联动：预估 = 章数×每章字数 */
const wholeWordEstimate = computed(() => estimateWholeBookWords(
  wholeForm.chapterCount,
  wholeForm.targetChapterWords,
  wholeForm.targetTotalWords,
))

function alignWholeTotalWords() {
  if (wholeWordEstimate.value) wholeForm.targetTotalWords = wholeWordEstimate.value.alignedTotal
}

function openWholeCreate() {
  // 若普通表单已填内容，带入整书规划（书名 / 简介 / 方向）
  syncFormBetweenModes('ai')
  createMode.value = 'ai'
  wholeCreateOpen.value = true
  createOpen.value = true
}

function closeWholeCreate() {
  wholeCreateOpen.value = false
  createOpen.value = false
  wholeForm.bookName = ''
  wholeForm.bookDesc = ''
  wholeForm.workDirection = ''
  wholeForm.pov = ''
  wholeForm.style = ''
  wholeForm.chapterCount = '12'
  wholeForm.targetTotalWords = '30000'
  wholeForm.targetChapterWords = '2500'
}

async function handleWholeCreate() {
  const name = wholeForm.bookName.trim()
  const desc = wholeForm.bookDesc.trim()
  if (!name) {
    toast.warning('请填写书名')
    return
  }
  if (!desc) {
    toast.warning('请填写故事简介', 'AI 依据简介生成整书章节规划')
    return
  }
  const chapterCount = Number(wholeForm.chapterCount)
  const targetTotalWords = Number(wholeForm.targetTotalWords)
  if (!Number.isInteger(chapterCount) || chapterCount <= 0 || !Number.isInteger(targetTotalWords) || targetTotalWords <= 0) {
    toast.warning('章数与总字数须为正整数')
    return
  }
  const chapterWords = Number(wholeForm.targetChapterWords)

  wholeCreating.value = true
  try {
    const book = await createBook({
      bookName: name,
      bookDesc: desc,
      workDirection: wholeForm.workDirection.trim() || null,
    })
    if (!book?.id) {
      toast.error('作品创建失败', '后端未返回作品 ID')
      return
    }

    // 发起整书规划：成功后把 planId 写入面板恢复键，整书工作室进入即自动轮询 GENERATING
    // 同时暂存意图：规划发起失败时，整书工作室的意图表单以带入值预填（§6.4 不重填）
    writeWholeBookPrefill(book.id, {
      synopsis: desc,
      chapterCount: String(chapterCount),
      targetTotalWords: String(targetTotalWords),
      targetChapterWords: Number.isFinite(chapterWords) && chapterWords > 0 ? String(chapterWords) : '',
      pov: wholeForm.pov.trim(),
      style: wholeForm.style.trim(),
    })
    try {
      const plan = await createBookPlan(book.id, {
        intent: {
          synopsis: desc,
          targetTotalWords,
          chapterCount,
          targetChapterWords: Number.isFinite(chapterWords) && chapterWords > 0 ? chapterWords : null,
          pov: wholeForm.pov.trim() || null,
          style: wholeForm.style.trim() || null,
          mainCharacters: null,
          lockedConstraints: null,
          volumeChapterCounts: null,
        },
      })
      writeStoredPlanId(book.id, plan.id)
      clearWholeBookPrefill(book.id)
      closeWholeCreate()
      toast.success('作品已创建，AI 开始生成整书规划', '进入整书工作室查看进度')
      await router.push(`/creation/${book.id}`)
    } catch (err) {
      // 建书已成功，规划失败不丢作品：降级进普通创作台，并说明原因
      if (isWholeBookUnavailable(err)) {
        closeWholeCreate()
        toast.warning('作品已创建，但整书创作能力未开放', '请联系管理员开启 novel.book-creation.enabled 后重试')
      } else {
        toast.warning('作品已创建，但整书规划发起失败', err instanceof Error ? err.message : undefined)
      }
      await router.push(`/creator/${book.id}`)
    }
  } catch (err) {
    toast.error('创建作品失败', err instanceof Error ? err.message : undefined)
  } finally {
    wholeCreating.value = false
  }
}
</script>

<template>
  <div>
    <PageHeader title="创作工作台" description="从一支笔、一叠稿纸开始——你的下一部作品。">
      <template #actions>
        <Button variant="ghost" size="icon-sm" aria-label="刷新" title="刷新" :loading="loading" @click="loadBooks">
          <RefreshCw class="size-4" />
        </Button>
        <Button
          v-if="loading || !!loadError || serviceUnavailable || books.length > 0"
          variant="default"
          size="sm"
          @click="openCreate()"
        >
          <Plus class="size-3.5" />
          新建作品
        </Button>
      </template>
    </PageHeader>

    <div
      v-if="serviceUnavailable"
      data-service-unavailable
      class="mt-4 flex items-center gap-2 rounded-md border border-cinnabar-line bg-cinnabar-wash px-3 py-2 text-xs text-ink-secondary"
    >
      <RefreshCw :class="['size-3.5 text-cinnabar', serviceRetryExhausted ? '' : 'animate-spin']" />
      <span v-if="serviceRetryExhausted">仍无法连接服务，请确认后端已启动后再试。</span>
      <span v-else>服务连接中，请稍候…正在自动重试。</span>
      <Button variant="ghost" size="sm" class="ml-auto" @click="retryNow">立即重试</Button>
    </div>

    <!-- 有作品时展示双栏创作焦点卡；无作品/加载失败时保留原整书说明卡 -->
    <WorkbenchHero
      v-if="!loadError && books.length > 0 && heroBook"
      class="mt-4"
      :book="heroBook"
      :summary="heroBook.id != null ? summaryMap[heroBook.id] ?? null : null"
      @open-whole-create="openWholeCreate"
    />
    <section v-else class="mt-4" aria-label="AI 整书创作">
      <div class="flex flex-col items-start gap-3 rounded-lg border border-mist-line bg-paper-surface px-5 py-4 shadow-card sm:flex-row sm:items-center">
        <span class="flex size-10 shrink-0 items-center justify-center rounded-md bg-ink-indigo/10 text-ink-indigo" data-whole-book-entry-icon>
          <BookOpen class="size-5" />
        </span>
        <div class="min-w-0 flex-1">
          <p class="font-book text-body font-semibold text-ink" data-whole-book-entry-title>AI 整书创作</p>
          <p class="mt-0.5 text-caption leading-relaxed text-ink-secondary" data-whole-book-entry-desc>
            填书名与简介，AI 生成章节规划并连续写完整本书；默认 12 章中篇，可全程介入审阅。
          </p>
        </div>
        <button
          type="button"
          data-whole-book-entry
          class="shrink-0 rounded-sm text-body-sm font-medium text-ink-indigo underline-offset-4 transition-colors hover:text-ink hover:underline focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          @click="openWholeCreate"
        >
          用 AI 规划整书
        </button>
      </div>
    </section>

    <!-- 作品陈列 -->
    <section class="mt-6" aria-label="我的作品">
      <div v-if="loading" class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4">
        <div v-for="i in 4" :key="i" class="space-y-2">
          <Skeleton class="aspect-[4/5] w-full rounded-lg" />
          <Skeleton class="h-4 w-3/4" />
        </div>
      </div>

      <InkError
        v-else-if="loadError"
        title="作品列表加载失败"
        :description="loadError"
        @retry="loadBooks"
      />

      <div v-else-if="books.length > 0" class="grid grid-cols-2 gap-4 sm:grid-cols-3 lg:grid-cols-4">
        <BookScrollCard
          v-for="(book, index) in books"
          :key="book.id"
          :book="book"
          :workbench-summary="book.id != null ? summaryMap[book.id] ?? null : null"
          editable
          deletable
          exportable
          governable
          :link-to="`/creator/${book.id}`"
          :style="{ '--stagger-index': Math.min(index, 8) }"
          class="motion-stagger"
          @edit="openEdit"
          @delete="openDelete"
          @export="handleExport"
          @govern="openGovernance"
        />
      </div>

      <!-- 空态：首屏即创作 -->
      <InkEmpty
        v-else
        title="还没有作品"
        description="立起第一叠稿纸：创建作品后即可用四档流水线与朱批旁注协作成书。"
      >
        <template #action>
          <Button variant="default" @click="openCreate()">
            <Feather class="size-4" />
            新建作品
          </Button>
        </template>
      </InkEmpty>
    </section>

    <!-- 统一新建作品对话框：自己写（普通建书）/ AI 整书（建书 + 发起章节卡规划） -->
    <Dialog
      v-model:open="createDialogOpen"
      :title="createMode === 'ai' ? 'AI 整书创作' : '新建作品'"
      :description="createMode === 'ai'
        ? '一个书名、一段简介：AI 先生成章节卡规划，确认后连续写完整本书。'
        : '一部作品的开始：一个书名，与一段想说的话。'"
      width="md"
    >
      <SegmentedControl
        :model-value="createMode"
        :options="CREATE_MODE_OPTIONS"
        aria-label="创作方式"
        data-create-mode
        class="mb-4"
        @update:model-value="setCreateMode"
      />

      <!-- 自己写 -->
      <form v-if="createMode === 'self'" class="space-y-4" @submit.prevent="handleCreate">
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">书名</span>
          <Input v-model="createForm.bookName" placeholder="例：悬浮之城" maxlength="30" data-create-name />
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">作品方向</span>
          <Combobox
            v-model="createForm.workDirection"
            :options="directionOptions"
            placeholder="选择或输入自定义方向（可留空）"
            maxlength="20"
          />
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">作品分类</span>
          <select
            v-model="createForm.categoryId"
            data-create-category
            class="h-9 w-full rounded-md border border-mist-line bg-paper-surface px-3 text-sm text-ink focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
          >
            <option value="">不分类（之后可在编辑作品中补选）</option>
            <option v-for="opt in createCategoryOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
          </select>
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">作品标签</span>
          <Input
            v-model="createForm.tagsText"
            placeholder="多个标签以逗号分隔，如 悬疑，都市（最多 10 个，可留空）"
            maxlength="210"
            data-create-tags
          />
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">一句话简介</span>
          <Textarea v-model="createForm.bookDesc" :rows="3" placeholder="这本书讲什么？（可留空，之后在知识库完善世界观）" maxlength="200" />
        </label>
        <p class="text-caption leading-4 text-ink-tertiary">
          创建后进入创作台：左侧章节树、中央稿纸、右侧四档 AI 流水线（FAST / STANDARD / REFINED / PRECISE）。
        </p>
      </form>

      <!-- AI 整书：一站式建书 + 发起规划 -->
      <form v-else class="space-y-4" @submit.prevent="handleWholeCreate">
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">书名</span>
          <Input v-model="wholeForm.bookName" placeholder="例：悬浮之城" maxlength="30" data-whole-book-name />
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">作品方向</span>
          <Combobox
            v-model="wholeForm.workDirection"
            :options="directionOptions"
            placeholder="选择或输入自定义方向（可留空）"
            maxlength="20"
            data-whole-book-direction
          />
        </label>
        <label class="block">
          <span class="mb-1.5 block text-xs font-medium text-ink">故事简介（必填）</span>
          <Textarea
            v-model="wholeForm.bookDesc"
            :rows="4"
            placeholder="例：江南小城的旧邮差临退休前，收到一封二十年前寄不出去的信，为了完成最后的投递，他重访了信里提到的每一个人……"
            data-whole-book-synopsis
          />
          <span class="mt-1 block text-caption text-ink-tertiary">AI 依据这段简介生成整书规划，写得越具体，规划越贴合。</span>
        </label>
        <div class="grid grid-cols-3 gap-3">
          <label class="block">
            <span class="mb-1.5 block text-xs font-medium text-ink">章数</span>
            <Input v-model="wholeForm.chapterCount" inputmode="numeric" placeholder="12" data-whole-book-chapters />
          </label>
          <label class="block">
            <span class="mb-1.5 block text-xs font-medium text-ink">总字数</span>
            <Input v-model="wholeForm.targetTotalWords" inputmode="numeric" placeholder="30000" data-whole-book-total-words />
          </label>
          <label class="block">
            <span class="mb-1.5 block text-xs font-medium text-ink">每章字数</span>
            <Input v-model="wholeForm.targetChapterWords" inputmode="numeric" placeholder="2500" data-whole-book-chapter-words />
          </label>
        </div>
        <p v-if="wholeWordEstimate" class="text-caption leading-4" :class="wholeWordEstimate.mismatch ? 'text-cinnabar' : 'text-ink-tertiary'" data-whole-word-estimate>
          预计约 {{ wholeWordEstimate.estimate.toLocaleString() }} 字
          <template v-if="wholeWordEstimate.mismatch">
            ，与总字数目标不一致
            <button
              type="button"
              class="ml-1 underline underline-offset-2 transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
              data-whole-align-words
              @click="alignWholeTotalWords"
            >按预估对齐总字数</button>
          </template>
        </p>
        <div class="grid grid-cols-2 gap-3">
          <label class="block">
            <span class="mb-1.5 block text-xs font-medium text-ink">叙事视角（可空）</span>
            <Input v-model="wholeForm.pov" placeholder="第三人称" data-whole-book-pov />
          </label>
          <label class="block">
            <span class="mb-1.5 block text-xs font-medium text-ink">文风（可空）</span>
            <Input v-model="wholeForm.style" placeholder="简洁、克制" data-whole-book-style />
          </label>
        </div>
        <p class="text-caption leading-4 text-ink-tertiary">
          创建后进入整书工作室：先确认章节卡规划，再启动整书任务（默认先试写第一章，经你确认后连续生成）。
        </p>
      </form>
      <template #footer>
        <Button variant="ghost" @click="createDialogOpen = false">取消</Button>
        <Button
          v-if="createMode === 'ai'"
          variant="default"
          :loading="wholeCreating"
          data-whole-book-submit
          @click="handleWholeCreate"
        >
          创建并生成整书规划
        </Button>
        <Button v-else variant="default" :loading="creating" data-create-submit @click="handleCreate">
          立卷开笔
        </Button>
      </template>
    </Dialog>

    <!-- 编辑作品信息（A2） -->
    <BookEditDialog
      :open="!!editTarget"
      :book="editTarget"
      :saving="editSaving"
      :direction-options="directionOptions"
      :category-options="editCategoryOptions"
      @update:open="(v) => !v && (editTarget = null)"
      @save="handleEditSave"
      @cover-uploaded="handleCoverUploaded"
    />

    <!-- 导出全书（T13）：格式 × 版本四选项，与详情页导出入口口径一致 -->
    <Dialog
      v-model:open="exportOpen"
      title="导出全书"
      description="发布版仅含已发布章节；草稿版含全部章节草稿。TXT 适合纯文本阅读，MD 保留章节标题标记。"
      width="sm"
    >
      <div class="grid grid-cols-2 gap-2">
        <Button variant="outline" :disabled="exportingId != null" data-export-option="txt-published" @click="confirmExport('txt', 'published')">
          发布版 TXT
        </Button>
        <Button variant="outline" :disabled="exportingId != null" data-export-option="md-published" @click="confirmExport('md', 'published')">
          发布版 MD
        </Button>
        <Button variant="outline" :disabled="exportingId != null" data-export-option="txt-draft" @click="confirmExport('txt', 'draft')">
          草稿版 TXT
        </Button>
        <Button variant="outline" :disabled="exportingId != null" data-export-option="md-draft" @click="confirmExport('md', 'draft')">
          草稿版 MD
        </Button>
      </div>
      <template #footer>
        <Button variant="ghost" @click="exportOpen = false">取消</Button>
      </template>
    </Dialog>

    <!-- 删除作品确认（A3）：软删除，二次确认 -->
    <ConfirmDialog
      :open="!!deleteTarget"
      title="删除作品"
      danger
      confirm-text="确认删除"
      :loading="deleting"
      @update:open="(v) => !v && (deleteTarget = null)"
      @confirm="confirmDelete"
    >
      <p class="text-sm leading-6 text-ink-secondary">
        确定删除<strong class="text-ink">《{{ deleteTarget?.bookName }}》</strong>吗？
      </p>
      <p class="mt-2 rounded-md border border-cinnabar/30 bg-cinnabar/8 px-3 py-2 text-xs leading-5 text-ink">
        删除后：不再出现在你的工作台、发现页与榜单，读者无法再访问该作品页。
        章节草稿与创作数据保留在库（软删除），如需恢复请联系管理员。
      </p>
    </ConfirmDialog>
  </div>
</template>
