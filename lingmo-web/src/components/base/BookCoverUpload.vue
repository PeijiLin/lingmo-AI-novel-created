<script setup lang="ts">
/**
 * 封面上传（B1）：选图 → 前端格式/大小预检 → 上传 → 发出新 URL。
 * 父级（BookEditDialog 的宿主列表页/创作台）负责把新 URL 同步到本地书籍对象；
 * 组件本身只管选图、校验与上传，错误行内展示（服务端文案原样呈现）。
 */
import { ref } from 'vue'
import { ImagePlus } from 'lucide-vue-next'
import { Button } from '@/components/ui'
import { uploadBookCover } from '@/api/books'

const props = defineProps<{
  bookId?: number
  picUrl?: string | null
}>()

const emit = defineEmits<{
  uploaded: [url: string]
}>()

const MAX_COVER_BYTES = 2 * 1024 * 1024
const ALLOWED_TYPES = ['image/jpeg', 'image/png', 'image/webp']

const uploading = ref(false)
const error = ref('')
const inputRef = ref<HTMLInputElement | null>(null)

function pick() {
  inputRef.value?.click()
}

async function onChange(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  // 允许重复选择同一文件：清掉 input 值，下次 change 仍触发
  ;(event.target as HTMLInputElement).value = ''
  if (!file || !props.bookId) return
  error.value = ''
  if (file.size > MAX_COVER_BYTES) {
    error.value = '封面大小不能超过 2MB'
    return
  }
  if (!ALLOWED_TYPES.includes(file.type)) {
    error.value = '封面仅支持 jpg、png、webp 格式'
    return
  }
  uploading.value = true
  try {
    const url = await uploadBookCover(props.bookId, file)
    emit('uploaded', url)
  } catch (err) {
    error.value = err instanceof Error ? err.message : '封面上传失败'
  } finally {
    uploading.value = false
  }
}
</script>

<template>
  <div class="flex items-center gap-4">
    <div class="relative aspect-[3/4] w-24 shrink-0 overflow-hidden rounded-md border border-mist-line bg-paper">
      <img v-if="picUrl" :src="picUrl" alt="当前封面" class="size-full object-cover" />
      <div v-else class="flex size-full flex-col items-center justify-center gap-1 px-2 text-center">
        <ImagePlus class="size-4 text-ink-tertiary" />
        <span class="text-caption leading-tight text-ink-tertiary">暂无封面</span>
      </div>
    </div>
    <div class="min-w-0">
      <Button variant="outline" size="sm" :loading="uploading" :disabled="!bookId" @click="pick">
        <ImagePlus class="size-3.5" />
        {{ picUrl ? '更换封面' : '上传封面' }}
      </Button>
      <p class="mt-1.5 text-xs leading-5 text-ink-secondary">
        支持 jpg、png、webp，2MB 以内；建议 3:4 竖版，无封面时将以竖排书名作封面。
      </p>
      <p v-if="error" data-cover-error class="mt-1 text-xs text-cinnabar">{{ error }}</p>
      <input ref="inputRef" type="file" accept=".jpg,.jpeg,.png,.webp,image/jpeg,image/png,image/webp" class="hidden" @change="onChange" />
    </div>
  </div>
</template>
