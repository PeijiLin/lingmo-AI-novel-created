<script setup lang="ts">
import { ref } from 'vue'
import { Button } from '@/components/ui'

const props = defineProps<{ quote: string }>()
const emit = defineEmits<{ save: [note: string]; cancel: [] }>()

const note = ref('')
const root = ref<HTMLElement | null>(null)

function onKey(e: KeyboardEvent) {
  if (e.key === 'Escape') { e.preventDefault(); emit('cancel') }
}
</script>

<template>
  <div v-if="quote" ref="root" class="rounded-md border border-mist-line bg-paper-surface p-3 shadow-sm" tabindex="-1" @keydown="onKey">
    <p class="mb-2 text-[10px] text-mist">朱批：「{{ quote }}」</p>
    <textarea
      v-model="note"
      class="w-full rounded border border-mist-line bg-paper px-2 py-1 text-sm text-ink outline-none"
      rows="3"
      placeholder="写一句朱批…"
    />
    <div class="mt-2 flex justify-end gap-2">
      <Button variant="ghost" size="sm" @click="emit('cancel')">取消</Button>
      <Button variant="cinnabar" size="sm" data-save @click="emit('save', note.trim())">保存</Button>
    </div>
  </div>
</template>
