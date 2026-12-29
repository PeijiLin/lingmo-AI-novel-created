import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, h } from 'vue'

const api = vi.hoisted(() => ({
  listBookPlans: vi.fn(),
  listBookRuns: vi.fn(),
  listDirectorDecisions: vi.fn(),
  listExecutionCards: vi.fn(),
  getBookRun: vi.fn(),
  getRunActivity: vi.fn(),
  getCreationCapabilities: vi.fn(),
  getBookReview: vi.fn(),
  getRunDialogue: vi.fn(),
  postDialogueMessage: vi.fn(),
}))

vi.mock('@/api/wholeBook', () => api)
vi.mock('@/api/wholeBookStream', () => ({
  streamBookRun: vi.fn(() => new Promise(() => {})),
}))
vi.mock('@/composables/useToast', () => ({
  toast: { error: vi.fn(), success: vi.fn(), warning: vi.fn(), info: vi.fn() },
  useToast: () => ({ warning: vi.fn(), error: vi.fn(), success: vi.fn() }),
}))

import DirectorBoard from '../../components/wholebook/DirectorBoard.vue'
import { provideWholeBook } from '../../composables/useWholeBookStore'

/** Host 复刻页面结构：provideWholeBook + init 后挂载导演台 */
async function mountDirector(withRun = true) {
  const Host = defineComponent({
    setup() {
      const store = provideWholeBook(8)
      if (withRun) {
        api.listBookRuns.mockResolvedValue([{ id: 7, status: 'RUNNING' }])
        api.getBookRun.mockResolvedValue({
          run: { id: 7, planId: 31, planVersion: 2, status: 'RUNNING', version: 1, startOrdinal: 1, endOrdinal: 3, actions: [], policy: null },
          chapters: [{ chapterKey: 'k1', ordinal: 1, status: 'RUNNING', targetWords: 2500, continuityReady: false, attempt: 1 }],
          usage: { usedTokens: 120, reservedTokens: 0, uncertainTokens: 0 },
          pending: null,
        })
      }
      void store.init()
      return () => h(DirectorBoard)
    },
  })
  const wrapper = mount(Host)
  await flushPromises()
  return wrapper
}

describe('DirectorBoard · 导演工作区（重构版）', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    api.listBookPlans.mockResolvedValue([])
    api.listBookRuns.mockResolvedValue([])
    api.listDirectorDecisions.mockResolvedValue([])
    api.getRunActivity.mockResolvedValue({ current: {}, events: [] })
    api.getCreationCapabilities.mockResolvedValue({ maxChaptersPerRun: 12 })
    api.getRunDialogue.mockResolvedValue({ items: [], pendingRequest: null, pendingProposal: null })
  })

  it('无任务时提示先启动整书任务，不渲染决策时间线数据', async () => {
    const wrapper = await mountDirector(false)
    expect(wrapper.text()).toContain('尚无整书任务')
    wrapper.unmount()
  })

  it('有任务时挂载即拉取决策列表与任务状态', async () => {
    api.listDirectorDecisions.mockResolvedValue([
      { id: 1, round: 3, action: 'GENERATE_NEXT', reason: '推进第二章', status: 'DISPATCHED', evidenceIds: [], createdAt: '2026-12-17T10:00:00' },
    ])
    const wrapper = await mountDirector(true)

    expect(api.listDirectorDecisions).toHaveBeenCalledWith(8, 7, 50)
    expect(wrapper.text()).toContain('决策记录（1）')
    expect(wrapper.text()).toContain('生成下一章')
    wrapper.unmount()
  })

  it('决策列表加载失败展示 InkError，重试可恢复', async () => {
    api.listDirectorDecisions.mockRejectedValueOnce(new Error('接口超时')).mockResolvedValueOnce([])
    const wrapper = await mountDirector(true)

    expect(wrapper.text()).toContain('导演账本加载失败')
    expect(wrapper.text()).not.toContain('尚无整书任务')

    await wrapper.find('[data-ink-error] button').trigger('click')
    await flushPromises()
    // 挂载时任务未就绪 no-op，watch 就绪后首拉一次，重试一次 = 3 次
    expect(api.listDirectorDecisions).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-ink-error]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('执行章卡版本：选章后拉取版本列表', async () => {
    api.listExecutionCards.mockResolvedValue([
      { revision: 2, card: '{"beat":"细化后"}' },
      { revision: 1, card: '{"beat":"初稿"}' },
    ])
    const wrapper = await mountDirector(true)

    const select = wrapper.find('[data-card-chapter]')
    await select.setValue('k1')
    await wrapper.find('[data-card-load]').trigger('click')
    await flushPromises()

    expect(api.listExecutionCards).toHaveBeenCalledWith(8, 7, 'k1')
    expect(wrapper.findAll('[data-card-list] li')).toHaveLength(2)
    expect(wrapper.text()).toContain('细化后')
    wrapper.unmount()
  })

  it('SSE 已连接时暂停 3s 对话轮询，dialogueRefreshTick 变化仍立即刷新', async () => {
    vi.useFakeTimers()
    try {
      let storeRef!: ReturnType<typeof provideWholeBook>
      api.listBookRuns.mockResolvedValue([{ id: 7, status: 'RUNNING' }])
      api.getBookRun.mockResolvedValue({
        run: { id: 7, planId: 31, planVersion: 2, status: 'RUNNING', version: 1, startOrdinal: 1, endOrdinal: 3, actions: [], policy: null },
        chapters: [{ chapterKey: 'k1', ordinal: 1, status: 'RUNNING', targetWords: 2500, continuityReady: false, attempt: 1 }],
        usage: { usedTokens: 120, reservedTokens: 0, uncertainTokens: 0 },
        pending: null,
      })
      const Host = defineComponent({
        setup() {
          storeRef = provideWholeBook(8)
          void storeRef.init()
          return () => h(DirectorBoard)
        },
      })
      const wrapper = mount(Host)
      await flushPromises()
      const baseline = api.getRunDialogue.mock.calls.length

      storeRef.streamState.value = 'connected'
      await vi.advanceTimersByTimeAsync(9000)
      expect(api.getRunDialogue.mock.calls.length).toBe(baseline)

      storeRef.dialogueRefreshTick.value += 1
      await flushPromises()
      expect(api.getRunDialogue.mock.calls.length).toBe(baseline + 1)
      wrapper.unmount()
    } finally {
      vi.useRealTimers()
    }
  })
})
