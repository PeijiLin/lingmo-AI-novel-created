<script setup lang="ts">
/**
 * 排行榜（纸墨 2.0）：总榜按累计阅读、日/周榜按当日统计窗口求和，
 * 均可再按分类筛选；顶部与发现共用「发现 / 排行」分段。
 * 加载失败走 InkError，不再以空态冒充。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { RefreshCw } from 'lucide-vue-next'
import { Button, PageHeader, SegmentedControl, Skeleton } from '@/components/ui'
import InkEmpty from '@/components/base/InkEmpty.vue'
import InkError from '@/components/base/InkError.vue'
import { useToast } from '@/composables/useToast'
import { listCategories, listRanking, type RankingPeriod } from '@/api/books'
import type { BookCategoryVo, BookInfoVo } from '@/api/types'
import { clampRankLimit, formatVisitCount, sanitizeRanking } from '@/utils/ranking'

const router = useRouter()
const toast = useToast()

const rankList = ref<BookInfoVo[]>([])
const loading = ref(false)
const errorMessage = ref<string | null>(null)
const limit = ref<20 | 50 | 100>(20)
const period = ref<RankingPeriod>('TOTAL')
const categoryId = ref<number | null>(null)
const categoryOptions = ref<Array<{ id: number; label: string }>>([])

const VIEW_OPTIONS = [
  { label: '发现', value: 'discover' },
  { label: '排行', value: 'ranking' },
]
function onViewChange(value: string) {
  if (value === 'discover') void router.push('/discover')
}

const PERIOD_TABS: Array<{ value: RankingPeriod; label: string }> = [
  { value: 'TOTAL', label: '总榜' },
  { value: 'WEEK', label: '周榜' },
  { value: 'DAY', label: '日榜' },
]
const LIMIT_OPTIONS = [
  { value: '20', label: '20' },
  { value: '50', label: '50' },
  { value: '100', label: '100' },
]

const emptyText = computed(() =>
  period.value === 'DAY'
    ? '今日暂无阅读数据，读一本书就能上榜。'
    : period.value === 'WEEK'
      ? '近 7 天暂无阅读数据。'
      : '暂无上榜作品。',
)

async function load() {
  loading.value = true
  errorMessage.value = null
  try {
    rankList.value = sanitizeRanking(await listRanking(limit.value, period.value, categoryId.value ?? undefined))
  } catch (err) {
    errorMessage.value = err instanceof Error ? err.message : '请稍后重试'
    toast.error('榜单加载失败', err instanceof Error ? err.message : undefined)
  } finally {
    loading.value = false
  }
}

async function loadCategories() {
  try {
    const map = await listCategories()
    const options: Array<{ id: number; label: string }> = []
    for (const [direction, cats] of Object.entries(map ?? {})) {
      for (const cat of cats as BookCategoryVo[]) {
        if (cat.id != null) options.push({ id: cat.id, label: `${direction}·${cat.categoryName ?? ''}` })
      }
    }
    categoryOptions.value = options
  } catch {
    // 分类加载失败不阻塞榜单（下拉只剩「全部分类」）
  }
}

function open(book: BookInfoVo) {
  if (book.id) router.push(`/book/${book.id}`)
}

function setLimit(value: string) {
  const next = clampRankLimit(Number(value))
  if (next === limit.value) return
  limit.value = next
  load()
}

function setPeriod(value: string) {
  if (period.value === value) return
  period.value = value as RankingPeriod
  load()
}

function onCategoryChange(event: Event) {
  const raw = (event.target as HTMLSelectElement).value
  categoryId.value = raw === '' ? null : Number(raw)
  load()
}

onMounted(() => {
  void loadCategories()
  load()
})

const medals = ['text-cinnabar', 'text-ink-indigo', 'text-ink-tertiary']
function rankColor(i: number) {
  return i < 3 ? medals[i] : 'text-ink-secondary'
}
</script>

<template>
  <div>
    <PageHeader title="排行" description="按阅读量排名的热度榜。">
      <template #actions>
        <SegmentedControl
          :options="VIEW_OPTIONS"
          model-value="ranking"
          aria-label="发现与排行切换"
          size="sm"
          @update:model-value="onViewChange"
        />
        <Button variant="ghost" size="icon-sm" aria-label="刷新" title="刷新" :loading="loading" @click="load">
          <RefreshCw class="size-4" />
        </Button>
      </template>
    </PageHeader>

    <!-- 筛选条：周期 / 分类 / 条数 -->
    <div class="mt-5 flex flex-wrap items-center gap-2">
      <div aria-label="榜单周期">
        <SegmentedControl
          :options="PERIOD_TABS"
          :model-value="period"
          aria-label="榜单周期"
          size="sm"
          @update:model-value="setPeriod"
        />
      </div>
      <select
        aria-label="榜单分类"
        class="h-8 rounded-md border border-mist-line bg-paper-surface px-2 text-body-sm text-ink focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
        @change="onCategoryChange"
      >
        <option value="">全部分类</option>
        <option v-for="opt in categoryOptions" :key="opt.id" :value="opt.id">{{ opt.label }}</option>
      </select>
      <div aria-label="显示条数">
        <SegmentedControl
          :options="LIMIT_OPTIONS"
          :model-value="String(limit)"
          aria-label="显示条数"
          size="sm"
          @update:model-value="setLimit"
        />
      </div>
    </div>

    <section class="mt-6" aria-label="排行榜">
      <div v-if="loading" class="space-y-3">
        <Skeleton v-for="i in 8" :key="i" class="h-16 rounded-md" />
      </div>

      <InkError
        v-else-if="errorMessage"
        title="榜单加载失败"
        :description="errorMessage"
        @retry="load"
      />

      <InkEmpty v-else-if="rankList.length === 0" :text="emptyText" />

      <ol v-else class="divide-y divide-mist-line rounded-lg border border-mist-line bg-paper-surface shadow-card">
        <li v-for="(book, i) in rankList" :key="book.id">
          <button
            type="button"
            class="flex w-full items-center gap-4 px-4 py-3 text-left transition-colors duration-150 ease-[var(--ease-paper)] hover:bg-paper focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
            @click="open(book)"
          >
            <span
              class="w-6 shrink-0 text-center font-book text-lg font-bold"
              :class="rankColor(i)"
            >
              {{ i + 1 }}
            </span>
            <span class="min-w-0 flex-1">
              <span class="block truncate font-book text-body font-semibold text-ink">{{ book.bookName }}</span>
              <span class="block truncate text-caption text-ink-secondary">
                {{ book.authorName || '佚名' }}
                {{ book.workDirection?.trim() ? ` · ${book.workDirection.trim()}` : '' }}{{ book.categoryName ? ` · ${book.categoryName}` : '' }}
              </span>
            </span>
            <span class="shrink-0 text-right">
              <span class="block text-body-sm font-medium text-cinnabar tabular-nums">{{ formatVisitCount(book.periodVisits ?? book.visitCount) }}</span>
              <span class="block text-caption text-ink-tertiary">阅读</span>
            </span>
          </button>
        </li>
      </ol>
    </section>
  </div>
</template>
