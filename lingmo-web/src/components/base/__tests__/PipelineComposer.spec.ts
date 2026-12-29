import { mount } from '@vue/test-utils'
import { defineComponent, ref } from 'vue'
import { describe, expect, it, vi } from 'vitest'
import type { CreationMode } from '@/api/types'
import type { AiAction, RunChannel } from '@/composables/useAiCreation'
import PipelineComposer from '../PipelineComposer.vue'
import { Badge, Tabs, TabsPane, Textarea } from '@/components/ui'

interface HarnessOptions {
  mode?: CreationMode
  maxRewriteRounds?: string
  channel?: RunChannel
  action?: AiAction
  targetWordCount?: string
  pov?: string
  directive?: string
  running?: boolean
  hasSelection?: boolean
  selectionLength?: number
  hitlActive?: boolean
}

function mountComposer(options: HarnessOptions = {}) {
  const onSubmit = vi.fn()
  const onAbort = vi.fn()
  const mode = ref<CreationMode>(options.mode ?? 'STANDARD')
  const maxRewriteRounds = ref(options.maxRewriteRounds ?? '2')
  const channel = ref<RunChannel>(options.channel ?? 'sync')
  const action = ref<AiAction>(options.action ?? '续写')
  const targetWordCount = ref(options.targetWordCount ?? '')
  const pov = ref(options.pov ?? '')
  const directive = ref(options.directive ?? '')

  const Wrapper = defineComponent({
    components: { PipelineComposer },
    setup() {
      return {
        mode,
        maxRewriteRounds,
        channel,
        action,
        targetWordCount,
        pov,
        directive,
        onSubmit,
        onAbort,
        running: options.running ?? false,
        hasSelection: options.hasSelection ?? false,
        selectionLength: options.selectionLength,
        hitlActive: options.hitlActive ?? false,
      }
    },
    template: `
      <PipelineComposer
        v-model:mode="mode"
        v-model:max-rewrite-rounds="maxRewriteRounds"
        v-model:channel="channel"
        v-model:action="action"
        v-model:target-word-count="targetWordCount"
        v-model:pov="pov"
        v-model:directive="directive"
        :running="running"
        :has-selection="hasSelection"
        :selection-length="selectionLength"
        :hitl-active="hitlActive"
        @submit="onSubmit"
        @abort="onAbort"
      />
    `,
  })

  const wrapper = mount(Wrapper)
  return {
    wrapper,
    onSubmit,
    onAbort,
    state: { mode, maxRewriteRounds, channel, action, targetWordCount, pov, directive },
  }
}

describe('PipelineComposer', () => {
  it('默认折叠档位/重写轮数/通道配置，点击档位 chip 后可展开并更新参数', async () => {
    const { wrapper, state } = mountComposer({ mode: 'STANDARD', maxRewriteRounds: '2', channel: 'sync' })

    expect(wrapper.find('[data-composer-tier-popover]').exists()).toBe(false)
    const chip = wrapper.get('[data-composer-tier-chip]')
    expect(chip.text()).toContain('稳稿')
    expect(chip.text()).toContain('2轮')
    expect(chip.attributes('aria-expanded')).toBe('false')

    await chip.trigger('click')
    expect(chip.attributes('aria-expanded')).toBe('true')
    const popover = wrapper.get('[data-composer-tier-popover]')

    // 切换四档模式
    await popover.get('[data-mode-option="REFINED"]').trigger('click')
    expect(state.mode.value).toBe('REFINED')

    // 切换重写轮数
    const roundsSelect = popover.findComponent({ name: 'Select' })
    roundsSelect.vm.$emit('update:modelValue', '3')
    await wrapper.vm.$nextTick()
    expect(state.maxRewriteRounds.value).toBe('3')

    // 切换通道（流式 -> 整章任务）
    await popover.get('input[type="radio"][value="async"]').setValue(true)
    expect(state.channel.value).toBe('async')
    expect(chip.text()).toContain('精修')
    expect(chip.text()).toContain('3轮')

    // 再次点击收起
    await chip.trigger('click')
    expect(wrapper.find('[data-composer-tier-popover]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('字数与视角以紧凑 chip 按需展开，不常驻占用表单行', async () => {
    const { wrapper, state } = mountComposer()

    expect(wrapper.find('[data-composer-words-popover]').exists()).toBe(false)
    expect(wrapper.find('[data-composer-pov-popover]').exists()).toBe(false)

    await wrapper.get('[data-composer-words-chip]').trigger('click')
    await wrapper.get('[data-composer-words-input]').setValue('3200')
    expect(state.targetWordCount.value).toBe('3200')
    expect(wrapper.get('[data-composer-words-chip]').text()).toContain('3200 字')

    await wrapper.get('[data-composer-pov-chip]').trigger('click')
    expect(wrapper.find('[data-composer-words-popover]').exists()).toBe(false)
    await wrapper.get('[data-composer-pov-input]').setValue('第三人称限知')
    expect(state.pov.value).toBe('第三人称限知')
    expect(wrapper.get('[data-composer-pov-chip]').text()).toContain('第三人称限知')
    wrapper.unmount()
  })

  it('浮层打开时按 Escape 仅关闭浮层并阻止冒泡；浮层关闭时 Escape 正常冒泡给外层 Sheet', async () => {
    const parentEscape = vi.fn()
    const Wrapper = defineComponent({
      components: { PipelineComposer },
      setup() {
        return {
          mode: ref<CreationMode>('STANDARD'),
          maxRewriteRounds: ref('2'),
          channel: ref<RunChannel>('sync'),
          action: ref<AiAction>('续写'),
          targetWordCount: ref(''),
          pov: ref(''),
          directive: ref(''),
          parentEscape,
        }
      },
      template: `
        <div @keydown.escape="parentEscape">
          <PipelineComposer
            v-model:mode="mode"
            v-model:max-rewrite-rounds="maxRewriteRounds"
            v-model:channel="channel"
            v-model:action="action"
            v-model:target-word-count="targetWordCount"
            v-model:pov="pov"
            v-model:directive="directive"
            :running="false"
            :has-selection="false"
          />
        </div>
      `,
    })
    const wrapper = mount(Wrapper)

    await wrapper.get('[data-composer-words-chip]').trigger('click')
    expect(wrapper.find('[data-composer-words-popover]').exists()).toBe(true)
    await wrapper.get('[data-composer-words-input]').trigger('keydown', { key: 'Escape' })
    expect(wrapper.find('[data-composer-words-popover]').exists()).toBe(false)
    expect(parentEscape).not.toHaveBeenCalled()

    await wrapper.get('[data-composer-tier-chip]').trigger('click')
    await wrapper.get('[data-composer-tier-popover]').trigger('keydown', { key: 'Escape' })
    expect(wrapper.find('[data-composer-tier-popover]').exists()).toBe(false)
    expect(parentEscape).not.toHaveBeenCalled()

    await wrapper.get('[data-pipeline-directive]').trigger('keydown', { key: 'Escape' })
    expect(parentEscape).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('指令为空时仍允许一键提交续写/润色/审校', async () => {
    const { wrapper, onSubmit, state } = mountComposer({ action: '续写', directive: '' })

    await wrapper.get('[data-composer-submit]').trigger('click')
    expect(onSubmit).toHaveBeenCalledTimes(1)
    expect(state.action.value).toBe('续写')
    wrapper.unmount()
  })

  it('有选区时润色 pill 高亮显示已选字数', () => {
    const { wrapper } = mountComposer({ hasSelection: true, selectionLength: 128 })
    expect(wrapper.get('[data-composer-action="润色"]').text()).toContain('润色 · 已选 128 字')
    wrapper.unmount()
  })

  it('在 REFINED + 审校下输入指令提交时，完整保留 mode 与 action（不被重置为 STANDARD）', async () => {
    const { wrapper, onSubmit, state } = mountComposer({
      mode: 'REFINED',
      maxRewriteRounds: '3',
      action: '审校',
    })

    await wrapper.get('[data-pipeline-directive]').setValue('让主角先隐忍')
    await wrapper.get('[data-composer-submit]').trigger('click')

    expect(onSubmit).toHaveBeenCalledTimes(1)
    expect(state.mode.value).toBe('REFINED')
    expect(state.maxRewriteRounds.value).toBe('3')
    expect(state.action.value).toBe('审校')
    expect(state.directive.value).toBe('让主角先隐忍')
    wrapper.unmount()
  })

  it('Enter 提交指令，Shift+Enter 换行不提交，IME 合成中 Enter 不提交', async () => {
    const { wrapper, onSubmit } = mountComposer({ action: '续写' })
    const input = wrapper.get('[data-pipeline-directive]')

    await input.trigger('keydown', { key: 'Enter', shiftKey: true })
    expect(onSubmit).not.toHaveBeenCalled()

    await input.trigger('keydown', { key: 'Enter', isComposing: true })
    expect(onSubmit).not.toHaveBeenCalled()

    await input.trigger('keydown', { key: 'Enter', shiftKey: false, isComposing: false })
    expect(onSubmit).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('hitlActive 为 true 时显示上下文提示胶囊，running 为 true 时切换为「停止生成」并发出 abort', async () => {
    const { wrapper, onAbort } = mountComposer({ hitlActive: true, running: true })

    expect(wrapper.get('[data-composer-hitl-hint]').text()).toContain('当前输入将作为本轮审校修订指令')
    const abortBtn = wrapper.get('[data-composer-abort]')
    expect(abortBtn.text()).toContain('停止生成')
    expect(wrapper.find('[data-composer-submit]').exists()).toBe(false)

    await abortBtn.trigger('click')
    expect(onAbort).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('ui 组件通过 cn() 合并外部 class，消除 Tailwind v4 基础类冲突', () => {
    const textarea = mount(Textarea, {
      props: { class: 'resize-none px-1.5 py-1 leading-5' },
    })
    expect(textarea.classes()).toContain('resize-none')
    expect(textarea.classes()).toContain('px-1.5')
    expect(textarea.classes()).toContain('py-1')
    expect(textarea.classes()).toContain('leading-5')
    expect(textarea.classes()).not.toContain('resize-y')
    expect(textarea.classes()).not.toContain('px-3')
    expect(textarea.classes()).not.toContain('py-2')
    expect(textarea.classes()).not.toContain('leading-relaxed')
    textarea.unmount()

    const badge = mount(Badge, {
      props: { variant: 'outline', class: 'border-cinnabar-line text-cinnabar' },
      slots: { default: '2' },
    })
    expect(badge.classes()).toContain('text-cinnabar')
    expect(badge.classes()).not.toContain('text-ink-secondary')
    expect(badge.classes()).toContain('border-cinnabar-line')
    expect(badge.classes()).not.toContain('border-mist-line')
    badge.unmount()

    const tabs = mount(
      defineComponent({
        components: { Tabs, TabsPane },
        template: '<Tabs model-value="a"><TabsPane value="a" class="mt-0">内容</TabsPane></Tabs>',
      }),
    )
    const pane = tabs.find('[role="tabpanel"]')
    expect(pane.classes()).toContain('mt-0')
    expect(pane.classes()).not.toContain('mt-3')
    tabs.unmount()
  })
})
