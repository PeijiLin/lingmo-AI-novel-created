<script setup lang="ts">
/**
 * 编辑作品信息弹窗（A2）：书名 / 作品方向 / 简介。
 * 表单字段口径与「新建作品」一致（书名 ≤30、简介 ≤200、方向可留空留空表示不改）。
 * 保存由父级执行（父级负责刷新列表与错误提示），本组件只负责表单与校验。
 */
import { computed, reactive, watch } from 'vue'
import { Button, Combobox, Dialog, Input, Textarea } from '@/components/ui'
import BookCoverUpload from '@/components/base/BookCoverUpload.vue'
import { formatTagsInput, parseTagsInput } from '@/utils/tags'
import type { ComboboxOption } from '@/components/ui'
import type { BookInfoVo } from '@/api/types'

const props = withDefaults(
  defineProps<{
    open?: boolean
    book?: BookInfoVo | null
    saving?: boolean
    /** 方向候选（与新建作品同源 GET /book/category/list 映射） */
    directionOptions?: ComboboxOption[]
    /** 分类候选（B3，value 为分类 id 字符串；父级摊平全部分类并标注方向） */
    categoryOptions?: ComboboxOption[]
  }>(),
  { open: false, book: null, saving: false, directionOptions: () => [], categoryOptions: () => [] },
)

const emit = defineEmits<{
  'update:open': [value: boolean]
  save: [payload: { bookId: number; bookName: string; bookDesc: string; workDirection: string | null; bookStatus: number; categoryId: number; tags: string[] }]
  'cover-uploaded': [payload: { bookId: number; picUrl: string }]
}>()

const currentBookId = computed(() => props.book?.id ?? loadedBookId ?? undefined)

function onCoverUploaded(picUrl: string) {
  const bookId = props.book?.id ?? loadedBookId
  if (bookId) emit('cover-uploaded', { bookId, picUrl })
}

const form = reactive({ bookName: '', bookDesc: '', workDirection: '', bookStatus: '0', categoryId: '', tagsText: '' })
let loadedBookId: number | null = null

watch(
  () => props.open,
  (open) => {
    if (!open || !props.book?.id) return
    // 每次打开都回填最新值；保存期间外部刷新了列表也不影响已打开的表单
    form.bookName = props.book.bookName ?? ''
    form.bookDesc = props.book.bookDesc ?? ''
    form.workDirection = props.book.workDirection?.trim() ?? ''
    form.bookStatus = props.book.bookStatus === 1 ? '1' : '0'
    form.categoryId = props.book.categoryId ? String(props.book.categoryId) : ''
    form.tagsText = formatTagsInput(props.book.tags)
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
    bookStatus: Number(form.bookStatus),
    categoryId: form.categoryId ? Number(form.categoryId) : 0,
    tags: parseTagsInput(form.tagsText),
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
      <fieldset>
        <legend class="mb-1.5 text-xs font-medium text-ink">连载状态</legend>
        <div class="flex gap-4">
          <label class="flex items-center gap-1.5 text-sm text-ink">
            <input v-model="form.bookStatus" type="radio" value="0" />
            连载中
          </label>
          <label class="flex items-center gap-1.5 text-sm text-ink">
            <input v-model="form.bookStatus" type="radio" value="1" />
            已完结
          </label>
        </div>
      </fieldset>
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
        <span class="mb-1.5 block text-xs font-medium text-ink">作品分类</span>
        <select
          v-model="form.categoryId"
          data-book-category
          class="h-9 w-full rounded-md border border-mist-line bg-paper-surface px-3 text-sm text-ink focus:border-ink-indigo/50 focus:outline-none focus:ring-2 focus:ring-ink-indigo/20"
        >
          <option value="">不分类</option>
          <option v-for="opt in categoryOptions" :key="opt.value" :value="opt.value">{{ opt.label }}</option>
        </select>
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
      <label class="block">
        <span class="mb-1.5 block text-xs font-medium text-ink">作品标签</span>
        <Input
          v-model="form.tagsText"
          placeholder="多个标签以逗号分隔，如 悬疑，都市（最多 10 个）"
          maxlength="210"
          data-book-tags
        />
      </label>
      <div>
        <span class="mb-1.5 block text-xs font-medium text-ink">封面</span>
        <BookCoverUpload :book-id="currentBookId" :pic-url="book?.picUrl" @uploaded="onCoverUploaded" />
      </div>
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
