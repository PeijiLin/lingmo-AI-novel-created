<script setup lang="ts">
/**
 * 书卷卡片（纸墨 2.0）：4/5 统一封面（BookCover 坏图回退纸面书名封）+ 2 行书名 + 1 行元信息。
 * T16：主体改为 RouterLink（可复制链接/新标签打开），更多操作收拢为单一 ⋯ 菜单并与链接同级（不再 button 套 button）。
 */
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { BookOpen, BookText, Download, MoreHorizontal, Pencil, PenLine, ShieldCheck, Trash2, X } from 'lucide-vue-next'
import BookCover from '@/components/base/BookCover.vue'
import { DropdownItem, DropdownMenu, Separator } from '@/components/ui'
import { cn } from '@/utils/cn'
import type { BookWorkbenchSummaryItem } from '@/api/books'
import type { BookInfoVo } from '@/api/types'

const props = withDefaults(
  defineProps<{
    book: BookInfoVo
    /** 可点击（跳详情/创作台）；Vue 布尔转型缺省为 false，故显式默认 true */
    interactive?: boolean
    /** 主体链接目标（T16）：传入时封面与信息区均为 RouterLink；缺省走旧 @open 回调 */
    linkTo?: string
    /** 本地读完标记：书封盖印并露出书签丝带 */
    finished?: boolean
    /** 展示「编辑作品」菜单项（仅作者自己的列表页使用） */
    editable?: boolean
    /** 展示「删除作品」菜单项（仅作者工作台；删除动作由父级弹窗确认） */
    deletable?: boolean
    /** 展示「移出书架」菜单项（仅书架页；移出动作由父级处理） */
    removable?: boolean
    /** 展示「导出全书」菜单项（仅作者工作台；点击后由父级弹出格式选择） */
    exportable?: boolean
    /** 展示「成本与治理」菜单项（仅作者工作台；跳转质量治理页） */
    governable?: boolean
    /** 可选工作台摘要：传入时在卡片底部展示草稿统计、整书状态徽标与直达链接 */
    workbenchSummary?: BookWorkbenchSummaryItem | null
  }>(),
  {
    interactive: true,
    finished: false,
    editable: false,
    deletable: false,
    removable: false,
    exportable: false,
    governable: false,
    workbenchSummary: null,
  },
)

const emit = defineEmits<{
  open: [book: BookInfoVo]
  edit: [book: BookInfoVo]
  delete: [book: BookInfoVo]
  remove: [book: BookInfoVo]
  export: [book: BookInfoVo]
  govern: [book: BookInfoVo]
}>()

/** 主体元素：linkTo 优先 RouterLink；interactive=false 时纯展示 div；其余沿用旧 button+@open */
const bodyComponent = computed(() => {
  if (props.linkTo) return RouterLink
  return props.interactive === false ? 'div' : 'button'
})

const hasNormalActions = computed(() => props.editable || props.exportable || props.governable)
const hasDestructiveActions = computed(() => props.deletable || props.removable)
const hasAnyAction = computed(() => hasNormalActions.value || hasDestructiveActions.value)

function onBodyClick() {
  if (!props.linkTo && props.interactive !== false) emit('open', props.book)
}

const metaLine = computed(() => {
  const parts: string[] = [props.book.authorName || '佚名']
  if (props.book.workDirection?.trim()) parts.push(props.book.workDirection.trim())
  if (props.book.categoryName) parts.push(props.book.categoryName)
  if (props.book.wordCount) parts.push(`${props.book.wordCount} 字`)
  if (props.book.bookStatus === 1) parts.push('已完结')
  return parts.join(' · ')
})

const quickWriteLink = computed(() => {
  const chapterId = props.workbenchSummary?.latestChapter?.chapterId
  return chapterId ? `/creator/${props.book.id}?chapter=${chapterId}` : `/creator/${props.book.id}`
})

/** 整书运行语义徽标：所有状态均以「符号 + 中文文本」双编码表达，禁止仅靠颜色传义 */
const runPill = computed(() => {
  const run = props.workbenchSummary?.activeRun
  if (!run) return null
  if (run.blockedChapters > 0) {
    return {
      symbol: '!',
      label: `${run.blockedChapters} 处卡点`,
      cls: 'bg-warning-wash text-warning border-warning/25',
    }
  }
  if (run.status === 'READY' && run.completedChapters > run.adoptedChapters) {
    return {
      symbol: '✓',
      label: `待采用 ${run.completedChapters - run.adoptedChapters} 章`,
      cls: 'bg-success-wash text-success border-success/25',
    }
  }
  if (run.status === 'WAITING_CONFIRMATION') {
    return {
      symbol: '●',
      label: '待确认',
      cls: 'bg-warning-wash text-warning border-warning/25',
    }
  }
  if (run.status === 'PAUSED' || run.status === 'PAUSING') {
    return {
      symbol: '❚❚',
      label: `已暂停 ${run.completedChapters}/${run.totalChapters}`,
      cls: 'bg-paper text-ink-indigo border-mist-line',
    }
  }
  return {
    symbol: '●',
    label: `整书 ${run.completedChapters}/${run.totalChapters}`,
    cls: 'bg-ink-indigo/10 text-ink-indigo border-ink-indigo/20',
  }
})
</script>

<template>
  <div
    :class="cn(
      'group relative flex w-full flex-col overflow-hidden rounded-lg border border-mist-line bg-paper-surface text-left shadow-card',
      (interactive !== false || linkTo) && 'transition-shadow duration-200 ease-[var(--ease-paper)] hover:shadow-card-hover',
    )"
  >
    <!-- 书封（4/5） -->
    <div class="relative aspect-[4/5] w-full overflow-hidden bg-paper">
      <component
        :is="bodyComponent"
        :to="linkTo"
        :type="linkTo || interactive === false ? undefined : 'button'"
        class="block size-full focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ink-indigo/40"
        @click="onBodyClick"
      >
        <BookCover
          :src="book.picUrl"
          :title="book.bookName"
          class="size-full transition-transform duration-300 ease-[var(--ease-paper)] group-hover:scale-[1.02]"
        />
        <!-- 读完：书签丝带 + 朱印（只做 transform / opacity 的轻动效） -->
        <template v-if="finished">
          <span data-bookmark-ribbon class="bookmark-ribbon" aria-hidden="true" />
          <span
            data-finish-seal
            class="finish-seal motion-seal absolute bottom-2 right-2 flex size-9 items-center justify-center rounded-sm border border-cinnabar font-book text-caption font-bold text-cinnabar"
          >读完</span>
        </template>
      </component>
      <!-- 作者/书架操作菜单：与主体链接同级（不再嵌套），收拢为单个 ⋯ 触发器 -->
      <div v-if="hasAnyAction" class="absolute right-2 top-2 z-10">
        <DropdownMenu align="end">
          <template #trigger>
            <button
              type="button"
              data-book-card-menu
              class="inline-flex size-8 items-center justify-center rounded-full border border-mist-line bg-paper-surface/95 text-ink-secondary opacity-85 shadow-card transition-all duration-150 ease-[var(--ease-paper)] hover:text-ink hover:opacity-100 focus-visible:opacity-100 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 group-hover:opacity-100 data-[state=open]:opacity-100"
              :aria-label="`更多操作 ${book.bookName}`"
              @click.stop
            >
              <MoreHorizontal class="size-4" aria-hidden="true" />
            </button>
          </template>
          <DropdownItem v-if="editable" @select="emit('edit', book)">
            <Pencil class="size-3.5 text-ink-secondary" aria-hidden="true" />
            <span>编辑作品</span>
          </DropdownItem>
          <DropdownItem v-if="exportable" @select="emit('export', book)">
            <Download class="size-3.5 text-ink-secondary" aria-hidden="true" />
            <span>导出全书</span>
          </DropdownItem>
          <DropdownItem v-if="governable" @select="emit('govern', book)">
            <ShieldCheck class="size-3.5 text-ink-secondary" aria-hidden="true" />
            <span>成本与治理</span>
          </DropdownItem>
          <Separator v-if="hasNormalActions && hasDestructiveActions" class="my-1" />
          <DropdownItem v-if="deletable" danger @select="emit('delete', book)">
            <Trash2 class="size-3.5" aria-hidden="true" />
            <span>删除作品</span>
          </DropdownItem>
          <DropdownItem v-if="removable" danger @select="emit('remove', book)">
            <X class="size-3.5" aria-hidden="true" />
            <span>移出书架</span>
          </DropdownItem>
        </DropdownMenu>
      </div>
    </div>

    <!-- 书名与元信息（同样是主体链接区） -->
    <component
      :is="bodyComponent"
      :to="linkTo"
      :type="linkTo || interactive === false ? undefined : 'button'"
      class="block border-t border-mist-line px-3 py-3 text-left focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-inset focus-visible:ring-ink-indigo/40"
      @click="onBodyClick"
    >
      <span class="flex flex-col gap-1.5">
        <h3 class="line-clamp-2 font-book text-body font-semibold leading-snug text-ink transition-colors group-hover:text-ink-indigo">
          {{ book.bookName }}
        </h3>
        <span class="flex items-center gap-1 truncate text-caption text-ink-tertiary" :title="metaLine">
          <BookText class="size-3 shrink-0 opacity-70" aria-hidden="true" />
          <span class="truncate">{{ metaLine }}</span>
        </span>
      </span>
    </component>

    <!-- 工作台摘要底栏：独立于主体链接之外，避免嵌套 <a> -->
    <div
      v-if="workbenchSummary"
      data-book-workbench-footer
      class="mt-auto space-y-2 border-t border-mist-line bg-paper/50 px-3 py-2.5"
    >
      <div class="flex flex-col items-start gap-1.5">
        <p class="text-caption tabular-nums text-ink-secondary">
          共 {{ workbenchSummary.chapterCount }} 章 · {{ workbenchSummary.totalWordCount.toLocaleString('en-US') }} 字
        </p>
        <RouterLink
          v-if="runPill"
          :to="`/creation/${book.id}`"
          data-book-run-pill
          :class="cn(
            'inline-flex max-w-full items-center gap-1 rounded-sm border px-1.5 py-0.5 text-caption font-medium leading-tight tabular-nums transition-opacity hover:opacity-85 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
            runPill.cls,
          )"
          @click.stop
        >
          <span aria-hidden="true">{{ runPill.symbol }}</span>{{ ' ' }}<span class="truncate">{{ runPill.label }}</span>
        </RouterLink>
      </div>
      <div class="flex items-center gap-2">
        <RouterLink
          :to="quickWriteLink"
          data-book-quick-write
          class="inline-flex flex-1 items-center justify-center gap-1 rounded-sm border border-mist-line bg-paper-surface px-2 py-1 text-caption font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          @click.stop
        >
          <PenLine class="size-3 shrink-0" aria-hidden="true" />
          <span>写作</span>
        </RouterLink>
        <RouterLink
          :to="`/creation/${book.id}`"
          data-book-quick-wholebook
          class="inline-flex flex-1 items-center justify-center gap-1 rounded-sm border border-mist-line bg-paper-surface px-2 py-1 text-caption font-medium text-ink-secondary transition-colors hover:border-ink-indigo/40 hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          @click.stop
        >
          <BookOpen class="size-3 shrink-0" aria-hidden="true" />
          <span>整书</span>
        </RouterLink>
      </div>
    </div>
  </div>
</template>

<style scoped>
.bookmark-ribbon {
  position: absolute;
  top: -2px;
  right: 20%;
  width: 10px;
  height: 46px;
  background: var(--cinnabar);
  clip-path: polygon(0 0, 100% 0, 100% 100%, 50% 76%, 0 100%);
  opacity: 0.85;
  transition: transform 200ms var(--ease-paper);
}

.group:hover .bookmark-ribbon {
  transform: translateY(3px);
}

.finish-seal {
  background: var(--paper-surface);
  border: 1px solid var(--cinnabar);
  color: var(--cinnabar);
  transform: rotate(-7deg);
}
</style>
