import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { ref } from 'vue'

/** useBookBible 由组件调用：以可控回放替换 */
const state = vi.hoisted(() => ({
  bible: null as Record<string, unknown> | null,
  loadError: null as string | null,
  restore: vi.fn(),
  generate: vi.fn(),
  edit: vi.fn(),
  confirm: vi.fn(),
  applyBible: vi.fn(),
}))

vi.mock('@/composables/useBookBible', () => ({
  useBookBible: () => ({
    bible: ref(state.bible),
    loading: ref(false),
    generating: ref(false),
    saving: ref(false),
    confirming: ref(false),
    applying: ref(false),
    loadError: ref(state.loadError),
    restore: state.restore,
    generate: state.generate,
    edit: state.edit,
    confirm: state.confirm,
    applyBible: state.applyBible,
  }),
}))

import StoryBiblePanel from '../StoryBiblePanel.vue'

function bibleVo(status: string, overrides: Record<string, unknown> = {}) {
  return {
    id: 55,
    bookId: 8,
    revision: 1,
    version: 2,
    status,
    source: 'AI',
    content: {
      synopsis: '旧邮差的故事',
      worldSetting: '终年有雾的港口小城',
      mainPlot: '替人保管了二十年前的最后一封信',
      endingDirection: '信送出，真相留白',
      characterArcs: ['沈砚：从逃避到完成'],
      characters: [
        {
          bibleKey: 'c1',
          name: '沈砚',
          role: '主角',
          gender: '男',
          age: 34,
          occupation: '旧邮差',
          personality: '沉默、执拗',
          goals: '送出最后一封信',
          arc: '从逃避旧事到主动完成最后一次投递',
          relationships: [],
        },
      ],
      settings: [
        { bibleKey: 's1', entityType: 'LOCATION', title: '雾港', canonical: '终年被雾笼罩的港口小城', aliases: ['雾港镇'] },
      ],
    },
    failure: null,
    appliedReport: null,
    ...overrides,
  }
}

async function mountPanel() {
  const wrapper = mount(StoryBiblePanel, { props: { bookId: 8 }, attachTo: document.body })
  await flushPromises()
  return wrapper
}

describe('StoryBiblePanel 设定集面板 · P1', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    state.bible = null
    state.loadError = null
    state.restore.mockResolvedValue(false)
    state.generate.mockImplementation(async () => {})
    state.edit.mockImplementation(async () => {})
    state.confirm.mockImplementation(async () => {})
    state.applyBible.mockImplementation(async () => {})
  })

  it('加载失败展示 InkError 而非生成空态，重试再次调用 restore', async () => {
    state.loadError = '设定集接口暂不可用'
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-ink-error]').exists()).toBe(true)
    expect(wrapper.text()).toContain('设定集加载失败')
    expect(wrapper.find('[data-bible-empty]').exists()).toBe(false)

    await wrapper.find('[data-ink-error] button').trigger('click')
    await flushPromises()
    expect(state.restore).toHaveBeenCalledTimes(2)
    wrapper.unmount()
  })

  it('空态展示生成入口，补充提示透传 generate', async () => {
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-bible-empty]').exists()).toBe(true)
    await wrapper.find('[data-bible-hint]').setValue('悬疑基调')
    await wrapper.find('[data-bible-generate]').trigger('click')
    await flushPromises()

    expect(state.generate).toHaveBeenCalledWith('悬疑基调')
    wrapper.unmount()
  })

  it('DRAFT 草稿展开三页签并可编辑人物与设定', async () => {
    state.bible = bibleVo('DRAFT')
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-bible-header]').text()).toContain('草稿')
    expect(wrapper.find('[data-bible-tab="overview"]').text()).toContain('总览')
    expect(wrapper.find('[data-bible-tab="characters"]').text()).toContain('人物（1）')
    expect(wrapper.find('[data-bible-tab="settings"]').text()).toContain('设定（1）')

    // 人物页签可追加
    await wrapper.find('[data-bible-tab="characters"]').trigger('click')
    await wrapper.find('[data-bible-add-character]').trigger('click')
    expect(wrapper.findAll('[data-bible-character]').length).toBe(2)

    // 设定页签可删除
    await wrapper.find('[data-bible-tab="settings"]').trigger('click')
    await wrapper.find('[data-bible-remove-setting="0"]').trigger('click')
    expect(wrapper.findAll('[data-bible-setting]').length).toBe(0)

    // 保存透传编辑
    await wrapper.find('[data-bible-save]').trigger('click')
    await flushPromises()
    expect(state.edit).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('确认草稿先保存再 confirm，展示应用按钮', async () => {
    state.bible = bibleVo('DRAFT')
    const wrapper = await mountPanel()

    await wrapper.find('[data-bible-confirm]').trigger('click')
    await flushPromises()

    expect(state.edit).toHaveBeenCalledTimes(1)
    expect(state.confirm).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('CONFIRMED 展示只读内容与应用入口，应用后渲染回执', async () => {
    state.bible = bibleVo('CONFIRMED', {
      appliedReport: {
        createdCharacters: 2,
        updatedCharacters: 1,
        skippedCharacters: 0,
        createdPages: 3,
        updatedPages: 0,
        skippedPages: 0,
        worldSettingApplied: true,
        conflicts: ['关系跳过：沈砚 → c9（目标人物不在设定集内）'],
      },
    })
    state.applyBible.mockImplementation(async () => {})

    const wrapper = await mountPanel()
    expect(wrapper.find('[data-bible-apply]').exists()).toBe(true)

    await wrapper.find('[data-bible-apply]').trigger('click')
    await flushPromises()

    expect(state.applyBible).toHaveBeenCalledTimes(1)

    // 报告由面板在应用后展开（reportOpen = true），需手动打开（回执已渲染在 applied 后）
    const vm = wrapper.vm as unknown as { reportOpen: boolean }
    vm.reportOpen = true
    await flushPromises()
    expect(wrapper.find('[data-bible-report]').text()).toContain('新建 2')
    expect(wrapper.find('[data-bible-report]').text()).toContain('目标人物不在设定集内')
    wrapper.unmount()
  })

  it('FAILED 展示原因并提供重新生成', async () => {
    state.bible = bibleVo('FAILED', { failure: '模型返回结构无效' })
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-bible-failed]').text()).toContain('模型返回结构无效')
    await wrapper.find('[data-bible-retry]').trigger('click')
    await flushPromises()

    expect(state.generate).toHaveBeenCalledWith(undefined)
    wrapper.unmount()
  })

  it('GENERATING 展示生成中占位', async () => {
    state.bible = bibleVo('GENERATING')
    const wrapper = await mountPanel()

    expect(wrapper.find('[data-bible-generating]').exists()).toBe(true)
    expect(wrapper.find('[data-bible-apply]').exists()).toBe(false)
    wrapper.unmount()
  })
})
