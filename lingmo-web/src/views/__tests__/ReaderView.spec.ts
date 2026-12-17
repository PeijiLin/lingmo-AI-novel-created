import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const books = vi.hoisted(() => ({
  getBookInfo: vi.fn(),
  getChapterContent: vi.fn(),
  pageChapters: vi.fn(),
  reportChapterRead: vi.fn(),
}))
vi.mock('@/api/books', () => books)

const wiki = vi.hoisted(() => ({ listWikiPages: vi.fn(), getWikiPage: vi.fn() }))
vi.mock('@/api/wiki', () => wiki)

const route = vi.hoisted(() => ({ params: { id: '1' }, query: {} as Record<string, string> }))
vi.mock('vue-router', () => ({
  useRoute: () => route,
  RouterLink: { props: ['to'], template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>' },
}))

vi.mock('@/composables/useToast', () => ({
  useToast: () => ({ error: vi.fn(), success: vi.fn(), warning: vi.fn() }),
}))

import ReaderView from '../ReaderView.vue'
import { resetMotionPreference } from '@/composables/useMotionPreference'
import type { BookChapterVo } from '@/api/types'

const chapters: BookChapterVo[] = [
  { id: 11, chapterName: '第一章 风起', chapterNum: 1 },
  { id: 12, chapterName: '第二章 云涌', chapterNum: 2 },
]

async function mountReader(content = '李三遇见王五，正文内容。', records: BookChapterVo[] = chapters, authenticated = true) {
  if (authenticated) localStorage.setItem('novel_immersion_access_token', 'test-token')
  books.getBookInfo.mockResolvedValue({ id: 1, bookName: '测试书' })
  books.pageChapters.mockResolvedValue({ records, total: records.length })
  books.getChapterContent.mockResolvedValue({ content })
  books.reportChapterRead.mockResolvedValue(undefined)
  wiki.listWikiPages.mockResolvedValue([{ id: 100, entityType: 'CHARACTER', title: '李三', canonical: '持剑的游侠', status: 'CANON' }])
  wiki.getWikiPage.mockResolvedValue({ page: { id: 100, title: '李三' }, aliases: ['李三', '王五'] })
  const wrapper = mount(ReaderView, {
    global: {
      stubs: {
        AppShell: { template: '<div><slot /></div>' },
        Sheet: { template: '<div><slot /></div>', props: ['open'] },
      },
    },
  })
  await flushPromises()
  return wrapper
}

describe('ReaderView · 阅读侧签名', () => {
  beforeEach(() => {
    window.history.replaceState({}, '', '/')
    localStorage.clear()
    window.scrollTo = vi.fn()
    resetMotionPreference()
    vi.clearAllMocks()
  })

  it('游客阅读不拉取 Wiki 别名（登录态接口不触发，避免 40100 跳登录）', async () => {
    const wrapper = await mountReader('李三遇见王五，正文内容。', chapters, false)
    expect(wiki.listWikiPages).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('第一章 风起')
    wrapper.unmount()
  })

  it('动效开启时正文页带翻页动画类', async () => {
    const wrapper = await mountReader()
    const sheet = wrapper.find('[data-page-sheet]')
    expect(sheet.exists()).toBe(true)
    expect(sheet.classes()).toContain('motion-page-enter')
    wrapper.unmount()
  })

  it('?motion=0 时不加翻页动画类', async () => {
    window.history.replaceState({}, '', '/?motion=0')
    const wrapper = await mountReader()
    expect(wrapper.find('[data-page-sheet]').classes()).not.toContain('motion-page-enter')
    wrapper.unmount()
  })

  it('顶部墨线用 scaleX 表达进度而不是 width', async () => {
    const wrapper = await mountReader()
    const line = wrapper.find('[data-reading-progress]')
    expect(line.attributes('style')).toContain('scaleX(')
    wrapper.unmount()
  })

  it('书脊把进度记录里的章节标为已读', async () => {
    localStorage.setItem(
      'guest:novel_read_progress',
      JSON.stringify({
        '1:11': { chapterId: 11, scrollY: 0, updatedAt: 2 },
        '1:12': { chapterId: 12, scrollY: 0, updatedAt: 1 },
      }),
    )
    const wrapper = await mountReader()
    const ticks = wrapper.findAll('[data-spine-tick]')
    expect(ticks).toHaveLength(2)
    expect(ticks[1].attributes('data-read')).toBe('true')
    wrapper.unmount()
  })

  it('角色浮注默认关闭，开启后为别名加虚线标注', async () => {
    const wrapper = await mountReader()
    expect(wrapper.find('[data-alias]').exists()).toBe(false)
    await wrapper.find('[aria-label="阅读设置"]').trigger('click')
    const toggle = wrapper.findAll('button').find((b) => b.text().includes('角色浮注'))
    expect(toggle).toBeTruthy()
    await toggle!.trigger('click')
    await flushPromises()
    const marks = wrapper.findAll('[data-alias]')
    expect(marks.map((m) => m.attributes('data-alias')).sort()).toEqual(['李三', '王五'].sort())
    expect(marks[0].find('.alias-card').exists()).toBe(true)
    expect(marks[0].find('.alias-card').text()).toContain('持剑的游侠')
    wrapper.unmount()
  })

  it('角色浮注与朱批同时开启时正文只渲染一遍', async () => {
    localStorage.setItem(
      'guest:novel_annotations',
      JSON.stringify([{ id: 'a1', bookId: 1, chapterId: 11, quote: '正文内容', note: '好', createdAt: 1 }]),
    )
    const wrapper = await mountReader()
    await wrapper.find('[aria-label="阅读设置"]').trigger('click')
    const toggle = wrapper.findAll('button').find((b) => b.text().includes('角色浮注'))
    await toggle!.trigger('click')
    await flushPromises()
    const article = wrapper.find('article')
    expect(article.text().split('正文内容').length - 1).toBe(1)
    expect(wrapper.findAll('[data-alias]')).toHaveLength(2)
    expect(wrapper.findAll('[data-annotation]')).toHaveLength(1)
    wrapper.unmount()
  })

  it('全页只有一个「下一章」入口（章末预告卡，分页条不再重复）', async () => {
    const wrapper = await mountReader()
    const exactNextButtons = wrapper.findAll('button').filter((b) => b.text().trim() === '下一章')
    expect(exactNextButtons).toHaveLength(0)
    wrapper.unmount()
  })

  it('章末以墨尽分隔并预告下一章', async () => {
    const wrapper = await mountReader()
    const end = wrapper.find('[data-chapter-end]')
    expect(end.exists()).toBe(true)
    expect(end.text()).toContain('墨尽')
    expect(end.text()).toContain('第二章 云涌')
    await end.find('button').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('第二章 云涌')
    expect(wrapper.find('[data-chapter-end]').exists()).toBe(false)
    expect(wrapper.find('[data-book-end]').exists()).toBe(true)
    wrapper.unmount()
  })

  it('读完的书在末章盖「读完」印', async () => {
    localStorage.setItem('guest:novel_finished_books', JSON.stringify({ 1: 100 }))
    localStorage.setItem(
      'guest:novel_read_progress',
      JSON.stringify({ '1:12': { chapterId: 12, scrollY: 0, updatedAt: 1 } }),
    )
    const wrapper = await mountReader()
    expect(wrapper.find('[data-book-end]').exists()).toBe(true)
    expect(wrapper.find('[data-finish-seal]').text()).toBe('读完')
    wrapper.unmount()
  })

  it('末章不足一屏（无滚动行程）时打开即盖读完印', async () => {
    // jsdom 下 scrollHeight/clientHeight 均为 0 → max=0；短末章整章可见即应视为读完，
    // 不能永远停在 progress=0 而触发不了盖章（真实浏览器短末章冒烟实测）
    localStorage.setItem(
      'guest:novel_read_progress',
      JSON.stringify({ '1:12': { chapterId: 12, scrollY: 0, updatedAt: 1 } }),
    )
    const wrapper = await mountReader()
    window.dispatchEvent(new Event('scroll'))
    await flushPromises()

    expect(wrapper.find('[data-finish-seal]').text()).toBe('读完')
    expect(JSON.parse(localStorage.getItem('guest:novel_finished_books') || '{}')).toHaveProperty('1')
    wrapper.unmount()
  })

  it('历史章节里的内部标记不展示给读者', async () => {
    const wrapper = await mountReader('# 第一章　潮汐与邮筒\n潮水退去。<!--plot: 寄件人伏笔 -->')
    const article = wrapper.find('article').text()
    expect(article).not.toContain('<!--')
    expect(article).not.toContain('潮汐与邮筒')
    expect(article).toContain('潮水退去。')
    wrapper.unmount()
  })

  it('章名自带编号时标题只显示一次编号', async () => {
    const wrapper = await mountReader('正文内容。', [
      { id: 11, chapterName: '第1章 第1章 雨夜来信', chapterNum: 1, wordCount: 800 },
    ])
    expect(wrapper.find('article h1').text()).toBe('第1章 雨夜来信')
    wrapper.unmount()
  })

  it('无编号章名按章号补一次编号', async () => {
    const wrapper = await mountReader('正文内容。', [
      { id: 11, chapterName: '雨夜来信', chapterNum: 1, wordCount: 800 },
    ])
    expect(wrapper.find('article h1').text()).toBe('第1章 雨夜来信')
    wrapper.unmount()
  })

  it('以服务端可读目录为准，保留字数为零的有效正文', async () => {
    const wrapper = await mountReader('正文内容。', [
      { id: 11, chapterName: '第一章 风起', chapterNum: 1, wordCount: 1200 },
      { id: 12, chapterName: '第二章 云涌', chapterNum: 2, wordCount: 0 },
    ])
    expect(wrapper.findAll('[data-spine-tick]')).toHaveLength(2)
    expect(wrapper.text()).toContain('1 / 2')
    expect(wrapper.find('[data-chapter-end]').text()).toContain('云涌')
    expect(wrapper.find('[data-book-end]').exists()).toBe(false)
    wrapper.unmount()
  })

  it('阅读设置面板可以关闭动效', async () => {
    const wrapper = await mountReader()
    await wrapper.find('[aria-label="阅读设置"]').trigger('click')
    const toggle = wrapper.findAll('button').find((b) => b.text().includes('动效'))
    expect(toggle).toBeTruthy()
    await toggle!.trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-page-sheet]').classes()).not.toContain('motion-page-enter')
    wrapper.unmount()
  })

  it('加载失败展示 InkError 而非空态，重试成功恢复正文', async () => {
    localStorage.setItem('novel_immersion_access_token', 'test-token')
    books.getBookInfo.mockResolvedValue({ id: 1, bookName: '测试书' })
    books.pageChapters.mockRejectedValueOnce(new Error('网络异常'))
    books.getChapterContent.mockResolvedValue({ content: '重试后的正文。' })
    books.reportChapterRead.mockResolvedValue(undefined)
    wiki.listWikiPages.mockResolvedValue([])
    const wrapper = mount(ReaderView, {
      global: {
        stubs: {
          Sheet: { template: '<div><slot /></div>', props: ['open'] },
        },
      },
    })
    await flushPromises()

    expect(wrapper.find('[data-ink-error]').exists()).toBe(true)
    expect(wrapper.text()).toContain('阅读页加载失败')
    expect(wrapper.find('[data-ink-empty]').exists()).toBe(false)

    books.pageChapters.mockResolvedValue({ records: chapters, total: chapters.length })
    await wrapper.find('[data-ink-error] button').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-ink-error]').exists()).toBe(false)
    expect(wrapper.text()).toContain('重试后的正文。')
    wrapper.unmount()
  })
})
