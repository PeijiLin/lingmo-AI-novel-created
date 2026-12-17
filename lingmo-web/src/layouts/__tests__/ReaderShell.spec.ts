import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import { defineComponent, h } from 'vue'
import ReaderShell from '../ReaderShell.vue'

const RouterLinkStub = defineComponent({
  name: 'RouterLink',
  props: { to: { type: String, required: true } },
  setup(props, { slots }) {
    return () => h('a', { href: props.to }, slots.default?.())
  },
})

function mountShell(props: Record<string, unknown> = {}) {
  return mount(ReaderShell, {
    props: { backTo: '/bookshelf', ...props },
    global: { stubs: { RouterLink: RouterLinkStub } },
    slots: {
      title: '<span data-reader-title>书名 · 第一章</span>',
      actions: '<button data-reader-action>设置</button>',
      catalog: '<nav data-reader-catalog>目录</nav>',
      default: '<p data-reader-body>正文</p>',
    },
  })
}

describe('ReaderShell · 沉浸阅读壳', () => {
  it('主题作用于整壳视口并保留标题与操作插槽', () => {
    const wrapper = mountShell({ theme: 'night' })
    expect(wrapper.find('.reader-surface').attributes('data-theme')).toBe('night')
    expect(wrapper.find('[data-reader-title]').text()).toContain('书名')
    expect(wrapper.find('[data-reader-action]').text()).toBe('设置')
    expect(wrapper.find('[data-reader-body]').text()).toBe('正文')
  })

  it('≥lg 目录常驻左侧（lg:flex），默认展开；可折叠', () => {
    const wrapper = mountShell()
    const aside = wrapper.find('aside')
    expect(aside.exists()).toBe(true)
    expect(aside.classes()).toContain('hidden')
    expect(aside.classes()).toContain('lg:flex')
    expect(aside.find('[data-reader-catalog]').exists()).toBe(true)

    const folded = mountShell({ catalogOpen: false })
    expect(folded.find('aside').exists()).toBe(false)
  })

  it('顶部细栏在滚动前可见，打开设置时强制常显', () => {
    const wrapper = mountShell()
    expect(wrapper.find('[data-reader-bar]').attributes('data-hidden')).toBe('false')
    const forced = mountShell({ forceShowBar: true })
    expect(forced.find('[data-reader-bar]').attributes('data-hidden')).toBe('false')
  })
})
