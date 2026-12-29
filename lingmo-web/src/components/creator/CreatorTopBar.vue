<script setup lang="ts">
/**
 * 创作台顶栏（纸墨 2.0 §6.3 · 样张 v2 平铺）
 * 宽屏：返回书名 / 章标题 / 保存状态 / 专注 · 目录 · 正典 · 人审 · 整书 · 保存 · 发布；
 * 窄屏（<lg）：平铺组与目录/正典/人审/整书/流水线收进「更多」，保存与发布常驻。
 */
import { computed } from 'vue'
import {
  BookOpen,
  Check,
  Ellipsis,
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

const props = defineProps<{
  bookTitle?: string
  hasChapter?: boolean
  dirty?: boolean
  saveHint?: string
  saveState?: 'idle' | 'saving' | 'saved' | 'error'
  saving?: boolean
  publishing?: boolean
  focusMode?: boolean
  pendingReviewCount?: number
  /** Wiki 正典页数（右栏「正典 N 页」与顶栏徽标共用） */
  canonPageCount?: number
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
}>()

const isSaving = computed(() => Boolean(props.saving || props.saveState === 'saving'))
const isError = computed(() => props.saveState === 'error')
const isDirty = computed(() => Boolean(props.dirty))
const saveVariant = computed(() => (isDirty.value || isError.value ? 'outline' : 'ghost'))
const saveLabel = computed(() => {
  if (isSaving.value) return '保存中…'
  if (isError.value) return '重试保存'
  if (isDirty.value) return '保存草稿'
  return '已保存'
})
const saveTitle = computed(() => {
  if (isError.value) return '保存失败，点击重试（Ctrl+S）'
  if (isDirty.value) return '保存草稿（Ctrl+S）'
  return props.saveHint ? `${props.saveHint} · 点击手动保存（Ctrl+S）` : '已保存 · 点击手动保存（Ctrl+S）'
})
</script>

<template>
  <div class="flex min-w-0 flex-1 items-center gap-2 sm:gap-3">
    <!-- 返回：带书名（样张 back-link） -->
    <button
      type="button"
      data-topbar-back
      class="inline-flex max-w-[9rem] shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
      :aria-label="`返回工作台：${bookTitle || '工作台'}`"
      :title="`返回工作台：${bookTitle || '工作台'}`"
      @click="emit('back')"
    >
      <span aria-hidden="true">←</span>
      <span class="truncate">{{ bookTitle || '工作台' }}</span>
    </button>

    <!-- 章标题（主输入）+ 保存状态 -->
    <div class="flex min-w-0 flex-1 items-center gap-2">
      <input
        v-model="chapterTitle"
        class="min-w-0 flex-1 basis-0 rounded-sm border-none bg-transparent px-1 py-0.5 font-book text-[13.5px] font-semibold text-ink outline-none transition-colors placeholder:font-normal placeholder:text-ink-tertiary hover:bg-paper focus:bg-paper focus:ring-1 focus:ring-ink-indigo/30"
        :placeholder="hasChapter ? '章节标题…' : '（尚未选择章节）'"
        aria-label="章节标题"
        @input="emit('mark-dirty')"
      >
      <span
        v-if="saveHint"
        data-save-hint
        class="hidden shrink-0 text-caption leading-none sm:inline"
        :class="saveState === 'error' ? 'text-cinnabar' : 'text-ink-tertiary'"
      >{{ saveHint }}</span>
    </div>

    <!-- 专注：任何宽度都可见（样张外能力，不进平铺组） -->
    <Button
      data-topbar-focus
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

    <!-- 宽屏平铺组（<lg 全部进「更多」） -->
    <div data-topbar-flat class="hidden shrink-0 items-center gap-0.5 lg:flex">
      <Button variant="ghost" size="sm" aria-label="章节目录" @click="emit('open-chapters')">
        <ListTree class="size-3.5" />
      </Button>
      <Button variant="ghost" size="sm" data-topbar-canon :aria-label="`正典 ${canonPageCount ?? 0} 页`" @click="emit('open-canon')">
        <BookOpen class="size-3.5" />
        正典 {{ canonPageCount ?? 0 }} 页
      </Button>
      <Button variant="ghost" size="sm" data-topbar-review aria-label="人审队列" @click="emit('open-review')">
        <ShieldCheck class="size-3.5" />
        人审
        <span
          v-if="pendingReviewCount"
          class="rounded-full bg-cinnabar-wash px-1.5 text-caption text-cinnabar"
        >{{ pendingReviewCount }}</span>
      </Button>
      <Button variant="ghost" size="sm" data-topbar-creation aria-label="整书创作" @click="emit('open-creation')">
        <BookOpen class="size-3.5" />
        整书
      </Button>
    </div>

    <!-- 显式保存状态/操作按钮（从「更多」提升至顶栏常驻，绝不占用朱砂主色） -->
    <Button
      data-creator-save
      :variant="saveVariant"
      size="sm"
      class="shrink-0"
      :class="isError ? 'border-cinnabar-line text-cinnabar hover:border-cinnabar hover:text-cinnabar' : !isDirty && !isSaving ? 'text-ink-tertiary hover:text-ink' : ''"
      :aria-label="saveLabel"
      :title="saveTitle"
      :loading="isSaving"
      :disabled="isSaving"
      @click="emit('save')"
    >
      <Check v-if="!isSaving && !isDirty && !isError" class="size-3.5" />
      <Save v-else-if="!isSaving" class="size-3.5" />
      <span>{{ saveLabel }}</span>
      <span v-if="isDirty && !isError && !isSaving" class="text-cinnabar" aria-hidden="true">*</span>
    </Button>

    <!-- 发布（唯一朱砂主按钮，始终可见） -->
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

    <!-- 「更多」：常驻（编辑作品信息在菜单里）；与平铺重复的项在 lg 隐藏 -->
    <DropdownMenu align="end">
      <template #trigger>
        <Button data-topbar-more variant="ghost" size="icon-sm" aria-label="更多操作" title="更多操作">
          <Ellipsis class="size-4" />
        </Button>
      </template>
      <DropdownItem class="lg:hidden" aria-label="章节目录" @select="emit('open-chapters')">
        <ListTree class="size-3.5" />
        章节目录
      </DropdownItem>
      <DropdownItem data-edit-book aria-label="编辑作品信息" @select="emit('edit-book')">
        <PenLine class="size-3.5" />
        编辑作品信息
      </DropdownItem>
      <DropdownItem class="lg:hidden" aria-label="正典设定" @select="emit('open-canon')">
        <BookOpen class="size-3.5" />
        正典设定
      </DropdownItem>
      <DropdownItem class="lg:hidden" aria-label="整书创作" @select="emit('open-creation')">
        <BookOpen class="size-3.5" />
        整书创作
      </DropdownItem>
      <DropdownItem class="lg:hidden" aria-label="人审队列" @select="emit('open-review')">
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
</template>
