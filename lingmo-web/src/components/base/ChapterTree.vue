<script setup lang="ts">
/**
 * 章节树（创作台左栏）：目录计数 / 章号 + 紧凑字数 / 当前章朱砂竖线 / 选章 / 新建 / 章节信息
 * 对话框由父级承载，本组件只发事件。
 */
import { computed, ref } from 'vue'
import { ChevronDown, MoreHorizontal, PenLine, Plus } from 'lucide-vue-next'
import { Button, DropdownMenu, DropdownItem } from '@/components/ui'
import { cn } from '@/utils/cn'
import { formatCompactCount } from '@/utils/format'
import type { ChapterDraft } from '@/api/types'

const props = defineProps<{
  chapters: ChapterDraft[]
  currentId?: number
  loading?: boolean
}>()

const emit = defineEmits<{
  select: [chapter: ChapterDraft]
  /** 直接创建空白章并进入编辑（1 次点击） */
  create: []
  /** 打开 AI 生成新章弹窗 */
  'create-ai': []
  info: [chapter: ChapterDraft]
  delete: [chapter: ChapterDraft]
  reorder: [chapterIds: number[]]
}>()

const sorted = computed(() =>
  [...props.chapters].sort((a, b) => (a.number ?? 0) - (b.number ?? 0)),
)

/* ---------------- 拖拽排序（A4，原生 HTML5 拖拽，不引入新依赖） ---------------- */

const dragId = ref<number | null>(null)
const dragOverId = ref<number | null>(null)

function onDragStart(chapter: ChapterDraft) {
  dragId.value = chapter.id ?? null
}

function onDragEnd() {
  dragId.value = null
  dragOverId.value = null
}

function onDrop(target: ChapterDraft) {
  const fromId = dragId.value
  const targetId = target.id
  dragId.value = null
  dragOverId.value = null
  if (fromId == null || targetId == null || fromId === targetId) return
  const ids = sorted.value.map((c) => c.id).filter((id): id is number => id != null)
  const from = ids.indexOf(fromId)
  const to = ids.indexOf(targetId)
  if (from === -1 || to === -1) return
  ids.splice(from, 1)
  ids.splice(to, 0, fromId)
  emit('reorder', ids)
}
</script>

<template>
  <div class="flex h-full min-h-0 flex-col">
    <header class="flex items-center justify-between gap-2 px-4 pt-4 pb-2">
      <h2 data-chapter-count class="font-book text-sm font-semibold text-ink">目录 · {{ sorted.length }} 章</h2>
      <div class="flex items-center gap-0.5">
        <Button
          variant="ghost"
          size="icon-sm"
          title="新建空白章"
          aria-label="新增章节"
          :loading="loading"
          @click="emit('create')"
        >
          <PenLine class="size-4" />
        </Button>
        <DropdownMenu>
          <template #trigger>
            <Button variant="ghost" size="icon-sm" title="AI 生成新章" aria-label="AI 生成新章">
              <ChevronDown class="size-3.5" />
            </Button>
          </template>
          <DropdownItem @select="emit('create-ai')">AI 生成新章</DropdownItem>
        </DropdownMenu>
      </div>
    </header>

    <nav class="min-h-0 flex-1 overflow-y-auto px-2 pb-4" aria-label="章节列表">
      <p v-if="loading" class="px-2 py-3 text-xs text-ink-tertiary">章节装载中…</p>
      <p v-else-if="sorted.length === 0" class="px-3 py-4 text-xs leading-relaxed text-ink-tertiary">
        尚无章节。点击右上「+」落下第一笔。
      </p>
      <ul v-else class="space-y-0.5">
        <li
          v-for="chapter in sorted"
          :key="chapter.id"
          draggable="true"
          class="group/chapter relative"
          :class="dragOverId === chapter.id && dragId !== chapter.id ? 'rounded-md bg-ink-indigo/8' : ''"
          @dragstart="onDragStart(chapter)"
          @dragend="onDragEnd"
          @dragover.prevent="dragOverId = chapter.id ?? null"
          @drop.prevent="onDrop(chapter)"
        >
          <button
            type="button"
            :class="cn(
              'flex w-full items-center gap-2 rounded-md px-2.5 py-2 text-left transition-colors duration-150 ease-[var(--ease-paper)]',
              'hover:bg-ink-indigo/5 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40',
              currentId === chapter.id
                ? 'bg-paper-surface font-semibold text-ink shadow-[inset_2px_0_0_var(--cinnabar)]'
                : 'text-ink-secondary',
            )"
            @click="emit('select', chapter)"
          >
            <span data-chapter-no class="w-3.5 shrink-0 text-right text-caption tabular-nums text-ink-tertiary">{{ chapter.number }}</span>
            <span class="min-w-0 flex-1 truncate text-[13px]">{{ chapter.title || '未命名章节' }}</span>
            <span data-chapter-wc class="ml-auto shrink-0 text-caption font-normal text-ink-tertiary">{{ formatCompactCount(chapter.wordCount) }}</span>
          </button>

          <div class="absolute top-1.5 right-1 opacity-0 transition-opacity duration-150 group-hover/chapter:opacity-100">
            <DropdownMenu>
              <template #trigger>
                <Button variant="ghost" size="icon-sm" aria-label="章节操作">
                  <MoreHorizontal class="size-3.5" />
                </Button>
              </template>
              <DropdownItem @select="emit('info', chapter)">章节信息</DropdownItem>
              <DropdownItem
                danger
                :disabled="!!chapter.publishedTime"
                @select="emit('delete', chapter)"
              >
                {{ chapter.publishedTime ? '删除章节（已发布）' : '删除章节' }}
              </DropdownItem>
            </DropdownMenu>
          </div>
        </li>
      </ul>
    </nav>
  </div>
</template>
