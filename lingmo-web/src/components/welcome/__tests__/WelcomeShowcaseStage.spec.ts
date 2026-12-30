import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import WelcomeShowcaseStage from '../WelcomeShowcaseStage.vue'

const FULL_STREAMING_SENTENCE = '对面灯塔熄了整整半刻钟，直到船夫压低声音问：“姑娘，这张票不是今夜的。”'

function mountStage(props: { loggedIn?: boolean } = {}) {
  return mount(WelcomeShowcaseStage, {
    props,
    attachTo: document.body,
    global: {
      stubs: {
        RouterLink: {
          props: ['to'],
          template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
        },
      },
    },
  })
}

describe('WelcomeShowcaseStage · 四幕交互创作舞台与自动演示', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    delete document.documentElement.dataset.motion
    Object.defineProperty(document, 'hidden', { configurable: true, value: false })
  })

  afterEach(() => {
    vi.useRealTimers()
    delete document.documentElement.dataset.motion
    Object.defineProperty(document, 'hidden', { configurable: true, value: false })
    document.body.innerHTML = ''
  })

  it('开启自动演示后按 7000ms 递增切幕，悬停与聚焦仅临时暂停，手动操作才锁死暂停', async () => {
    const wrapper = mountStage()
    const stage = wrapper.get('[data-active-scene]')
    expect(stage.attributes('data-active-scene')).toBe('copilot')
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('false')
    expect(wrapper.get('[data-stage-autoplay]').text()).toContain('暂停演示')

    // 7000ms 自动推进 copilot -> notes（不得触发 manualPaused）
    await vi.advanceTimersByTimeAsync(7000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('notes')

    // mouseenter 临时暂停，mouseleave 自动恢复
    await stage.trigger('mouseenter')
    await nextTick()
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('true')
    await vi.advanceTimersByTimeAsync(7000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('notes')

    await stage.trigger('mouseleave')
    await nextTick()
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('false')
    await vi.advanceTimersByTimeAsync(7000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('wholebook')

    // focusin 临时暂停，focusout 离开舞台后自动恢复
    await stage.trigger('focusin')
    await nextTick()
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('true')
    await vi.advanceTimersByTimeAsync(7000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('wholebook')

    await stage.trigger('focusout', { relatedTarget: document.body })
    await nextTick()
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('false')
    await vi.advanceTimersByTimeAsync(7000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('canon')

    // 页面切到后台时自动暂停，回到前台自动恢复
    Object.defineProperty(document, 'hidden', { configurable: true, value: true })
    document.dispatchEvent(new Event('visibilitychange'))
    await nextTick()
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('true')
    await vi.advanceTimersByTimeAsync(7000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('canon')

    Object.defineProperty(document, 'hidden', { configurable: true, value: false })
    document.dispatchEvent(new Event('visibilitychange'))
    await nextTick()
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('false')

    // 手动点击「暂停演示」锁定 manualPaused = true
    const autoplayBtn = wrapper.get('[data-stage-autoplay]')
    await autoplayBtn.trigger('click')
    expect(autoplayBtn.text()).toContain('继续演示')
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('true')
    await vi.advanceTimersByTimeAsync(14000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('canon')

    // 即使鼠标移入再移出，manualPaused 依然保持暂停
    await stage.trigger('mouseenter')
    await stage.trigger('mouseleave')
    await vi.advanceTimersByTimeAsync(7000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('canon')

    // 点击「继续演示」解除锁定并恢复推进
    await autoplayBtn.trigger('click')
    expect(autoplayBtn.text()).toContain('暂停演示')
    await vi.advanceTimersByTimeAsync(7000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('copilot')

    // 手动点击下一幕箭头或页签均锁定 manualPaused
    await wrapper.get('[data-stage-next]').trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('notes')
    expect(autoplayBtn.text()).toContain('继续演示')
    await vi.advanceTimersByTimeAsync(14000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('notes')

    await autoplayBtn.trigger('click')
    expect(autoplayBtn.text()).toContain('暂停演示')
    const triggers = wrapper.findAll('[role="tab"]')
    await triggers[3]!.trigger('click')
    expect(stage.attributes('data-active-scene')).toBe('canon')
    expect(autoplayBtn.text()).toContain('继续演示')
    await vi.advanceTimersByTimeAsync(14000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('canon')

    wrapper.unmount()
  })

  it('鼠标悬停且聚焦舞台时点击「继续演示」立即清除瞬时暂停态并恢复切幕', async () => {
    const wrapper = mountStage()
    const stage = wrapper.get('[data-active-scene]')
    const autoplayBtn = wrapper.get('[data-stage-autoplay]')

    await stage.trigger('mouseenter')
    await stage.trigger('focusin')
    await nextTick()
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('true')

    await autoplayBtn.trigger('click')
    expect(autoplayBtn.text()).toContain('继续演示')
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('true')

    await autoplayBtn.trigger('click')
    await nextTick()
    expect(autoplayBtn.text()).toContain('暂停演示')
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('false')

    await vi.advanceTimersByTimeAsync(7000)
    await nextTick()
    expect(stage.attributes('data-active-scene')).toBe('notes')

    wrapper.unmount()
  })

  it('开启 html[data-motion="off"] 时不自动切幕、按钮文案为手动切换且首帧直接渲染完整流式句子', async () => {
    document.documentElement.dataset.motion = 'off'
    const wrapper = mountStage()

    expect(wrapper.get('[data-demo-streaming-text]').text()).toBe(FULL_STREAMING_SENTENCE)
    expect(wrapper.get('[data-stage-progress]').attributes('data-paused')).toBe('true')

    const autoplayBtn = wrapper.get('[data-stage-autoplay]')
    expect(autoplayBtn.attributes('disabled')).toBeDefined()
    expect(autoplayBtn.text()).toContain('手动切换')
    expect(autoplayBtn.text()).not.toContain('暂停演示')
    expect(autoplayBtn.attributes('title')).toBe('已开启减弱动效，自动演示已停用')
    expect(autoplayBtn.find('svg').exists()).toBe(false)

    await vi.advanceTimersByTimeAsync(21000)
    await nextTick()
    expect(wrapper.get('[data-active-scene]').attributes('data-active-scene')).toBe('copilot')

    wrapper.unmount()
  })

  it('单章共笔流式打字机仅在 copilot 幕运行，切幕或卸载后立即清除定时器', async () => {
    const wrapper = mountStage()
    const streamEl = wrapper.get('[data-demo-streaming-text]')
    const initialText = streamEl.text()
    expect(initialText.length).toBeGreaterThan(0)
    expect(initialText.length).toBeLessThan(FULL_STREAMING_SENTENCE.length)

    await vi.advanceTimersByTimeAsync(500)
    await nextTick()
    const midText = streamEl.text()
    expect(midText.length).toBeGreaterThan(initialText.length)
    expect(midText.length).toBeLessThan(FULL_STREAMING_SENTENCE.length)

    // 切换到 notes：manualPaused 锁死且打字机定时器被清理
    await wrapper.findAll('[role="tab"]')[1]!.trigger('click')
    await nextTick()
    expect(vi.getTimerCount()).toBe(0)

    await vi.advanceTimersByTimeAsync(5000)
    await nextTick()
    expect(wrapper.get('[data-demo-streaming-text]').text()).toBe(midText)

    // 卸载时清理全部剩余定时器
    await wrapper.get('[data-stage-autoplay]').trigger('click')
    expect(vi.getTimerCount()).toBeGreaterThan(0)
    wrapper.unmount()
    expect(vi.getTimerCount()).toBe(0)
  })

  it('纸边朱批支持原生采纳按钮落笔盖章并锁死自动演示，点击还原恢复原句', async () => {
    const wrapper = mountStage()
    await wrapper.get('[data-stage-next]').trigger('click')
    expect(wrapper.get('[data-active-scene]').attributes('data-active-scene')).toBe('notes')

    const acceptBtn = wrapper.get('[data-demo-accept-note]')
    expect(acceptBtn.element.tagName).toBe('BUTTON')
    expect(acceptBtn.classes()).toContain('bg-cinnabar')
    expect(wrapper.find('[data-demo-accepted-seal]').exists()).toBe(false)
    expect(wrapper.find('[data-demo-reset-note]').exists()).toBe(false)

    // 先恢复自动演示，验证点击「采纳」也会锁定 manualPaused
    await wrapper.get('[data-stage-autoplay]').trigger('click')
    expect(wrapper.get('[data-stage-autoplay]').text()).toContain('暂停演示')

    await acceptBtn.trigger('click')
    await nextTick()

    expect(wrapper.get('[data-stage-autoplay]').text()).toContain('继续演示')
    const manuscript = wrapper.get('[data-demo-note-paragraph]')
    expect(manuscript.text()).toContain('青浦邮戳')
    const seal = wrapper.get('[data-demo-accepted-seal]')
    expect(seal.text()).toContain('已落笔')

    const resetBtn = wrapper.get('[data-demo-reset-note]')
    await resetBtn.trigger('click')
    await nextTick()
    expect(wrapper.get('[data-demo-note-paragraph]').text()).not.toContain('青浦邮戳')
    expect(wrapper.find('[data-demo-accepted-seal]').exists()).toBe(false)
    expect(wrapper.find('[data-demo-reset-note]').exists()).toBe(false)

    wrapper.unmount()
  })

  it('整书驾驶舱页签、KPI 与卡片/进度表共用同一 4 章数据源且仅 1 处卡点', async () => {
    const wrapper = mountStage()
    const triggers = wrapper.findAll('[role="tab"]')
    expect(triggers.map((t) => t.text().trim())).toEqual([
      '单章共笔',
      '纸边朱批',
      '整书驾驶舱',
      '知识库与人物谱',
    ])

    await triggers[2]!.trigger('click')
    await nextTick()
    expect(wrapper.get('[data-active-scene]').attributes('data-active-scene')).toBe('wholebook')

    const text = wrapper.text()
    expect(text).toContain('已采用 8 / 12')
    expect(text).toContain('待采用 2')
    expect(text).toContain('卡点 1')
    expect(text).toContain('24,600')

    // 默认卡片视图 4 张，仅第 4 章为卡点冲突，第 12 章为待采用
    const allCards = wrapper.findAll('[data-demo-cockpit-card]')
    expect(allCards).toHaveLength(4)
    expect(allCards.filter((card) => card.text().includes('卡点'))).toHaveLength(1)
    expect(allCards.find((card) => card.text().includes('第 4 章 · 渡口无灯'))?.text()).toContain('卡点')
    expect(allCards.find((card) => card.text().includes('第 12 章 · 逆流邮戳'))?.text()).toContain('待采用')

    // 点击「卡点」筛选后卡片收敛到 1 项，切到「进度表」显示同一条 1 行
    await wrapper.get('[data-demo-cockpit-filter-blocked]').trigger('click')
    expect(wrapper.findAll('[data-demo-cockpit-card]')).toHaveLength(1)
    expect(wrapper.get('[data-demo-cockpit-card]').text()).toContain('第 4 章 · 渡口无灯')

    await wrapper.get('[data-demo-cockpit-table]').trigger('click')
    const blockedRows = wrapper.findAll('[data-demo-cockpit-row]')
    expect(blockedRows).toHaveLength(1)
    expect(blockedRows[0]!.text()).toContain('第 4 章 · 渡口无灯')

    // 切回「全部」展示全部 4 行且仅 1 行冲突
    await wrapper.get('[data-demo-cockpit-filter-all]').trigger('click')
    const allRows = wrapper.findAll('[data-demo-cockpit-row]')
    expect(allRows).toHaveLength(4)
    expect(allRows.filter((row) => row.text().includes('冲突'))).toHaveLength(1)

    // 点击「待采用」筛选显示第 12 章
    await wrapper.get('[data-demo-cockpit-filter-ready]').trigger('click')
    const readyRows = wrapper.findAll('[data-demo-cockpit-row]')
    expect(readyRows).toHaveLength(1)
    expect(readyRows[0]!.text()).toContain('第 12 章 · 逆流邮戳')

    // 切回卡片视图
    await wrapper.get('[data-demo-cockpit-cards]').trigger('click')
    expect(wrapper.findAll('[data-demo-cockpit-card]')).toHaveLength(1)

    // 点击 KPI「卡点 1」同样可筛选至卡点项并锁死自动演示
    await wrapper.get('[data-stage-autoplay]').trigger('click')
    await wrapper.get('[data-demo-cockpit-kpi-blocked]').trigger('click')
    expect(wrapper.get('[data-stage-autoplay]').text()).toContain('继续演示')
    expect(wrapper.findAll('[data-demo-cockpit-card]')).toHaveLength(1)
    expect(wrapper.get('[data-demo-cockpit-card]').text()).toContain('第 4 章 · 渡口无灯')

    wrapper.unmount()
  })

  it('底部 CTA 依据 loggedIn 切换未登录注册页与已登录工作台', () => {
    const guestWrapper = mountStage({ loggedIn: false })
    const guestLink = guestWrapper.get('a[href="/register"]')
    expect(guestLink.text()).toContain('进入创作台亲手试一试')
    guestWrapper.unmount()

    const userWrapper = mountStage({ loggedIn: true })
    const userLink = userWrapper.get('a[href="/workbench"]')
    expect(userLink.text()).toContain('前往我的创作工作台')
    userWrapper.unmount()
  })
})
