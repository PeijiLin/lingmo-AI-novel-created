import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const userApi = vi.hoisted(() => ({
  listMyModelConfigs: vi.fn(),
  getMyModelStatus: vi.fn(),
  saveMyModelConfig: vi.fn(),
  deleteMyModelConfig: vi.fn(),
  testMyModelConfig: vi.fn(),
}))
vi.mock('@/api/user', () => userApi)

const toastSpies = vi.hoisted(() => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }))
vi.mock('@/composables/useToast', () => ({
  useToast: () => toastSpies,
}))

import MyModelConfigCard from '../MyModelConfigCard.vue'
import type { UserModelConfigVo } from '@/api/types'

const unconfigured = (tier: UserModelConfigVo['tier']): UserModelConfigVo => ({ tier, configured: false })
const configuredFast: UserModelConfigVo = {
  tier: 'FAST',
  configured: true,
  baseUrl: 'https://api.deepseek.com',
  apiKeyMasked: '••••7777',
  model: 'deepseek-chat',
  enabled: true,
  version: 2,
}

async function mountCard(list: UserModelConfigVo[]) {
  userApi.listMyModelConfigs.mockResolvedValue(list)
  const wrapper = mount(MyModelConfigCard, {
    global: {
      stubs: {
        Dialog: {
          props: ['open', 'title', 'description'],
          template: '<div v-if="open"><slot /><slot name="footer" /></div>',
        },
      },
    },
  })
  await flushPromises()
  return wrapper
}

function buttonByText(wrapper: ReturnType<typeof mount>, text: string) {
  return wrapper.findAll('button').find((b) => b.text().includes(text))
}

describe('MyModelConfigCard · 四档模型配置', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    // DEF-03：能力状态预检默认放行（专项用例单独覆盖未启用拦截）
    userApi.getMyModelStatus.mockResolvedValue({ selfConfigEnabled: true, allowLoopback: true })
    userApi.saveMyModelConfig.mockResolvedValue(configuredFast)
    userApi.deleteMyModelConfig.mockResolvedValue(undefined)
    userApi.testMyModelConfig.mockResolvedValue({ ok: true, latencyMs: 120, message: '连接成功' })
  })

  it('渲染四档与配置状态（已配显示模型与掩码，未配显示平台默认）', async () => {
    const wrapper = await mountCard([configuredFast, unconfigured('STANDARD'), unconfigured('REFINED'), unconfigured('PRECISE')])
    const text = wrapper.text()
    expect(text).toContain('FAST')
    expect(text).toContain('PRECISE')
    expect(text).toContain('deepseek-chat')
    expect(text).toContain('••••7777')
    expect(text).toContain('平台默认')
    wrapper.unmount()
  })

  it('保存新档位时提交地址、Key 与模型', async () => {
    const wrapper = await mountCard([unconfigured('FAST'), unconfigured('STANDARD'), unconfigured('REFINED'), unconfigured('PRECISE')])
    const open = wrapper.findAll('button').find((b) => b.text().includes('配置') && b.classes().length >= 0)
    // 点开第一档（FAST）的配置入口
    await wrapper.findAll('[data-tier-config="FAST"]')[0].trigger('click')
    await wrapper.find('[aria-label="接口地址"]').setValue('https://api.example.com/v1')
    await wrapper.find('[aria-label="API Key"]').setValue('sk-new-key')
    await wrapper.find('[aria-label="模型名"]').setValue('some-model')
    await buttonByText(wrapper, '保存')!.trigger('click')
    await flushPromises()
    expect(userApi.saveMyModelConfig).toHaveBeenCalledWith('FAST', {
      baseUrl: 'https://api.example.com/v1',
      apiKey: 'sk-new-key',
      model: 'some-model',
    })
    expect(open).toBeTruthy()
    wrapper.unmount()
  })

  it('编辑已配档位留空 Key 时不提交 Key（服务端保持已存）', async () => {
    const wrapper = await mountCard([configuredFast, unconfigured('STANDARD'), unconfigured('REFINED'), unconfigured('PRECISE')])
    await wrapper.findAll('[data-tier-config="FAST"]')[0].trigger('click')
    // 只改模型，Key 留空
    await wrapper.find('[aria-label="模型名"]').setValue('deepseek-v2')
    await buttonByText(wrapper, '保存')!.trigger('click')
    await flushPromises()
    const call = userApi.saveMyModelConfig.mock.calls.at(-1)
    expect(call?.[0]).toBe('FAST')
    expect(call?.[1].apiKey).toBeUndefined()
    expect(call?.[1].model).toBe('deepseek-v2')
    wrapper.unmount()
  })

  it('测试连接提交草稿并展示成功延迟', async () => {
    const wrapper = await mountCard([unconfigured('FAST'), unconfigured('STANDARD'), unconfigured('REFINED'), unconfigured('PRECISE')])
    await wrapper.findAll('[data-tier-config="PRECISE"]')[0].trigger('click')
    await wrapper.find('[aria-label="接口地址"]').setValue('https://api.example.com/v1')
    await wrapper.find('[aria-label="API Key"]').setValue('sk-draft')
    await wrapper.find('[aria-label="模型名"]').setValue('m-draft')
    await buttonByText(wrapper, '测试连接')!.trigger('click')
    await flushPromises()
    expect(userApi.testMyModelConfig).toHaveBeenCalledWith({
      tier: 'PRECISE',
      baseUrl: 'https://api.example.com/v1',
      apiKey: 'sk-draft',
      model: 'm-draft',
    })
    expect(wrapper.text()).toContain('连接成功')
    expect(wrapper.text()).toContain('120')
    wrapper.unmount()
  })

  it('加载失败时显示状态未知而非伪装成平台默认，并可重试恢复', async () => {
    userApi.listMyModelConfigs.mockRejectedValueOnce(new Error('系统异常，请稍后重试'))
    const wrapper = mount(MyModelConfigCard, {
      global: {
        stubs: {
          Dialog: {
            props: ['open', 'title', 'description'],
            template: '<div v-if="open"><slot /><slot name="footer" /></div>',
          },
        },
      },
    })
    await flushPromises()
    expect(wrapper.text()).toContain('状态未知')
    // 档位行（含平台默认徽标）不应在加载失败时渲染；以行内描述文案唯一判定
    expect(wrapper.text()).not.toContain('单链路直写')
    // 重试：第二次请求成功后档位行恢复（未配档位此时合法地显示平台默认）
    userApi.listMyModelConfigs.mockResolvedValueOnce([
      unconfigured('FAST'), unconfigured('STANDARD'), unconfigured('REFINED'), unconfigured('PRECISE'),
    ])
    await buttonByText(wrapper, '重试')!.trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('单链路直写')
    expect(wrapper.text()).not.toContain('状态未知')
    wrapper.unmount()
  })

  it('双实例并发挂载时共享在途请求且只提示一次加载失败（审计双 toast 路径）', async () => {
    let rejectList: (e: Error) => void = () => {}
    userApi.listMyModelConfigs.mockImplementation(
      () => new Promise<UserModelConfigVo[]>((_res, rej) => { rejectList = rej }),
    )
    const stubs = {
      Dialog: {
        props: ['open', 'title', 'description'],
        template: '<div v-if="open"><slot /><slot name="footer" /></div>',
      },
    }
    const a = mount(MyModelConfigCard, { global: { stubs } })
    const b = mount(MyModelConfigCard, { global: { stubs } })
    rejectList(new Error('系统异常，请稍后重试'))
    await flushPromises()
    expect(userApi.listMyModelConfigs).toHaveBeenCalledTimes(1)
    const loadFailToasts = toastSpies.error.mock.calls.filter((c) => String(c[0]).includes('模型配置加载失败'))
    expect(loadFailToasts).toHaveLength(1)
    expect(a.text()).toContain('状态未知')
    expect(b.text()).toContain('状态未知')
    a.unmount()
    b.unmount()
  })

  it('删除已配档位恢复平台默认', async () => {
    const wrapper = await mountCard([configuredFast, unconfigured('STANDARD'), unconfigured('REFINED'), unconfigured('PRECISE')])
    await wrapper.findAll('[data-tier-delete="FAST"]')[0].trigger('click')
    await flushPromises()
    expect(userApi.deleteMyModelConfig).toHaveBeenCalledWith('FAST')
    wrapper.unmount()
  })

  it('DEF-03：功能未启用时点配置被预检拦截，不打开弹窗', async () => {
    userApi.getMyModelStatus.mockResolvedValue({ selfConfigEnabled: false, allowLoopback: false })
    const wrapper = await mountCard([
      configuredFast,
      unconfigured('STANDARD'),
      unconfigured('REFINED'),
      unconfigured('PRECISE'),
    ])
    await wrapper.findAll('[data-tier-config="FAST"]')[0].trigger('click')
    await flushPromises()
    const warnToasts = toastSpies.warning.mock.calls.filter((c) => String(c[0]).includes('自配模型未启用'))
    expect(warnToasts.length).toBeGreaterThan(0)
    // 弹窗不应打开（Dialog 打开才会渲染出 API Key 输入框）
    expect(wrapper.find('[aria-label="API Key"]').exists()).toBe(false)
    wrapper.unmount()
  })
})
