import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const toast = vi.hoisted(() => ({ success: vi.fn(), warning: vi.fn(), error: vi.fn() }))
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))

import ChapterCreateDialog from '../ChapterCreateDialog.vue'

const DialogStub = {
  props: ['open'],
  template: '<section v-if="open"><slot /><slot name="footer" /></section>',
}

function mountDialog() {
  return mount(ChapterCreateDialog, {
    props: { open: false, bookId: 1, bookName: '测试作品', nextNumber: 2, creating: false },
    global: { stubs: { Dialog: DialogStub } },
  })
}

function findButton(wrapper: ReturnType<typeof mountDialog>, text: string) {
  const button = wrapper.findAll('button').find((item) => item.text().includes(text))
  if (!button) throw new Error(`找不到按钮：${text}`)
  return button
}

describe('ChapterCreateDialog · AI 结果可保存可复制', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText: vi.fn().mockResolvedValue(undefined) },
      configurable: true,
    })
  })

  it('提交创建后不重置表单：创建失败时可保留 AI 内容重试', async () => {
    const wrapper = mountDialog()
    await wrapper.setProps({ open: true })
    await flushPromises()

    await wrapper.get('input').setValue('自定义章名')
    const areas = wrapper.findAll('textarea')
    await areas[0].setValue('本章简介')
    await areas[1].setValue('AI 生成的正文内容')

    await findButton(wrapper, '直接创建').trigger('click')
    await flushPromises()

    expect(wrapper.emitted('create')).toHaveLength(1)
    expect((wrapper.get('input').element as HTMLInputElement).value).toBe('自定义章名')
    expect((wrapper.findAll('textarea')[1].element as HTMLTextAreaElement).value).toBe('AI 生成的正文内容')
  })

  it('复制全文包含章名、简介与正文', async () => {
    const wrapper = mountDialog()
    await wrapper.setProps({ open: true })
    await flushPromises()

    await wrapper.get('input').setValue('第二章')
    const areas = wrapper.findAll('textarea')
    await areas[0].setValue('简介')
    await areas[1].setValue('正文')

    await findButton(wrapper, '复制全文').trigger('click')
    await flushPromises()

    expect(navigator.clipboard.writeText).toHaveBeenCalledExactlyOnceWith('第二章\n\n简介\n\n正文')
    expect(toast.success).toHaveBeenCalledWith('章名、简介与正文已复制')
  })

  it('复制正文只复制正文，空正文给出提示', async () => {
    const wrapper = mountDialog()
    await wrapper.setProps({ open: true })
    await flushPromises()

    await findButton(wrapper, '复制正文').trigger('click')
    await flushPromises()
    expect(navigator.clipboard.writeText).not.toHaveBeenCalled()
    expect(toast.warning).toHaveBeenCalledWith('复制失败', '请手动选中文本复制')

    await wrapper.findAll('textarea')[1].setValue('只有正文')
    await findButton(wrapper, '复制正文').trigger('click')
    await flushPromises()
    expect(navigator.clipboard.writeText).toHaveBeenCalledWith('只有正文')
    expect(toast.success).toHaveBeenCalledWith('正文已复制')
  })
})
