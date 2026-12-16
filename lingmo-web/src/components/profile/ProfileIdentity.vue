<script setup lang="ts">
import { ref } from 'vue'
import { Camera, Pencil } from 'lucide-vue-next'
import { Badge, Button, Card } from '@/components/ui'

defineProps<{
  displayName: string
  avatarChar: string
  sexText: string
  sexSet: boolean
  userPhoto?: string
  username?: string
  userId?: number | string
  joinedAt: string
  uploading: boolean
}>()

const emit = defineEmits<{
  (e: 'file', file: File): void
  (e: 'edit'): void
}>()

const avatarInputRef = ref<HTMLInputElement | null>(null)

function pickAvatar() {
  avatarInputRef.value?.click()
}

function onAvatarChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (file) emit('file', file)
}
</script>

<template>
  <Card>
    <div class="flex flex-col gap-5 sm:flex-row sm:items-center">
      <div class="relative shrink-0">
        <img
          v-if="userPhoto"
          :src="userPhoto"
          :alt="displayName"
          class="size-16 shrink-0 rounded-full border border-mist-line object-cover"
        />
        <span
          v-else
          class="flex size-16 shrink-0 items-center justify-center rounded-full bg-ink-indigo/10 font-book text-2xl font-semibold text-ink-indigo"
          aria-hidden="true"
        >
          {{ avatarChar }}
        </span>
        <button
          type="button"
          data-upload-avatar
          aria-label="上传头像"
          :disabled="uploading"
          class="absolute -bottom-1 -right-1 flex size-6 items-center justify-center rounded-full border border-mist-line bg-paper-surface text-ink-secondary shadow-card transition-colors hover:text-ink focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ink-indigo/40 disabled:opacity-50"
          @click="pickAvatar"
        >
          <Camera class="size-3.5" />
        </button>
        <input
          ref="avatarInputRef"
          type="file"
          accept=".jpg,.jpeg,.png,.webp,image/jpeg,image/png,image/webp"
          data-avatar-input
          class="hidden"
          @change="onAvatarChange"
        />
      </div>
      <div class="min-w-0 flex-1">
        <div class="flex flex-wrap items-center gap-2">
          <h2 class="font-book text-xl font-semibold text-ink">{{ displayName }}</h2>
          <Badge :variant="sexSet ? 'default' : 'mist'">
            {{ sexText }}
          </Badge>
        </div>
        <p class="mt-1 truncate text-body-sm text-ink-secondary">
          @{{ username || '—' }}
          <span class="text-ink-tertiary"> · 用户 ID {{ userId ?? '—' }}</span>
        </p>
        <p class="mt-1 text-caption text-ink-tertiary">执笔始于 {{ joinedAt }}</p>
      </div>
      <Button variant="outline" size="sm" class="shrink-0 self-start sm:self-auto" @click="emit('edit')">
        <Pencil class="size-3.5" />
        编辑资料
      </Button>
    </div>
  </Card>
</template>
