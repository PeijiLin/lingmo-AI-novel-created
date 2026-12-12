import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const authApi = vi.hoisted(() => ({
  applyPasswordReset: vi.fn(),
  getPasswordResetStatus: vi.fn(),
}))
const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
vi.mock('@/api/auth', () => authApi)
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))

import ForgotPasswordView from '../ForgotPasswordView.vue'

describe('ForgotPasswordView · T6 找回密码申请单', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    authApi.applyPasswordReset.mockResolvedValue({ requestNo: 'NO123456' })
    authApi.getPasswordResetStatus.mockResolvedValue({ status: 'PROCESSED' })
  })

  it('空白账号拦截不调接口', async () => {
    const wrapper = mount(ForgotPasswordView)
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(authApi.applyPasswordReset).not.toHaveBeenCalled()
    expect(toast.warning).toHaveBeenCalledWith('请填写账号')
    wrapper.unmount()
  })

  it('提交后展示申请编号与处理说明', async () => {
    const wrapper = mount(ForgotPasswordView)
    await wrapper.get('input[aria-label="账号"]').setValue('alice')
    await wrapper.get('input[aria-label="联系方式（选填）"]').setValue('qq12345')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(authApi.applyPasswordReset).toHaveBeenCalledWith({ username: 'alice', contact: 'qq12345' })
    expect(wrapper.text()).toContain('NO123456')
    expect(wrapper.text()).toContain('管理员处理后')
    wrapper.unmount()
  })

  it('凭编号查询状态显示已处理', async () => {
    const wrapper = mount(ForgotPasswordView)
    await wrapper.get('input[aria-label="查询编号"]').setValue('NO123456')
    await wrapper.findAll('button').find((b) => b.text().includes('查询状态'))!.trigger('click')
    await flushPromises()

    expect(authApi.getPasswordResetStatus).toHaveBeenCalledWith('NO123456')
    expect(wrapper.text()).toContain('已处理')
    wrapper.unmount()
  })
})
