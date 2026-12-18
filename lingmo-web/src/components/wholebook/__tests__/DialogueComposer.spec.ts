import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import DialogueComposer from '../DialogueComposer.vue'

describe('DialogueComposer · 对话输入框', () => {
  it('无待处理卡时禁用并提示', () => {
    const wrapper = mount(DialogueComposer, { props: { disabled: true } })
    const input = wrapper.find('[data-dialogue-input]')
    expect(input.attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('导演需要你决定时，这里会出现决策卡')
    expect(wrapper.find('[data-dialogue-send]').attributes('disabled')).toBeDefined()
  })

  it('Enter 发送并在成功后清空；Shift+Enter 不发送', async () => {
    const send = vi.fn().mockResolvedValue(true)
    const wrapper = mount(DialogueComposer, { props: { send } })
    const input = wrapper.find('[data-dialogue-input]')
    await input.setValue('第一行')
    await input.trigger('keydown', { key: 'Enter', shiftKey: true })
    expect(send).not.toHaveBeenCalled()

    await input.setValue('补充一句')
    await input.trigger('keydown', { key: 'Enter' })
    expect(send).toHaveBeenCalledWith('补充一句')
    await flush()
    expect((input.element as HTMLTextAreaElement).value).toBe('')
  })

  it('空白不发送，失败保留文本', async () => {
    const send = vi.fn().mockResolvedValue(false)
    const wrapper = mount(DialogueComposer, { props: { send } })
    const input = wrapper.find('[data-dialogue-input]')
    await input.setValue('   ')
    await input.trigger('keydown', { key: 'Enter' })
    expect(send).not.toHaveBeenCalled()

    await input.setValue('保留这段')
    await input.trigger('keydown', { key: 'Enter' })
    await flush()
    expect(send).toHaveBeenCalledWith('保留这段')
    expect((input.element as HTMLTextAreaElement).value).toBe('保留这段')
  })

  it('点击发送按钮同样触发发送', async () => {
    const send = vi.fn().mockResolvedValue(true)
    const wrapper = mount(DialogueComposer, { props: { send } })
    await wrapper.find('[data-dialogue-input]').setValue('点按钮')
    await wrapper.find('[data-dialogue-send]').trigger('click')
    expect(send).toHaveBeenCalledWith('点按钮')
  })
})

async function flush() {
  await Promise.resolve()
  await Promise.resolve()
}
