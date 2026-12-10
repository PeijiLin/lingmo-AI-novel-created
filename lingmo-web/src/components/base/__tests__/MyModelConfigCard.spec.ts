import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const userApi = vi.hoisted(() => ({
  listMyModelConfigs: vi.fn(),
  saveMyModelConfig: vi.fn(),
  deleteMyModelConfig: vi.fn(),
  testMyModelConfig: vi.fn(),
}))
vi.mock('@/api/user', () => userApi)

vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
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

  it('删除已配档位恢复平台默认', async () => {
    const wrapper = await mountCard([configuredFast, unconfigured('STANDARD'), unconfigured('REFINED'), unconfigured('PRECISE')])
    await wrapper.findAll('[data-tier-delete="FAST"]')[0].trigger('click')
    await flushPromises()
    expect(userApi.deleteMyModelConfig).toHaveBeenCalledWith('FAST')
    wrapper.unmount()
  })
})
