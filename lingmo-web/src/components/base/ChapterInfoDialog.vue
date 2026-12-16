<script setup lang="ts">
/**
 * 章节信息弹窗：只改标题 + 简介，不携带正文，因此不会触发定稿结算。
 */
import { computed, reactive, watch } from 'vue'
import { Button, Dialog, Input, Textarea } from '@/components/ui'
import type { ChapterDraft } from '@/api/types'

const props = defineProps<{
  open?: boolean
  chapter?: ChapterDraft | null
  saving?: boolean
}>()

const emit = defineEmits<{
  'update:open': [value: boolean]
  save: [payload: { id: number; title: string; synopsis: string }]
}>()

const form = reactive({ title: '', synopsis: '' })

watch(
  () => [props.open, props.chapter?.id] as const,
  ([open]) => {
    if (open) {
      form.title = props.chapter?.title ?? ''
      form.synopsis = props.chapter?.synopsis ?? ''
    }
  },
  { immediate: true },
)

const titleLength = computed(() => form.title.trim().length)
const synopsisLength = computed(() => form.synopsis.trim().length)

function submit() {
  if (props.saving || !props.chapter?.id) return
  emit('save', {
    id: props.chapter.id,
    title: form.title.trim() || `第${props.chapter.number ?? '?'}章`,
    synopsis: form.synopsis.trim(),
  })
}
</script>

<template>
  <Dialog
    :open="open"
    title="章节信息"
    description="正文请在稿纸中编辑"
    width="md"
    @update:open="emit('update:open', $event)"
  >
    <div class="space-y-4">
      <label class="block">
        <span class="mb-1 flex items-center justify-between text-xs text-ink-secondary">
          <span>章节名</span>
          <span :class="titleLength > 50 ? 'text-cinnabar' : 'text-ink-tertiary'">{{ titleLength }}/50</span>
        </span>
        <Input v-model="form.title" placeholder="章节标题" maxlength="50" @keydown.enter="submit" />
      </label>
      <label class="block">
        <span class="mb-1 flex items-center justify-between text-xs text-ink-secondary">
          <span>简介</span>
          <span :class="synopsisLength > 200 ? 'text-cinnabar' : 'text-ink-tertiary'">{{ synopsisLength }}/200</span>
        </span>
        <Textarea v-model="form.synopsis" :rows="4" maxlength="200" placeholder="本章梗概…" />
      </label>
      <p class="text-xs leading-relaxed text-ink-tertiary">仅保存标题与简介，不会产生定稿结算或触发 AI 回灌。</p>
    </div>

    <template #footer>
      <Button variant="ghost" :disabled="saving" @click="emit('update:open', false)">取消</Button>
      <Button variant="default" :loading="saving" @click="submit">保存</Button>
    </template>
  </Dialog>
</template>
