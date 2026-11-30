import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import PipelineScroll from '../PipelineScroll.vue'
import type { StreamStage } from '@/composables/sseReducer'

function started(code: string, index = 1, total = 4): StreamStage {
  return { code, status: 'STARTED', index, total }
}

function revision(code: string, round: number): StreamStage {
  return { code, status: 'REVISION', round }
}

function mountScroll(props: Partial<InstanceType<typeof PipelineScroll>['$props']> = {}) {
  return mount(PipelineScroll, {
    props: {
      mode: 'REFINED',
      stages: [],
      currentStage: null,
      running: false,
      ...props,
    },
  })
}

describe('PipelineScroll · 卷轴渲染', () => {
  it('REFINED 渲染四段并按事件标记状态', () => {
    const wrapper = mountScroll({
      running: true,
      stages: [started('PLANNING'), started('WRITING', 2)],
    })
    const seg = (code: string) => wrapper.find(`[data-seg-code="${code}"]`)
    expect(seg('PLANNING').attributes('data-seg-state')).toBe('done')
    expect(seg('WRITING').attributes('data-seg-state')).toBe('active')
    expect(seg('CRITIC').attributes('data-seg-state')).toBe('pending')
    expect(seg('POLISHING').attributes('data-seg-state')).toBe('pending')
    wrapper.unmount()
  })

  it('FAST 模式下拓扑外段落折叠', () => {
    const wrapper = mountScroll({ mode: 'FAST', running: true, stages: [started('WRITING')] })
    expect(wrapper.find('[data-seg-code="WRITING"]').attributes('data-seg-state')).toBe('active')
    expect(wrapper.find('[data-seg-code="PLANNING"]').attributes('data-seg-folded')).toBe('true')
    expect(wrapper.find('[data-seg-code="CRITIC"]').attributes('data-seg-folded')).toBe('true')
    wrapper.unmount()
  })

  it('回锋轮次显示「回 N」', () => {
    const wrapper = mountScroll({
      mode: 'STANDARD',
      running: true,
      stages: [started('WRITING'), started('CRITIC', 2, 2), revision('WRITING', 1), revision('WRITING', 2)],
    })
    expect(wrapper.find('[data-round-badge]').text()).toContain('回 2')
    wrapper.unmount()
  })

  it('运行中且尚无事件时提示管道启动中', () => {
    const wrapper = mountScroll({ running: true })
    expect(wrapper.text()).toContain('管道启动中')
    wrapper.unmount()
  })

  it('异步只有当前阶段码也能定位', () => {
    const wrapper = mountScroll({
      running: true,
      currentStage: { code: 'CRITIC', status: 'RUNNING' },
    })
    expect(wrapper.find('[data-seg-code="CRITIC"]').attributes('data-seg-state')).toBe('active')
    wrapper.unmount()
  })

  it('结局：断笔 / 中止 / 墨尽 / 完成', () => {
    const broken = mountScroll({ running: false, error: '失败' })
    expect(broken.find('[data-pipeline-scroll]').attributes('data-outcome')).toBe('broken')
    broken.unmount()

    const stopped = mountScroll({ running: false, error: '已停止接收结果', aborted: true })
    expect(stopped.find('[data-pipeline-scroll]').attributes('data-outcome')).toBe('stopped')
    stopped.unmount()

    const faded = mountScroll({ running: false, degraded: true })
    expect(faded.find('[data-pipeline-scroll]').attributes('data-outcome')).toBe('faded')
    expect(faded.text()).toContain('墨尽')
    faded.unmount()

    const done = mountScroll({
      stages: [started('PLANNING'), started('WRITING', 2), started('CRITIC', 3), started('POLISHING', 4)],
    })
    expect(done.find('[data-pipeline-scroll]').attributes('data-outcome')).toBe('done')
    done.unmount()
  })

  it('compact 变体用于章节弹窗', () => {
    const wrapper = mountScroll({ compact: true, running: true, stages: [started('PLANNING')] })
    expect(wrapper.find('[data-pipeline-scroll]').attributes('data-variant')).toBe('compact')
    wrapper.unmount()
  })
})
