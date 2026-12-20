<script setup lang="ts">
/**
 * 章节创作台顶栏「更多」菜单：保留旧创作台能力入口。
 * - AI 流水线：切到 /creator/:id?mode=pipeline（AI 续写/润色/审校、章节管理、流水线面板）；
 * - 作品信息、正典、人审在当前页以弹层/抽屉打开，不丢稿纸编辑上下文；
 * - 整书创作跳转 /creation/:id。
 */
import { BookOpen, Ellipsis, Layers, PenLine, ShieldCheck, Sparkles } from 'lucide-vue-next'
import { DropdownItem, DropdownMenu } from '@/components/ui'

const emit = defineEmits<{
  'open-pipeline': []
  'edit-book': []
  'open-canon': []
  'open-review': []
  'open-creation': []
}>()
</script>

<template>
  <DropdownMenu align="end">
    <template #trigger>
      <button
        type="button"
        class="inline-flex shrink-0 items-center gap-1 rounded-sm px-2 py-1 text-xs text-ink-secondary transition-colors hover:bg-paper hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40"
        aria-label="更多操作"
        title="更多操作"
      >
        <Ellipsis class="size-3.5" aria-hidden="true" />
      </button>
    </template>
    <DropdownItem
      aria-label="AI 流水线"
      title="AI 续写、润色、审校与章节管理"
      @select="emit('open-pipeline')"
    >
      <Sparkles class="size-3.5" />
      AI 流水线
    </DropdownItem>
    <DropdownItem aria-label="编辑作品信息" @select="emit('edit-book')">
      <PenLine class="size-3.5" />
      编辑作品信息
    </DropdownItem>
    <DropdownItem aria-label="正典设定" @select="emit('open-canon')">
      <BookOpen class="size-3.5" />
      正典设定
    </DropdownItem>
    <DropdownItem aria-label="人审队列" @select="emit('open-review')">
      <ShieldCheck class="size-3.5" />
      人审队列
    </DropdownItem>
    <DropdownItem aria-label="整书创作" @select="emit('open-creation')">
      <Layers class="size-3.5" />
      整书创作
    </DropdownItem>
  </DropdownMenu>
</template>
