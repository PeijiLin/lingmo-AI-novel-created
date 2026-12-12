<script setup lang="ts">
/**
 * 排行榜（规范 4.2 + T9 分榜）：总榜按累计阅读、日/周榜按当日统计窗口求和，
 * 均可再按分类筛选；服务端 GET /book/ranking 支持 period/categoryId。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { RefreshCw } from 'lucide-vue-next'
import AppShell from '@/layouts/AppShell.vue'
import { Button, Skeleton } from '@/components/ui'
import { useToast } from '@/composables/useToast'
import { listCategories, listRanking, type RankingPeriod } from '@/api/books'
import type { BookCategoryVo, BookInfoVo } from '@/api/types'
import { clampRankLimit, formatVisitCount, sanitizeRanking } from '@/utils/ranking'
import { cn } from '@/utils/cn'

const router = useRouter()
const toast = useToast()

const rankList = ref<BookInfoVo[]>([])
const loading = ref(false)
const limit = ref<20 | 50 | 100>(20)
const period = ref<RankingPeriod>('TOTAL')
const categoryId = ref<number | null>(null)
const categoryOptions = ref<Array<{ id: number; label: string }>>([])

const PERIOD_TABS: Array<{ value: RankingPeriod; label: string }> = [
  { value: 'TOTAL', label: '总榜' },
  { value: 'WEEK', label: '周榜' },
  { value: 'DAY', label: '日榜' },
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
  try {
    rankList.value = sanitizeRanking(await listRanking(limit.value, period.value, categoryId.value ?? undefined))
  } catch (err) {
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

function setLimit(value: number) {
  const next = clampRankLimit(value)
  if (next === limit.value) return
  limit.value = next
  load()
}

function setPeriod(value: RankingPeriod) {
  if (period.value === value) return
  period.value = value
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

const medals = ['text-cinnabar', 'text-ink-indigo', 'text-mist']
function rankColor(i: number) {
  return i < 3 ? medals[i] : 'text-ink-secondary'
}
</script>

<template>
  <AppShell>
    <div class="flex items-center justify-between gap-3">
      <div>
        <h1 class="font-book text-xl font-semibold text-ink">排行</h1>
        <p class="mt-1 text-xs text-ink-secondary">按阅读量排名的热度榜。</p>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <div class="flex rounded-md border border-mist-line bg-paper-surface p-0.5" aria-label="榜单周期">
          <button
            v-for="tab in PERIOD_TABS"
            :key="tab.value"
            type="button"
            :aria-pressed="period === tab.value"
            :class="cn(
              'rounded-sm px-2.5 py-1 text-[11px] transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
              period === tab.value ? 'bg-ink-indigo text-paper-surface' : 'text-ink-secondary hover:text-ink',
            )"
            @click="setPeriod(tab.value)"
          >
            {{ tab.label }}
          </button>
        </div>
        <select
          aria-label="榜单分类"
          class="h-8 rounded-md border border-mist-line bg-paper-surface px-2 text-xs text-ink focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
          @change="onCategoryChange"
        >
          <option value="">全部分类</option>
          <option v-for="opt in categoryOptions" :key="opt.id" :value="opt.id">{{ opt.label }}</option>
        </select>
        <div class="flex rounded-md border border-mist-line bg-paper-surface p-0.5" aria-label="显示条数">
          <button
            v-for="n in [20, 50, 100]"
            :key="n"
            type="button"
            :aria-pressed="limit === n"
            :class="cn(
              'rounded-sm px-2 py-1 text-[11px] transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
              limit === n ? 'bg-ink-indigo text-paper-surface' : 'text-ink-secondary hover:text-ink',
            )"
            @click="setLimit(n)"
          >
            {{ n }}
          </button>
        </div>
        <Button variant="ghost" size="sm" :loading="loading" @click="load">
          <RefreshCw class="size-3.5" />
          刷新
        </Button>
      </div>
    </div>

    <section class="mt-6" aria-label="排行榜">
      <div v-if="loading" class="space-y-3">
        <Skeleton v-for="i in 8" :key="i" class="h-16 rounded-md" />
      </div>
      <p v-else-if="rankList.length === 0" class="py-16 text-center text-sm text-ink-secondary">
        {{ emptyText }}
      </p>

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
              <span class="block truncate font-book text-sm font-semibold text-ink">{{ book.bookName }}</span>
              <span class="block truncate text-[11px] text-ink-secondary">
                {{ book.authorName || '佚名' }}
                {{ book.workDirection?.trim() ? ` · ${book.workDirection.trim()}` : '' }}{{ book.categoryName ? ` · ${book.categoryName}` : '' }}
              </span>
            </span>
            <span class="shrink-0 text-right">
              <span class="block text-xs font-medium text-cinnabar tabular-nums">{{ formatVisitCount(book.periodVisits ?? book.visitCount) }}</span>
              <span class="block text-[10px] text-mist">阅读</span>
            </span>
          </button>
        </li>
      </ol>
    </section>
  </AppShell>
</template>