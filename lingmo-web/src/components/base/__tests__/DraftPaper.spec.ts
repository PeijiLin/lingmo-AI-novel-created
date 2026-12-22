import { nextTick } from 'vue'
import { mount } from '@vue/test-utils'
import { beforeAll, describe, expect, it, vi } from 'vitest'
import DraftPaper from '../DraftPaper.vue'
import { textToTiptapDoc } from '@/utils/tiptap'
import type { VermilionNote } from '@/composables/useAiCreation'

beforeAll(() => {
  // jsdom 没有 ResizeObserver；DraftPaper 仅用它做朱批重定位
  vi.stubGlobal(
    'ResizeObserver',
    class {
      observe() {}
      disconnect() {}
    },
  )
})

describe('DraftPaper 稿纸挂载', () => {
  it('默认空文档仍渲染 ProseMirror（Tiptap 3.11 挂载守卫回归）', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })

    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))
    expect(wrapper.find('.paper-editor p').exists()).toBe(true)
    wrapper.unmount()
  })

  it('从 Wiki 拖入角色卡时插入角色名；非本应用拖拽忽略', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    const makeDT = (mime: string, value: string) => ({ getData: (t: string) => (t === mime ? value : '') })
    await wrapper.trigger('dragover')
    await wrapper.trigger('drop', { dataTransfer: makeDT('application/x-novel-character', '沈砚') })
    expect((wrapper.vm as unknown as { getPlainText: () => string }).getPlainText()).toContain('沈砚')

    const before = (wrapper.vm as unknown as { getPlainText: () => string }).getPlainText()
    await wrapper.trigger('drop', { dataTransfer: makeDT('text/plain', '外来文本') })
    expect((wrapper.vm as unknown as { getPlainText: () => string }).getPlainText()).toBe(before)
    wrapper.unmount()
  })

  it('引文标记渲染为可聚焦角标，点击发出 cite-click', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    wrapper.vm.setDoc(textToTiptapDoc('他走进青云宗[wiki:12]。'))
    await nextTick()

    const cite = wrapper.find('[data-cite-page="12"]')
    expect(cite.exists()).toBe(true)
    expect(cite.attributes('aria-label')).toContain('引用设定')
    await cite.trigger('click')
    expect(wrapper.emitted('cite-click')).toEqual([['12']])
    wrapper.unmount()
  })

  it('加载空 doc 后仍保留可编辑段落', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await nextTick()

    wrapper.vm.setDoc({ type: 'doc', content: [] })
    await nextTick()

    expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true)
    expect(wrapper.find('.paper-editor p').exists()).toBe(true)
    expect(wrapper.vm.getPlainText()).toBe('')
    wrapper.unmount()
  })

  it('工具栏字数与章节列表同口径：标点不计入字数', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '暮色四合，风起。' }] }],
    })
    await nextTick()

    expect((wrapper.vm as unknown as { wordCount: number }).wordCount).toBe(6)
    expect(wrapper.emitted('word-count-change')?.at(-1)).toEqual([6])
    wrapper.unmount()
  })

  it('已采纳朱批不再留在稿纸旁注里（避免跨章节复发）', async () => {
    const notes = [
      { id: 1, kind: '续写', label: '本章末尾', text: '待采纳的新稿', anchorPos: 0, status: 'ready' },
      { id: 2, kind: '续写', label: '本章末尾', text: '上一章已采纳的旧稿', anchorPos: 0, status: 'adopted' },
    ] as VermilionNote[]
    const wrapper = mount(DraftPaper, { props: { notes, marginNotes: true }, attachTo: document.body })
    await nextTick()

    const layer = wrapper.find('[aria-label="朱批旁注"]')
    expect(layer.exists()).toBe(true)
    expect(layer.text()).toContain('待采纳的新稿')
    expect(layer.text()).not.toContain('上一章已采纳的旧稿')
    wrapper.unmount()
  })

  it('加载有正文的 doc 后正文可读', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await nextTick()

    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '暮色四合' }] }],
    })
    await nextTick()

    expect(wrapper.vm.getPlainText()).toContain('暮色四合')
    wrapper.unmount()
  })

  it('A1：落笔触发 change 事件，程序化 setDoc 不触发（自动保存脏标记依据）', async () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })
    await vi.waitFor(() => expect(wrapper.find('.paper-editor .ProseMirror').exists()).toBe(true))

    // 程序化载入不置脏：切章/发布前 reload 不会误触发自动保存
    wrapper.vm.setDoc({
      type: 'doc',
      content: [{ type: 'paragraph', content: [{ type: 'text', text: '暮色四合' }] }],
    })
    await nextTick()
    expect(wrapper.emitted('change')).toBeUndefined()

    // 真实编辑路径（插入文本同用户落笔）触发 change
    ;(wrapper.vm as unknown as { appendText: (text: string) => void }).appendText('续写一笔')
    await nextTick()
    expect(wrapper.emitted('change')).toBeTruthy()
    expect(wrapper.emitted('change')?.length).toBeGreaterThanOrEqual(1)
    wrapper.unmount()
  })

  it('纸卡渲染章标题与「作者 · 草稿」署名', () => {
    const wrapper = mount(DraftPaper, {
      props: { notes: [], chapterTitle: '第三章 雪落山门', authorName: '雪中行' },
      attachTo: document.body,
    })

    expect(wrapper.find('[data-paper-card]').exists()).toBe(true)
    expect(wrapper.find('[data-paper-title]').text()).toBe('第三章 雪落山门')
    expect(wrapper.find('[data-paper-byline]').text()).toBe('雪中行 · 草稿')
    wrapper.unmount()
  })

  it('无章节时不渲染标题与署名，纸卡仍在（空态不塌陷）', () => {
    const wrapper = mount(DraftPaper, { props: { notes: [] }, attachTo: document.body })

    expect(wrapper.find('[data-paper-card]').exists()).toBe(true)
    expect(wrapper.find('[data-paper-title]').exists()).toBe(false)
    expect(wrapper.find('[data-paper-byline]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('已选章节但标题为空时仍显示署名（草稿）', () => {
    const wrapper = mount(DraftPaper, {
      props: { notes: [], hasChapter: true, authorName: '雪中行' },
      attachTo: document.body,
    })

    expect(wrapper.find('[data-paper-title]').exists()).toBe(false)
    expect(wrapper.find('[data-paper-byline]').text()).toBe('雪中行 · 草稿')
    wrapper.unmount()
  })

  it('缺作者名时署名只显示「草稿」，超长标题允许换行', () => {
    const wrapper = mount(DraftPaper, {
      props: { notes: [], chapterTitle: '第一章'.repeat(20) },
      attachTo: document.body,
    })

    expect(wrapper.find('[data-paper-byline]').text()).toBe('草稿')
    expect(wrapper.find('[data-paper-title]').classes()).toContain('break-words')
    wrapper.unmount()
  })
})
