<script setup lang="ts">
/**
 * 发布章节弹窗：勾选要公开的章节版本并确认发布。
 * 发布确认是朱砂白名单场景（发布章节）。
 */
import { computed } from 'vue'
import { Button, Dialog } from '@/components/ui'
import type { ChapterPublishVersion } from '@/api/books'

const props = defineProps<{
  hasCover?: boolean
  publishing?: boolean
  candidates: (ChapterPublishVersion & { title: string; number?: number })[]
}>()

const open = defineModel<boolean>('open', { default: false })
const selectedIds = defineModel<number[]>('selectedIds', { required: true })

const emit = defineEmits<{ confirm: [] }>()

const description = computed(() =>
  props.hasCover
    ? '勾选要公开的章节。其他章节保留原有发布状态。'
    : '勾选要公开的章节。其他章节保留原有发布状态。本书尚无封面，将以竖排书名书封展示，可在编辑作品中补上传封面。',
)

function onOpenChange(value: boolean) {
  if (!props.publishing) open.value = value
}
</script>

<template>
  <Dialog
    :open="open"
    title="选择发布章节"
    :description="description"
    @update:open="onOpenChange"
  >
    <fieldset class="max-h-[50vh] space-y-2 overflow-y-auto" :disabled="publishing">
      <label v-for="chapter in candidates" :key="chapter.chapterId" class="flex items-center gap-3 py-2">
        <input v-model="selectedIds" type="checkbox" :value="chapter.chapterId" />
        <span>第 {{ chapter.number }} 章 · {{ chapter.title }}</span>
      </label>
    </fieldset>
    <template #footer>
      <Button variant="ghost" :disabled="publishing" @click="open = false">取消</Button>
      <Button
        variant="cinnabar"
        aria-label="确认发布"
        :disabled="selectedIds.length === 0"
        :loading="publishing"
        @click="emit('confirm')"
      >
        发布 {{ selectedIds.length }} 章
      </Button>
    </template>
  </Dialog>
</template>
