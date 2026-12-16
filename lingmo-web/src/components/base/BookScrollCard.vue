<script setup lang="ts">
/**
 * 书卷卡片（纸墨 2.0）：4/5 统一封面（BookCover 坏图回退纸面书名封）+ 2 行书名 + 1 行元信息。
 * T16：主体改为 RouterLink（可复制链接/新标签打开），悬浮操作按钮与链接同级（不再 button 套 button）。
 */
import { computed } from 'vue'
import { RouterLink } from 'vue-router'
import { BookText, Download, Pencil, ShieldCheck, Trash2, X } from 'lucide-vue-next'
import BookCover from '@/components/base/BookCover.vue'
import { cn } from '@/utils/cn'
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
    /** 展示「编辑作品」悬浮按钮（仅作者自己的列表页使用；点击需在外部 stop） */
    editable?: boolean
    /** 展示「删除作品」悬浮按钮（仅作者工作台；删除动作由父级弹窗确认） */
    deletable?: boolean
    /** 展示「移出书架」悬浮按钮（仅书架页；移出动作由父级处理） */
    removable?: boolean
    /** 展示「导出全书」悬浮按钮（仅作者工作台；点击后由父级弹出格式选择） */
    exportable?: boolean
    /** 展示「成本与治理」悬浮按钮（仅作者工作台；跳转质量治理页） */
    governable?: boolean
  }>(),
  { interactive: true, finished: false, editable: false, deletable: false, removable: false, exportable: false, governable: false },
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
      <!-- 作者侧悬浮操作：与主体链接同级（不再嵌套），仅对应开关开启时出现 -->
      <div
        v-if="editable || deletable || removable || exportable || governable"
        class="absolute right-2 top-2 z-10 flex gap-1.5 opacity-0 transition-opacity duration-150 ease-[var(--ease-paper)] focus-within:opacity-100 group-hover:opacity-100"
      >
        <button
          v-if="editable"
          type="button"
          class="inline-flex size-7 items-center justify-center rounded-full border border-mist-line bg-paper-surface/95 text-ink-secondary shadow-card transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :aria-label="`编辑作品 ${book.bookName}`"
          @click.stop="emit('edit', book)"
        >
          <Pencil class="size-3.5" />
        </button>
        <button
          v-if="deletable"
          type="button"
          class="inline-flex size-7 items-center justify-center rounded-full border border-mist-line bg-paper-surface/95 text-ink-secondary shadow-card transition-colors hover:text-cinnabar focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cinnabar/40"
          :aria-label="`删除作品 ${book.bookName}`"
          @click.stop="emit('delete', book)"
        >
          <Trash2 class="size-3.5" />
        </button>
        <button
          v-if="removable"
          type="button"
          class="inline-flex size-7 items-center justify-center rounded-full border border-mist-line bg-paper-surface/95 text-ink-secondary shadow-card transition-colors hover:text-cinnabar focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-cinnabar/40"
          :aria-label="`移出书架 ${book.bookName}`"
          @click.stop="emit('remove', book)"
        >
          <X class="size-3.5" />
        </button>
        <button
          v-if="exportable"
          type="button"
          class="inline-flex size-7 items-center justify-center rounded-full border border-mist-line bg-paper-surface/95 text-ink-secondary shadow-card transition-colors hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :aria-label="`导出全书 ${book.bookName}`"
          @click.stop="emit('export', book)"
        >
          <Download class="size-3.5" />
        </button>
        <button
          v-if="governable"
          type="button"
          class="inline-flex size-7 items-center justify-center rounded-full border border-mist-line bg-paper-surface/95 text-ink-secondary shadow-card transition-colors hover:text-ink-indigo focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
          :aria-label="`成本与治理 ${book.bookName}`"
          @click.stop="emit('govern', book)"
        >
          <ShieldCheck class="size-3.5" />
        </button>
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
