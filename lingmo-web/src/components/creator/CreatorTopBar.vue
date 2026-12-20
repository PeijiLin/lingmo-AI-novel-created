<script setup lang="ts">
/**
 * 创作台顶栏（纸墨 2.0 §6.3）
 * 只保留：返回、书名/章节标题、保存状态、专注模式、发布（唯一朱砂主按钮）；
 * 其余操作（章节目录、保存草稿、作品信息、正典、整书、人审、流水线）收进「更多」菜单。
 */
import {
  BookOpen,
  Ellipsis,
  Feather,
  ListTree,
  Maximize2,
  Minimize2,
  PenLine,
  Save,
  Send,
  ShieldCheck,
  Sparkles,
} from 'lucide-vue-next'
import { Button, DropdownItem, DropdownMenu } from '@/components/ui'

defineProps<{
  bookTitle?: string
  hasChapter?: boolean
  saveHint?: string
  saveState?: 'idle' | 'saving' | 'saved' | 'error'
  saving?: boolean
  publishing?: boolean
  focusMode?: boolean
  pendingReviewCount?: number
  /** 有整书任务时在「更多」菜单提供返回章节创作台的入口 */
  studioEntry?: boolean
}>()

const chapterTitle = defineModel<string>('chapterTitle', { default: '' })

const emit = defineEmits<{
  back: []
  'mark-dirty': []
  'toggle-focus': []
  publish: []
  save: []
  'open-chapters': []
  'edit-book': []
  'open-canon': []
  'open-creation': []
  'open-review': []
  'open-pipeline': []
  'open-studio': []
}>()
</script>

<template>
  <div class="flex min-w-0 flex-1 items-center gap-2 sm:gap-3">
    <!-- 返回 -->
    <button
      type="button"
      class="inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
      aria-label="返回工作台"
      @click="emit('back')"
    >
      <span aria-hidden="true">←</span>
      <span class="hidden sm:inline">工作台</span>
    </button>

    <!-- 书名 + 章节标题 + 保存状态 -->
    <div class="flex min-w-0 flex-1 items-center gap-2">
      <span
        class="max-w-24 shrink-0 truncate font-book text-sm font-semibold text-ink sm:max-w-40 lg:max-w-56"
        :title="bookTitle"
      >{{ bookTitle || '未命名作品' }}</span>
      <input
        v-model="chapterTitle"
        class="min-w-0 flex-1 basis-0 rounded-sm border-none bg-transparent text-xs text-ink-secondary outline-none transition-colors placeholder:text-ink-tertiary focus:bg-paper focus:px-1.5 focus:ring-1 focus:ring-ink-indigo/30"
        :placeholder="hasChapter ? '章节标题…' : '（尚未选择章节）'"
        aria-label="章节标题"
        @input="emit('mark-dirty')"
      >
      <span
        v-if="saveHint"
        data-save-hint
        class="shrink-0 text-caption leading-none"
        :class="saveState === 'error' ? 'text-cinnabar' : 'text-ink-tertiary'"
      >{{ saveHint }}</span>
    </div>

    <!-- 专注模式 · 发布 · 更多 -->
    <div class="flex shrink-0 items-center gap-1">
      <Button
        variant="ghost"
        size="sm"
        :aria-label="focusMode ? '退出专注模式' : '专注模式'"
        :aria-pressed="focusMode"
        :title="focusMode ? '退出专注模式' : '专注模式'"
        @click="emit('toggle-focus')"
      >
        <Minimize2 v-if="focusMode" class="size-3.5 text-cinnabar" />
        <Maximize2 v-else class="size-3.5" />
        <span class="hidden sm:inline">{{ focusMode ? '退出专注' : '专注' }}</span>
      </Button>

      <Button
        variant="cinnabar"
        size="sm"
        class="max-sm:order-first"
        aria-label="发布"
        :loading="publishing"
        :disabled="saving"
        @click="emit('publish')"
      >
        <Send class="size-3.5" />
        <span class="hidden sm:inline">发布</span>
      </Button>

      <DropdownMenu align="end">
        <template #trigger>
          <Button variant="ghost" size="icon-sm" aria-label="更多操作" title="更多操作">
            <Ellipsis class="size-4" />
          </Button>
        </template>
        <DropdownItem v-if="studioEntry" aria-label="章节创作台" @select="emit('open-studio')">
          <Feather class="size-3.5" />
          章节创作台
        </DropdownItem>
        <DropdownItem aria-label="章节目录" @select="emit('open-chapters')">
          <ListTree class="size-3.5" />
          章节目录
        </DropdownItem>
        <DropdownItem :disabled="saving" aria-label="保存草稿" @select="emit('save')">
          <Save class="size-3.5" />
          {{ saving ? '保存中…' : '保存草稿' }}
        </DropdownItem>
        <DropdownItem data-edit-book aria-label="编辑作品信息" @select="emit('edit-book')">
          <PenLine class="size-3.5" />
          编辑作品信息
        </DropdownItem>
        <DropdownItem aria-label="正典设定" @select="emit('open-canon')">
          <BookOpen class="size-3.5" />
          正典设定
        </DropdownItem>
        <DropdownItem aria-label="整书创作" @select="emit('open-creation')">
          <BookOpen class="size-3.5" />
          整书创作
        </DropdownItem>
        <DropdownItem aria-label="人审队列" @select="emit('open-review')">
          <ShieldCheck class="size-3.5" />
          <span class="flex-1">人审队列</span>
          <span
            v-if="pendingReviewCount"
            class="rounded-full bg-cinnabar-wash px-1.5 text-caption text-cinnabar"
          >{{ pendingReviewCount }}</span>
        </DropdownItem>
        <DropdownItem class="lg:hidden" aria-label="AI 流水线" @select="emit('open-pipeline')">
          <Sparkles class="size-3.5" />
          AI 流水线
        </DropdownItem>
      </DropdownMenu>
    </div>
  </div>
</template>
