import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it } from 'vitest'
import ToastHost from '../ToastHost.vue'
import { toast, useToast } from '@/composables/useToast'

describe('ToastHost · 纸墨变体', () => {
  beforeEach(async () => {
    const { toasts, dismiss } = useToast()
    toasts.value.slice().forEach((item) => dismiss(item.id))
    await flushPromises()
  })

  it('成功提示是小印章', async () => {
    const wrapper = mount(ToastHost)
    toast.success('已保存')
    await flushPromises()
    const item = document.querySelector('[data-toast-variant="success"]')
    expect(item).not.toBeNull()
    expect(item?.querySelector('[data-seal]')).not.toBeNull()
    wrapper.unmount()
  })

  it('失败提示是墨点，警告提示是干笔', async () => {
    const wrapper = mount(ToastHost)
    toast.error('失败', '细节')
    toast.warning('注意')
    await flushPromises()
    expect(document.querySelector('[data-toast-variant="error"] [data-ink-dot]')).not.toBeNull()
    expect(document.querySelector('[data-toast-variant="warning"] [data-dry-brush]')).not.toBeNull()
    wrapper.unmount()
  })
})
