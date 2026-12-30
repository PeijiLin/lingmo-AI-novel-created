import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import PlanIntentForm from '../PlanIntentForm.vue'
import type { BookPlanIntent } from '@/api/wholeBook'

describe('PlanIntentForm · 两栏引导向导', () => {
  it('默认非 compact 模式渲染两栏向导：右侧实时预览卡与打开设定集按钮', async () => {
    const wrapper = mount(PlanIntentForm)

    expect(wrapper.find('[data-intent-preview]').exists()).toBe(true)
    const bibleBtn = wrapper.find('[data-intent-open-bible]')
    expect(bibleBtn.exists()).toBe(true)
    expect(bibleBtn.text()).toContain('打开设定集')

    await bibleBtn.trigger('click')
    expect(wrapper.emitted('open-bible')).toHaveLength(1)
  })

  it('点击规模预设回填章数/总字数/每章字数/分卷并刷新实时结构预览', async () => {
    const wrapper = mount(PlanIntentForm)

    const chapterCount = () => (wrapper.find('[data-intent-chapter-count]').element as HTMLInputElement).value
    const totalWords = () => (wrapper.find('[data-intent-total-words]').element as HTMLInputElement).value
    const chapterWords = () => (wrapper.find('[data-intent-chapter-words]').element as HTMLInputElement).value
    const volumes = () => (wrapper.find('[data-intent-volumes]').element as HTMLInputElement).value

    await wrapper.find('[data-intent-preset="short"]').trigger('click')
    expect(chapterCount()).toBe('6')
    expect(totalWords()).toBe('12000')
    expect(chapterWords()).toBe('2000')
    expect(volumes()).toBe('')
    expect(wrapper.find('[data-intent-preset="short"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.find('[data-intent-preview]').text()).toContain('1 卷 · 6 章')
    expect(wrapper.findAll('[data-intent-volume-bar]')).toHaveLength(1)

    await wrapper.find('[data-intent-preset="medium"]').trigger('click')
    expect(chapterCount()).toBe('12')
    expect(totalWords()).toBe('30000')
    expect(chapterWords()).toBe('2500')
    expect(volumes()).toBe('6,6')
    expect(wrapper.find('[data-intent-preset="medium"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.find('[data-intent-preview]').text()).toContain('2 卷 · 12 章')
    expect(wrapper.findAll('[data-intent-volume-bar]')).toHaveLength(2)

    await wrapper.find('[data-intent-preset="long"]').trigger('click')
    expect(chapterCount()).toBe('24')
    expect(totalWords()).toBe('60000')
    expect(chapterWords()).toBe('2500')
    expect(volumes()).toBe('12,12')
    expect(wrapper.find('[data-intent-preset="long"]').attributes('aria-pressed')).toBe('true')
    expect(wrapper.find('[data-intent-preview]').text()).toContain('2 卷 · 24 章')
    expect(wrapper.findAll('[data-intent-volume-bar]')).toHaveLength(2)
  })

  it('compact 模式隐藏右侧预览栏与设定集联动卡，保留预设与全部表单能力', async () => {
    const wrapper = mount(PlanIntentForm, {
      props: { compact: true, submitLabel: '生成新版规划' },
    })

    expect(wrapper.find('[data-intent-preview]').exists()).toBe(false)
    expect(wrapper.find('[data-intent-open-bible]').exists()).toBe(false)
    expect(wrapper.find('[data-intent-preset="short"]').exists()).toBe(true)
    expect(wrapper.find('[data-intent-preset="medium"]').exists()).toBe(true)
    expect(wrapper.find('[data-intent-preset="long"]').exists()).toBe(true)

    await wrapper.find('[data-intent-preset="short"]').trigger('click')
    await wrapper.find('[data-intent-synopsis]').setValue('弹窗中的简短故事')
    expect((wrapper.find('[data-intent-chapter-count]').element as HTMLInputElement).value).toBe('6')
    expect(wrapper.find('[data-generate-plan]').text()).toContain('生成新版规划')

    await wrapper.find('[data-generate-plan]').trigger('click')
    expect(wrapper.emitted('generate')?.[0]?.[0]).toEqual({
      synopsis: '弹窗中的简短故事',
      targetTotalWords: 12000,
      chapterCount: 6,
      targetChapterWords: 2000,
      pov: '第三人称',
      style: null,
      mainCharacters: [],
      lockedConstraints: [],
      volumeChapterCounts: null,
    })
  })

  it('保持 bookDesc、prefill、initialIntent、字数对齐与 generate 载荷 100% 兼容', async () => {
    const wrapper = mount(PlanIntentForm, {
      props: {
        bookDesc: '作品默认简介',
        prefill: {
          synopsis: '',
          chapterCount: '10',
          targetTotalWords: '22000',
          targetChapterWords: '2000',
          pov: '第一人称',
          style: '冷峻克制',
        },
      },
    })

    expect((wrapper.find('[data-intent-synopsis]').element as HTMLTextAreaElement).value).toBe('作品默认简介')
    expect((wrapper.find('[data-intent-chapter-count]').element as HTMLInputElement).value).toBe('10')
    expect((wrapper.find('[data-intent-total-words]').element as HTMLInputElement).value).toBe('22000')
    expect((wrapper.find('[data-intent-chapter-words]').element as HTMLInputElement).value).toBe('2000')
    expect((wrapper.find('[data-intent-pov]').element as HTMLInputElement).value).toBe('第一人称')
    expect((wrapper.find('[data-intent-style]').element as HTMLInputElement).value).toBe('冷峻克制')

    // 字数不一致时左侧与右侧预览均提示并支持一键对齐
    expect(wrapper.find('[data-intent-word-estimate]').text()).toContain('20,000')
    expect(wrapper.find('[data-intent-preview]').text()).toContain('不一致')
    await wrapper.find('[data-intent-align-words]').trigger('click')
    expect((wrapper.find('[data-intent-total-words]').element as HTMLInputElement).value).toBe('20000')
    expect(wrapper.find('[data-intent-preview]').text()).toContain('一致')

    // initialIntent 覆盖全部字段并支持提交完整载荷
    const initialIntent: BookPlanIntent = {
      synopsis: '底稿故事',
      targetTotalWords: 15000,
      chapterCount: 5,
      targetChapterWords: 3000,
      pov: '限知第三人称',
      style: '古雅',
      mainCharacters: ['沈砚', '林晚'],
      lockedConstraints: ['第 3 章前不得暴露身世'],
      volumeChapterCounts: [2, 3],
    }
    await wrapper.setProps({ initialIntent })

    expect((wrapper.find('[data-intent-synopsis]').element as HTMLTextAreaElement).value).toBe('底稿故事')
    expect((wrapper.find('[data-intent-volumes]').element as HTMLInputElement).value).toBe('2,3')
    expect(wrapper.find('[data-intent-preview]').text()).toContain('2 卷 · 5 章')

    await wrapper.find('[data-generate-plan]').trigger('click')
    expect(wrapper.emitted('generate')?.[0]?.[0]).toEqual(initialIntent)
  })

  it('右侧预览卡的一键对齐按钮与分卷异常告警正常工作', async () => {
    const wrapper = mount(PlanIntentForm)
    await wrapper.find('[data-intent-total-words]').setValue('20000')
    const previewAlignBtn = wrapper.find('[data-intent-preview-align-words]')
    expect(previewAlignBtn.exists()).toBe(true)

    await previewAlignBtn.trigger('click')
    expect((wrapper.find('[data-intent-total-words]').element as HTMLInputElement).value).toBe('30000')

    await wrapper.find('[data-intent-volumes]').setValue('5,5')
    expect(wrapper.find('[data-intent-preview]').text()).toContain('合计需等于章数')
    expect(wrapper.find('[data-generate-plan]').attributes('disabled')).toBeDefined()
  })

  it('总字数为空、0 或非法时预览卡不误显「与总字数目标一致」且 KPI 显示 -', async () => {
    const wrapper = mount(PlanIntentForm)
    const totalInput = wrapper.find('[data-intent-total-words]')
    const preview = () => wrapper.find('[data-intent-preview]')

    for (const invalidValue of ['', '0', 'abc']) {
      await totalInput.setValue(invalidValue)
      expect(preview().text()).not.toContain('与总字数目标一致')
      expect(preview().text()).toContain('目标总字数-')
    }
  })
})
