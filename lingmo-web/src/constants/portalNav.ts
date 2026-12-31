import type { Component } from 'vue'
import { BookOpen, Compass, Feather, Home, Library } from 'lucide-vue-next'

/**
 * 门户一级导航项契约。
 * 供顶栏液态玻璃胶囊与移动端导航复用，避免多处路由匹配规则漂移。
 */
export interface PortalNavItem {
  key: string
  label: string
  to: string
  icon: Component
  match: RegExp
}

/** 门户五项核心导航（排行榜归属「发现」，子路由按前缀高亮） */
export const PORTAL_NAV_ITEMS: ReadonlyArray<PortalNavItem> = [
  { key: 'home', label: '首页', to: '/', icon: Home, match: /^\/$/ },
  { key: 'workbench', label: '创作', to: '/workbench', icon: Feather, match: /^\/workbench/ },
  { key: 'bookshelf', label: '书架', to: '/bookshelf', icon: Library, match: /^\/bookshelf/ },
  {
    key: 'discover',
    label: '发现',
    to: '/discover',
    icon: Compass,
    match: /^\/(discover|ranking)/,
  },
  {
    key: 'knowledge-base',
    label: '知识库',
    to: '/knowledgeBaseList',
    icon: BookOpen,
    match: /^\/knowledgeBase/,
  },
]
