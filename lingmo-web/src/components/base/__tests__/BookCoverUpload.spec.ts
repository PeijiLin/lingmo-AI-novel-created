import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const booksApi = vi.hoisted(() => ({ uploadBookCover: vi.fn() }))
vi.mock('@/api/books', () => booksApi)

import BookCoverUpload from '../BookCoverUpload.vue'

function mountCover(picUrl?: string) {
  return mount(BookCoverUpload, { props: { bookId: 7, picUrl } })
}

async function pickFile(wrapper: ReturnType<typeof mountCover>, file: File) {
  const input = wrapper.get('input[type="file"]')
  Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
  await input.trigger('change')
  await flushPromises()
}

describe('BookCoverUpload · B1 封面上传', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    booksApi.uploadBookCover.mockResolvedValue('http://minio/bucket/new.png')
  })

  it('展示当前封面，无封面时给出引导文案', () => {
    const withCover = mountCover('http://minio/bucket/old.png')
    const img = withCover.find('img')
    expect(img.exists()).toBe(true)
    expect(img.attributes('src')).toBe('http://minio/bucket/old.png')
    withCover.unmount()

    const without = mountCover()
    expect(without.find('img').exists()).toBe(false)
    expect(without.text()).toContain('上传封面')
    without.unmount()
  })

  it('选中合法图片后调上传接口并发出 uploaded 新 URL', async () => {
    const wrapper = mountCover()
    const file = new File([new Uint8Array([137, 80, 78, 71])], 'cover.png', { type: 'image/png' })

    await pickFile(wrapper, file)

    expect(booksApi.uploadBookCover).toHaveBeenCalledExactlyOnceWith(7, file)
    expect(wrapper.emitted('uploaded')).toEqual([['http://minio/bucket/new.png']])
    wrapper.unmount()
  })

  it('超过 2MB 的文件被前端拦截且不调接口', async () => {
    const wrapper = mountCover()
    const file = new File([new Uint8Array(2 * 1024 * 1024 + 1)], 'big.png', { type: 'image/png' })

    await pickFile(wrapper, file)

    expect(booksApi.uploadBookCover).not.toHaveBeenCalled()
    expect(wrapper.get('[data-cover-error]').text()).toContain('2MB')
    expect(wrapper.emitted('uploaded')).toBeUndefined()
    wrapper.unmount()
  })

  it('非白名单格式被前端拦截且不调接口', async () => {
    const wrapper = mountCover()
    const file = new File([new Uint8Array([71, 73, 70])], 'anim.gif', { type: 'image/gif' })

    await pickFile(wrapper, file)

    expect(booksAllCalled()).toBe(false)
    expect(wrapper.get('[data-cover-error]').text()).toContain('jpg')
    wrapper.unmount()
  })

  function booksAllCalled() {
    return booksApi.uploadBookCover.mock.calls.length > 0
  }

  it('上传失败时展示错误且不发出 uploaded', async () => {
    booksApi.uploadBookCover.mockRejectedValue(new Error('封面大小不能超过 2MB'))
    const wrapper = mountCover()
    const file = new File([new Uint8Array([137, 80, 78, 71])], 'cover.png', { type: 'image/png' })

    await pickFile(wrapper, file)

    expect(wrapper.get('[data-cover-error]').text()).toContain('封面大小不能超过 2MB')
    expect(wrapper.emitted('uploaded')).toBeUndefined()
    wrapper.unmount()
  })
})
