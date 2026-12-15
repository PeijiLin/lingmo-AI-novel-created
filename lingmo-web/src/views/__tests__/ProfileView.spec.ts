import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const userApi = vi.hoisted(() => ({
  getMyProfile: vi.fn(),
  getMyAuthorProfile: vi.fn(),
  updateMyAuthorProfile: vi.fn(),
  updateMyProfile: vi.fn(),
  changeMyPassword: vi.fn(),
  uploadAvatar: vi.fn(),
  deleteMyAccount: vi.fn(),
}))
const toast = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
const auth = vi.hoisted(() => ({
  store: { userId: 6, username: 'alice' },
  logout: vi.fn(),
}))
const progressApi = vi.hoisted(() => ({ listMyBookProgress: vi.fn() }))
const booksApi = vi.hoisted(() => ({ listAuthorBooks: vi.fn() }))
vi.mock('@/api/user', () => userApi)
vi.mock('@/api/progress', () => progressApi)
vi.mock('@/api/books', () => booksApi)
vi.mock('@/composables/useToast', () => ({ useToast: () => toast }))
vi.mock('@/composables/useAuth', () => ({ useAuth: () => auth }))

import ProfileView from '../ProfileView.vue'

function mountProfile() {
  return mount(ProfileView, {
    global: {
      stubs: {
        AppShell: { template: '<div><slot /></div>' },
        RouterLink: {
          props: ['to'],
          template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
        },
        MyModelConfigCard: true,
        Dialog: {
          props: ['open'],
          template: '<section v-if="open"><slot /><slot name="footer" /></section>',
        },
      },
    },
  })
}

describe('ProfileView · A6 修改密码', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    progressApi.listMyBookProgress.mockResolvedValue([])
    booksApi.listAuthorBooks.mockResolvedValue([])
    userApi.getMyProfile.mockResolvedValue({ id: 6, username: 'alice', nickName: 'Alice' })
    userApi.getMyAuthorProfile.mockResolvedValue(null)
    userApi.changeMyPassword.mockResolvedValue(undefined)
    userApi.uploadAvatar.mockResolvedValue({ id: 6, username: 'alice', userPhoto: 'http://minio/bucket/me.jpg' })
    userApi.deleteMyAccount.mockResolvedValue(undefined)
  })

  async function openDialog(wrapper: ReturnType<typeof mountProfile>) {
    await flushPromises()
    const inputs = () => wrapper.findAll('input[type="password"]')
    expect(inputs()).toHaveLength(0)
    await wrapper.findAll('button').find((b) => b.text().includes('修改密码'))!.trigger('click')
    expect(inputs()).toHaveLength(3)
    return inputs
  }

  it('提交合法改密后提示成功并强制重新登录', async () => {
    const wrapper = mountProfile()
    const inputs = await openDialog(wrapper)

    await inputs()[0]!.setValue('OldPass123!')
    await inputs()[1]!.setValue('NewPass456!')
    await inputs()[2]!.setValue('NewPass456!')
    await wrapper.findAll('button').find((b) => b.text().includes('确认修改'))!.trigger('click')
    await flushPromises()

    expect(userApi.changeMyPassword).toHaveBeenCalledExactlyOnceWith({
      oldPassword: 'OldPass123!',
      newPassword: 'NewPass456!',
      checkPassword: 'NewPass456!',
    })
    expect(toast.success).toHaveBeenCalledWith('密码已修改，请重新登录', expect.anything())
    expect(auth.logout).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('旧密码错误时保留弹窗不登出并提示原因', async () => {
    userApi.changeMyPassword.mockRejectedValue(new Error('旧密码错误'))
    const wrapper = mountProfile()
    const inputs = await openDialog(wrapper)

    await inputs()[0]!.setValue('WrongPass123!')
    await inputs()[1]!.setValue('NewPass456!')
    await inputs()[2]!.setValue('NewPass456!')
    await wrapper.findAll('button').find((b) => b.text().includes('确认修改'))!.trigger('click')
    await flushPromises()

    expect(toast.error).toHaveBeenCalledWith('修改密码失败', '旧密码错误')
    expect(auth.logout).not.toHaveBeenCalled()
    expect(wrapper.findAll('input[type="password"]')).toHaveLength(3)
    wrapper.unmount()
  })

  it('选择合法头像后上传并刷新展示', async () => {
    const wrapper = mountProfile()
    await flushPromises()

    const file = new File([new Uint8Array([137, 80, 78, 71])], 'me.png', { type: 'image/png' })
    const input = wrapper.get('input[data-avatar-input]')
    Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
    await input.trigger('change')
    await flushPromises()

    expect(userApi.uploadAvatar).toHaveBeenCalledExactlyOnceWith(file)
    expect(wrapper.find('img[src="http://minio/bucket/me.jpg"]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('头像超过 2MB 时前端拦截不调接口', async () => {
    const wrapper = mountProfile()
    await flushPromises()

    const file = new File([new Uint8Array(2 * 1024 * 1024 + 1)], 'big.png', { type: 'image/png' })
    const input = wrapper.get('input[data-avatar-input]')
    Object.defineProperty(input.element, 'files', { value: [file], configurable: true })
    await input.trigger('change')
    await flushPromises()

    expect(userApi.uploadAvatar).not.toHaveBeenCalled()
    expect(toast.error).toHaveBeenCalledWith('头像上传失败', '头像大小不能超过 2MB')
    wrapper.unmount()
  })

  it('注销账号输入当前密码确认后调接口并登出', async () => {
    const wrapper = mountProfile()
    await flushPromises()

    await wrapper.get('[data-delete-account-open]').trigger('click')
    await wrapper.get('input[data-delete-password]').setValue('OldPass123!')
    await wrapper.get('[data-confirm-delete-account]').trigger('click')
    await flushPromises()

    expect(userApi.deleteMyAccount).toHaveBeenCalledExactlyOnceWith('OldPass123!')
    expect(auth.logout).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('注销密码错误时保留弹窗不登出', async () => {
    userApi.deleteMyAccount.mockRejectedValue(new Error('当前密码错误'))
    const wrapper = mountProfile()
    await flushPromises()

    await wrapper.get('[data-delete-account-open]').trigger('click')
    await wrapper.get('input[data-delete-password]').setValue('WrongPass!')
    await wrapper.get('[data-confirm-delete-account]').trigger('click')
    await flushPromises()

    expect(toast.error).toHaveBeenCalledWith('注销失败', '当前密码错误')
    expect(auth.logout).not.toHaveBeenCalled()
    expect(wrapper.find('[data-confirm-delete-account]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('新密码过短时前端拦截不调接口', async () => {
    const wrapper = mountProfile()
    const inputs = await openDialog(wrapper)

    await inputs()[0]!.setValue('OldPass123!')
    await inputs()[1]!.setValue('短5位')
    await inputs()[2]!.setValue('短5位')
    await wrapper.findAll('button').find((b) => b.text().includes('确认修改'))!.trigger('click')
    await flushPromises()

    expect(userApi.changeMyPassword).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('新密码长度须为 6-64 位')
    wrapper.unmount()
  })

  it('在读之书按合并口径计数（云端未读完 + 本地独有，已读完不计）', async () => {
    localStorage.setItem('guest:novel_read_progress', JSON.stringify({
      '9:91': { chapterId: 91, scrollY: 0, updatedAt: 100 },
    }))
    progressApi.listMyBookProgress.mockResolvedValue([
      { bookId: 6, chapterId: 31, finishedAt: null, updatedAt: 200 },
      { bookId: 7, chapterId: 41, finishedAt: 150, updatedAt: 300 },
    ])
    const wrapper = mountProfile()
    await flushPromises()
    const label = wrapper.findAll('p').find((p) => p.text() === '在读之书')
    expect(label).toBeTruthy()
    // 云端在读(6) + 本地独有(9) = 2；已读完(7)不计
    expect(label!.element.parentElement?.textContent).toContain('2在读之书')
    wrapper.unmount()
  })

  it('余额区给出充值未开放说明与成本账本入口；邀请码带说明文案', async () => {
    booksApi.listAuthorBooks.mockResolvedValue([{ id: 9, bookName: '墨卷' }])
    userApi.getMyAuthorProfile.mockResolvedValue({ penName: '执墨君', inviteCode: 'ABC123XYZ' })
    const wrapper = mountProfile()
    await flushPromises()
    await flushPromises()

    expect(wrapper.text()).toContain('充值未开放')
    const costLink = wrapper.find('a[href="/governance/9"]')
    expect(costLink.exists()).toBe(true)
    expect(costLink.text()).toContain('查看成本账本')
    expect(wrapper.text()).toContain('即将开放')
    wrapper.unmount()
  })
})
