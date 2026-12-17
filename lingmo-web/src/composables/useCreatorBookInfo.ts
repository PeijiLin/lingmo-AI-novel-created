/**
 * 创作台作品信息（从 CreatorView 抽出，控行数 ≤500）：
 * 加载作品/正典页数/分类候选，以及编辑作品与封面上传回写。
 */
import { ref } from 'vue'
import { getBookInfo, listCategories, updateBook } from '@/api/books'
import { listWikiPages } from '@/api/wiki'
import { toCategorySelectOptions } from '@/utils/categoryOptions'
import type { BookInfoVo } from '@/api/types'
import type { useToast } from '@/composables/useToast'

type Toast = ReturnType<typeof useToast>

export function useCreatorBookInfo(bookId: number, toast: Toast) {
  const book = ref<BookInfoVo | null>(null)
  const canonPageCount = ref(0)
  /** 编辑作品弹窗的分类候选（B3）：与工作台同源拉取，失败时为空（不影响其余编辑） */
  const editCategoryOptions = ref<Array<{ label: string; value: string }>>([])

  async function loadBook() {
    try {
      const [info, pages, categoryGroups] = await Promise.all([
        getBookInfo(bookId),
        listWikiPages(bookId).catch(() => []),
        listCategories().catch(() => null),
      ])
      book.value = info
      editCategoryOptions.value = toCategorySelectOptions(categoryGroups)
      canonPageCount.value = pages.length
    } catch (err) {
      toast.error('作品信息加载失败', err instanceof Error ? err.message : undefined)
    }
  }

  /* ---------------- 编辑作品信息（A2，入口在顶栏「更多」菜单） ---------------- */

  const bookEditOpen = ref(false)
  const bookEditSaving = ref(false)

  async function handleBookEditSave(payload: {
    bookId: number
    bookName: string
    bookDesc: string
    workDirection: string | null
    bookStatus: number
    categoryId: number
    tags: string[]
  }) {
    bookEditSaving.value = true
    try {
      const updated = await updateBook(payload)
      if (updated) book.value = { ...book.value, ...updated }
      bookEditOpen.value = false
      toast.success('作品信息已更新')
    } catch (err) {
      toast.error('更新失败', err instanceof Error ? err.message : undefined)
    } finally {
      bookEditSaving.value = false
    }
  }

  /** 封面上传成功（B1）：联动顶栏书籍对象的 picUrl，弹窗不关闭 */
  function handleCoverUploaded(payload: { bookId: number; picUrl: string }) {
    if (book.value && payload.bookId === book.value.id) {
      book.value = { ...book.value, picUrl: payload.picUrl }
    }
    toast.success('封面已更新')
  }

  return {
    book,
    canonPageCount,
    editCategoryOptions,
    loadBook,
    bookEditOpen,
    bookEditSaving,
    handleBookEditSave,
    handleCoverUploaded,
  }
}
