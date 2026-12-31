import { describe, expect, it, vi } from 'vitest'
import { mount } from '@vue/test-utils'
import { ref } from 'vue'
import RunStartForm from '../RunStartForm.vue'

const autonomousEnabled = ref(true)
const createRun = vi.fn()

vi.mock('@/composables/useWholeBookStore', () => ({
  useWholeBook: () => ({
    runBusy: ref(null),
    autonomousEnabled,
    createRun,
  }),
}))

describe('RunStartForm · 自主导演开关感知', () => {
  it('后端未开启自主导演时禁用自主导演选项并保持工作流提交', async () => {
    autonomousEnabled.value = false
    createRun.mockReset()
    const wrapper = mount(RunStartForm)

    const autonomousInput = wrapper.get('[data-execution-mode-autonomous]')
    expect(autonomousInput.attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('当前环境未开启')

    await wrapper.get('[data-create-run]').trigger('click')
    expect(createRun).toHaveBeenCalledWith({
      trialEnabled: true,
      executionMode: 'WORKFLOW',
      mode: 'STANDARD',
    })
    wrapper.unmount()
  })

  it('后端开启自主导演时可选择自主导演并提交 AUTONOMOUS', async () => {
    autonomousEnabled.value = true
    createRun.mockReset()
    const wrapper = mount(RunStartForm)

    const autonomousInput = wrapper.get('[data-execution-mode-autonomous]')
    expect(autonomousInput.attributes('disabled')).toBeUndefined()
    await autonomousInput.setValue(true)
    await wrapper.get('[data-create-run]').trigger('click')

    expect(createRun).toHaveBeenCalledWith({
      trialEnabled: true,
      executionMode: 'AUTONOMOUS',
      mode: 'STANDARD',
    })
    wrapper.unmount()
  })
})
