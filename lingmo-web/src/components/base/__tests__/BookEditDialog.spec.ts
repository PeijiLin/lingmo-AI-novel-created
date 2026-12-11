import { mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import BookEditDialog from '../BookEditDialog.vue'
import type { BookInfoVo } from '@/api/types'

const DialogStub = {
  props: ['open'],
  template: '<section v-if="open"><slot /><slot name="footer" /></section>',
}

const book: BookInfoVo = {
  id: 7,
  bookName: '雾港夜行',
  bookDesc: '旧邮差的最后一封信',
  workDirection: '男频',
}

function mountDialog() {
  return mount(BookEditDialog, {
    props: { open: false, book, saving: false },
    global: { stubs: { Dialog: DialogStub } },
  })
}

describe('BookEditDialog · A2 编辑作品信息', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('打开时回填当前书名/方向/简介', async () => {
    const wrapper = mountDialog()
    await wrapper.setProps({ open: true })

    expect((wrapper.get('input[data-book-edit-name]').element as HTMLInputElement).value).toBe('雾港夜行')
    expect((wrapper.get('textarea[data-book-edit-desc]').element as HTMLTextAreaElement).value).toBe('旧邮差的最后一封信')
    wrapper.unmount()
  })

  it('修改后提交完整 payload：方向清空提交 null（表示不变更）', async () => {
    const wrapper = mountDialog()
    await wrapper.setProps({ open: true })

    await wrapper.get('input[data-book-edit-name]').setValue('雾港夜行·改稿')
    await wrapper.get('textarea[data-book-edit-desc]').setValue('新简介')
    // 方向输入：按占位文案定位（前面还有书名与连载状态单选，索引易漂移）
    const directionInput = wrapper.get('input[placeholder^="选择或输入自定义方向"]')
    await directionInput.setValue('')
    await wrapper.get('[data-book-edit-submit]').trigger('click')

    expect(wrapper.emitted('save')).toHaveLength(1)
    expect(wrapper.emitted('save')?.[0]).toEqual([{
      bookId: 7,
      bookName: '雾港夜行·改稿',
      bookDesc: '新简介',
      workDirection: null,
      bookStatus: 0,
      categoryId: 0,
      tags: [],
    }])
    wrapper.unmount()
  })

  it('方向保留时原样提交（非空字符串）', async () => {
    const wrapper = mountDialog()
    await wrapper.setProps({ open: true })
    await wrapper.get('[data-book-edit-submit]').trigger('click')

    expect(wrapper.emitted('save')?.[0]).toEqual([{
      bookId: 7,
      bookName: '雾港夜行',
      bookDesc: '旧邮差的最后一封信',
      workDirection: '男频',
      bookStatus: 0,
      categoryId: 0,
      tags: [],
    }])
    wrapper.unmount()
  })

  it('书名为空时提交按钮禁用，不发 save 事件', async () => {
    const wrapper = mountDialog()
    await wrapper.setProps({ open: true })

    await wrapper.get('input[data-book-edit-name]').setValue('   ')
    const submit = wrapper.get('[data-book-edit-submit]')
    expect((submit.element as HTMLButtonElement).disabled).toBe(true)
    await submit.trigger('click')
    expect(wrapper.emitted('save')).toBeUndefined()
    wrapper.unmount()
  })

  it('保存中禁用取消与提交，避免重复提交', async () => {
    const wrapper = mountDialog()
    await wrapper.setProps({ open: true, saving: true })

    expect((wrapper.get('[data-book-edit-submit]').element as HTMLButtonElement).disabled).toBe(true)
    wrapper.unmount()
  })

  it('完结标记回填已完结状态，提交时 bookStatus 为 1', async () => {
    const wrapper = mount(BookEditDialog, {
      props: { open: false, book: { ...book, bookStatus: 1 }, saving: false },
      global: { stubs: { Dialog: DialogStub } },
    })
    await wrapper.setProps({ open: true })

    expect((wrapper.get('input[type="radio"][value="1"]').element as HTMLInputElement).checked).toBe(true)
    await wrapper.get('[data-book-edit-submit]').trigger('click')

    expect(wrapper.emitted('save')?.[0]).toEqual([expect.objectContaining({ bookStatus: 1 })])
    wrapper.unmount()
  })

  it('切换到连载中后提交 bookStatus 为 0，缺省状态按连载处理', async () => {
    const wrapper = mount(BookEditDialog, {
      props: { open: false, book: { ...book, bookStatus: 1 }, saving: false },
      global: { stubs: { Dialog: DialogStub } },
    })
    await wrapper.setProps({ open: true })

    const radio0 = wrapper.get('input[type="radio"][value="0"]')
    ;(radio0.element as HTMLInputElement).checked = true
    await radio0.trigger('change')
    await wrapper.get('[data-book-edit-submit]').trigger('click')

    expect(wrapper.emitted('save')?.[0]).toEqual([expect.objectContaining({ bookStatus: 0 })])
    wrapper.unmount()
  })

  it('标签回填并以逗号串提交为数组，清空提交空数组', async () => {
    const wrapper = mount(BookEditDialog, {
      props: { open: false, book: { ...book, tags: ['悬疑', '都市'] }, saving: false },
      global: { stubs: { Dialog: DialogStub } },
    })
    await wrapper.setProps({ open: true })

    const tagInput = wrapper.get('input[data-book-tags]')
    expect((tagInput.element as HTMLInputElement).value).toContain('悬疑')
    await tagInput.setValue('仙侠， 热血,')
    await wrapper.get('[data-book-edit-submit]').trigger('click')
    expect(wrapper.emitted('save')?.[0]).toEqual([expect.objectContaining({ tags: ['仙侠', '热血'] })])

    await tagInput.setValue('')
    await wrapper.get('[data-book-edit-submit]').trigger('click')
    const saves = wrapper.emitted('save')!
    expect(saves[saves.length - 1]).toEqual([expect.objectContaining({ tags: [] })])
    wrapper.unmount()
  })

  it('分类回填当前 categoryId，切换分类后提交新 id', async () => {
    const wrapper = mount(BookEditDialog, {
      props: {
        open: false,
        book: { ...book, categoryId: 5 },
        saving: false,
        categoryOptions: [
          { label: '男频 · 玄幻', value: '5' },
          { label: '男频 · 悬疑', value: '21' },
        ],
      },
      global: { stubs: { Dialog: DialogStub } },
    })
    await wrapper.setProps({ open: true })

    const select = wrapper.get('select[data-book-category]')
    expect((select.element as HTMLSelectElement).value).toBe('5')
    await select.setValue('21')
    await wrapper.get('[data-book-edit-submit]').trigger('click')

    expect(wrapper.emitted('save')?.[0]).toEqual([expect.objectContaining({ categoryId: 21 })])
    wrapper.unmount()
  })

  it('未选分类时提交 categoryId 为 0（清空语义）', async () => {
    const wrapper = mount(BookEditDialog, {
      props: {
        open: false,
        book: { ...book, categoryId: 5 },
        saving: false,
        categoryOptions: [{ label: '男频 · 玄幻', value: '5' }],
      },
      global: { stubs: { Dialog: DialogStub } },
    })
    await wrapper.setProps({ open: true })

    await wrapper.get('select[data-book-category]').setValue('')
    await wrapper.get('[data-book-edit-submit]').trigger('click')

    expect(wrapper.emitted('save')?.[0]).toEqual([expect.objectContaining({ categoryId: 0 })])
    wrapper.unmount()
  })

  it('封面上传成功后向外发出 cover-uploaded（含 bookId 与新 URL）', async () => {
    const wrapper = mountDialog()
    await wrapper.setProps({ open: true })

    await wrapper.findComponent({ name: 'BookCoverUpload' }).vm.$emit('uploaded', 'http://minio/bucket/new.png')

    expect(wrapper.emitted('cover-uploaded')).toEqual([[{ bookId: 7, picUrl: 'http://minio/bucket/new.png' }]])
    wrapper.unmount()
  })

  it('未打开时回填不执行，重新打开取最新书籍数据', async () => {
    const wrapper = mountDialog()
    // 第一次打开回填
    await wrapper.setProps({ open: true })
    await wrapper.setProps({ open: false })
    // 外部列表刷新，书名已变化
    await wrapper.setProps({ book: { ...book, bookName: '外部改名' } })
    await wrapper.setProps({ open: true })

    expect((wrapper.get('input[data-book-edit-name]').element as HTMLInputElement).value).toBe('外部改名')
    wrapper.unmount()
  })
})
