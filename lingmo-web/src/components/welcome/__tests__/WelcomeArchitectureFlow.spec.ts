import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import WelcomeArchitectureFlow from '../WelcomeArchitectureFlow.vue'
import WelcomeFeatureBento from '../WelcomeFeatureBento.vue'

const ALL_NODES = ['intent', 'planner', 'writer', 'critic', 'polisher'] as const

function readNodeStates(wrapper: ReturnType<typeof mount>) {
  return Object.fromEntries(
    ALL_NODES.map((id) => [
      id,
      wrapper.get(`[data-arch-node="${id}"]`).attributes('data-active'),
    ]),
  )
}

describe('WelcomeArchitectureFlow · 多智能体架构动态流程图', () => {
  it('默认进入 REFINED 模式，五节点全亮且无双稿徽标，并渲染双底座总线', () => {
    const wrapper = mount(WelcomeArchitectureFlow)

    const root = wrapper.get('[data-architecture-flow]')
    expect(root.attributes('data-active-mode')).toBe('REFINED')

    expect(readNodeStates(wrapper)).toEqual({
      intent: 'true',
      planner: 'true',
      writer: 'true',
      critic: 'true',
      polisher: 'true',
    })

    expect(wrapper.find('[data-arch-dual-draft]').exists()).toBe(false)

    const text = wrapper.text()
    expect(text).toContain('Wiki')
    expect(text).toContain('pgvector RAG')
    expect(text).toContain('世界观规则台账')
    expect(text).toContain('意图与门控')

    wrapper.unmount()
  })

  it('通过 SegmentedControl 切换 FAST / STANDARD / PRECISE / REFINED 准确映射拓扑', async () => {
    const wrapper = mount(WelcomeArchitectureFlow)
    const root = wrapper.get('[data-architecture-flow]')

    // FAST：仅意图与门控 + Writer
    await wrapper.get('[data-arch-mode-fast]').trigger('click')
    expect(root.attributes('data-active-mode')).toBe('FAST')
    expect(readNodeStates(wrapper)).toEqual({
      intent: 'true',
      planner: 'false',
      writer: 'true',
      critic: 'false',
      polisher: 'false',
    })
    expect(wrapper.find('[data-arch-dual-draft]').exists()).toBe(false)

    // 跳过节点仅用虚线边框/底色区分，不得施加 opacity-80 降低 AA 对比度
    for (const skippedId of ['planner', 'critic', 'polisher'] as const) {
      const nodeEl = wrapper.get(`[data-arch-node="${skippedId}"]`)
      expect(nodeEl.classes()).toContain('border-dashed')
      expect(nodeEl.classes()).not.toContain('opacity-80')
    }

    // STANDARD：意图与门控 + Writer + Critic
    await wrapper.get('[data-arch-mode-standard]').trigger('click')
    expect(root.attributes('data-active-mode')).toBe('STANDARD')
    expect(readNodeStates(wrapper)).toEqual({
      intent: 'true',
      planner: 'false',
      writer: 'true',
      critic: 'true',
      polisher: 'false',
    })
    expect(wrapper.find('[data-arch-dual-draft]').exists()).toBe(false)

    // PRECISE：五节点全亮 + 甲/乙双稿并行徽标
    await wrapper.get('[data-arch-mode-precise]').trigger('click')
    expect(root.attributes('data-active-mode')).toBe('PRECISE')
    expect(readNodeStates(wrapper)).toEqual({
      intent: 'true',
      planner: 'true',
      writer: 'true',
      critic: 'true',
      polisher: 'true',
    })
    const dualDraft = wrapper.get('[data-arch-dual-draft]')
    expect(dualDraft.text()).toContain('甲/乙双稿并行')

    // 切回 REFINED：五节点仍全亮，双稿徽标隐藏
    await wrapper.get('[data-arch-mode-refined]').trigger('click')
    expect(root.attributes('data-active-mode')).toBe('REFINED')
    expect(wrapper.find('[data-arch-dual-draft]').exists()).toBe(false)
    expect(readNodeStates(wrapper)).toEqual({
      intent: 'true',
      planner: 'true',
      writer: 'true',
      critic: 'true',
      polisher: 'true',
    })

    wrapper.unmount()
  })
})

describe('WelcomeFeatureBento · 核心能力 Bento 墙与三步旅程', () => {
  it('渲染 5 张能力卡片与 01/02/03 编号步骤，且均带滚动渐显标记', () => {
    const wrapper = mount(WelcomeFeatureBento)

    expect(wrapper.find('[data-feature-bento]').exists()).toBe(true)

    const cards = wrapper.findAll('[data-bento-card]')
    expect(cards).toHaveLength(5)
    for (const card of cards) {
      expect(card.attributes('data-reveal')).toBeDefined()
    }

    const cardTitles = cards.map((card) => card.text())
    expect(cardTitles[0]).toContain('整书全景驾驶舱')
    expect(cardTitles[1]).toContain('多智能体四档流水线')
    expect(cardTitles[2]).toContain('非破坏性纸边朱批')
    expect(cardTitles[3]).toContain('世界观台账与 Wiki RAG')
    expect(cardTitles[4]).toContain('创作到连载一站闭环')

    const onboarding = wrapper.get('[data-onboarding-steps]')
    expect(onboarding.text()).toContain('01')
    expect(onboarding.text()).toContain('定意图与分卷')
    expect(onboarding.text()).toContain('02')
    expect(onboarding.text()).toContain('驾驶舱共笔与排障')
    expect(onboarding.text()).toContain('03')
    expect(onboarding.text()).toContain('采纳成章并发布')
    expect(onboarding.findAll('[data-reveal]')).toHaveLength(3)

    expect(wrapper.html()).not.toContain('variant="cinnabar"')

    wrapper.unmount()
  })
})
