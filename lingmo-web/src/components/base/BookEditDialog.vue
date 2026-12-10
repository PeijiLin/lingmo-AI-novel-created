<script setup lang="ts">
/**
 * 编辑作品信息弹窗（A2）：书名 / 作品方向 / 简介。
 * 表单字段口径与「新建作品」一致（书名 ≤30、简介 ≤200、方向可留空留空表示不改）。
 * 保存由父级执行（父级负责刷新列表与错误提示），本组件只负责表单与校验。
 */
import { reactive, watch } from 'vue'
import { Button, Combobox, Dialog, Input, Textarea } from '@/components/ui'
import type { ComboboxOption } from '@/components/ui'
import type { BookInfoVo } from '@/api/types'

const props = withDefaults(
  defineProps<{
    open?: boolean
    book?: BookInfoVo | null
    saving?: boolean
    /** 方向候选（与新建作品同源 GET /book/category/list 映射） */
    directionOptions?: ComboboxOption[]
  }>(),
  { open: false, book: null, saving: false, directionOptions: () => [] },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
  save: [payload: { bookId: number; bookName: string; bookDesc: string; workDirection: string | null }]
}>()

const form = reactive({ bookName: '', bookDesc: '', workDirection: '' })
let loadedBookId: number | null = null

watch(
  () => props.open,
  (open) => {
    if (!open || !props.book?.id) return
    // 每次打开都回填最新值；保存期间外部刷新了列表也不影响已打开的表单
    form.bookName = props.book.bookName ?? ''
    form.bookDesc = props.book.bookDesc ?? ''
    form.workDirection = props.book.workDirection?.trim() ?? ''
    loadedBookId = props.book.id
  },
)

/** 留空表示不变更：提交 null，与「新建」里 as direction 缺省 = 后端不加变更列一致 */
function submit() {
  const bookId = props.book?.id ?? loadedBookId
  if (!bookId) return
  const name = form.bookName.trim()
  if (!name) return
  emit('save', {
    bookId,
    bookName: name,
    bookDesc: form.bookDesc.trim(),
    workDirection: form.workDirection.trim() || null,
  })
}
</script>

<template>
  <Dialog
    :open="open"
    title="编辑作品信息"
    description="改名、补充简介或调整方向；章节与阅读数据不受影响。"
    width="md"
    @update:open="emit('update:open', $event)"
  >
    <form class="space-y-4" @submit.prevent="submit">
      <label class="block">
        <span class="mb-1.5 block text-xs font-medium text-ink">书名</span>
        <Input v-model="form.bookName" placeholder="例：悬浮之城" maxlength="30" data-book-edit-name />
      </label>
      <label class="block">
        <span class="mb-1.5 block text-xs font-medium text-ink">作品方向</span>
        <Combobox
          v-model="form.workDirection"
          :options="directionOptions"
          placeholder="选择或输入自定义方向（留空表示不改）"
          maxlength="20"
        />
      </label>
      <label class="block">
        <span class="mb-1.5 block text-xs font-medium text-ink">一句话简介</span>
        <Textarea
          v-model="form.bookDesc"
          :rows="3"
          placeholder="这本书讲什么？（清空即删除简介）"
          maxlength="200"
          data-book-edit-desc
        />
      </label>
    </form>
    <template #footer>
      <Button variant="ghost" :disabled="saving" @click="emit('update:open', false)">取消</Button>
      <Button
        variant="cinnabar"
        :loading="saving"
        :disabled="!form.bookName.trim()"
        data-book-edit-submit
        @click="submit"
      >
        保存修改
      </Button>
    </template>
  </Dialog>
</template>
