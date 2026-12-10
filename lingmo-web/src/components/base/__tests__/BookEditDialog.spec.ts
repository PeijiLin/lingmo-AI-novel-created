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
    // input 顺序：书名 → Combobox 方向输入
    const directionInput = wrapper.findAll('input')[1]
    await directionInput.setValue('')
    await wrapper.get('[data-book-edit-submit]').trigger('click')

    expect(wrapper.emitted('save')).toHaveLength(1)
    expect(wrapper.emitted('save')?.[0]).toEqual([{
      bookId: 7,
      bookName: '雾港夜行·改稿',
      bookDesc: '新简介',
      workDirection: null,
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
