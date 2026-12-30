import { createRouter, createWebHistory } from 'vue-router'
import { isAuthenticated } from '@/utils/token'
import { AUTH_EXPIRED_EVENT } from '@/utils/http'
import { useUserStore } from '@/stores/user'
import PortalLayout from '@/layouts/PortalLayout.vue'

/**
 * 信息架构：
 * - / 为公开项目展示首页，登录与未登录态均可访问
 * - 除 login / register / welcome 等公开页外全部需登录
 * - 门户页面挂在 PortalLayout 下：AppShell 常驻，切换一级页面不重建壳层
 * - 阅读页独立沉浸壳；创作台 / 整书工作室使用自身沉浸壳
 */
const router = createRouter({
  history: createWebHistory(import.meta.env.BASE_URL),
  routes: [
    {
      path: '/',
      name: 'welcome',
      component: () => import('@/views/WelcomeView.vue'),
      meta: { public: true },
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('@/views/LoginView.vue'),
      meta: { public: true },
    },
    {
      path: '/register',
      name: 'register',
      component: () => import('@/views/RegisterView.vue'),
      meta: { public: true },
    },
    {
      path: '/forgot-password',
      name: 'forgotPassword',
      component: () => import('@/views/ForgotPasswordView.vue'),
      meta: { public: true },
    },
    {
      path: '/',
      component: PortalLayout,
      children: [
        {
          path: 'workbench',
          name: 'workbench',
          component: () => import('@/views/WorkbenchView.vue'),
        },
        {
          path: 'book/:id',
          name: 'bookDetail',
          component: () => import('@/views/BookDetailView.vue'),
          props: true,
          meta: { public: true },
        },
        {
          path: 'discover',
          name: 'discover',
          component: () => import('@/views/Discover.vue'),
          meta: { public: true },
        },
        {
          path: 'ranking',
          name: 'ranking',
          component: () => import('@/views/RankingView.vue'),
          meta: { public: true },
        },
        {
          path: 'bookshelf',
          name: 'bookshelf',
          component: () => import('@/views/Bookshelf.vue'),
        },
        {
          path: 'profile',
          name: 'profile',
          component: () => import('@/views/ProfileView.vue'),
        },
        {
          path: 'author/:authorId',
          name: 'authorPublic',
          component: () => import('@/views/AuthorPublicView.vue'),
          props: true,
          meta: { public: true },
        },
        {
          path: 'knowledgeBase/:id',
          name: 'knowledgeBase',
          component: () => import('@/views/KnowledgeBaseView.vue'),
          props: true,
        },
        {
          path: 'governance/:id',
          name: 'governance',
          component: () => import('@/views/GovernanceView.vue'),
          props: true,
        },
        {
          path: 'wiki/:bookId',
          name: 'wiki',
          component: () => import('@/views/WikiView.vue'),
          props: true,
        },
        {
          path: 'graph/:bookId',
          name: 'graph',
          component: () => import('@/views/GraphView.vue'),
          props: true,
        },
        {
          path: 'knowledgeBaseList',
          name: 'knowledgeBaseList',
          component: () => import('@/views/KnowledgeBaseListView.vue'),
        },
      ],
    },
    {
      path: '/reader/:id',
      name: 'reader',
      component: () => import('@/views/ReaderView.vue'),
      props: true,
      meta: { public: true },
    },
    {
      path: '/creator/:id',
      name: 'creator',
      component: () => import('@/views/CreatorView.vue'),
      props: true,
    },
    {
      path: '/creation/:id',
      name: 'bookCreation',
      component: () => import('@/views/BookCreationView.vue'),
      props: true,
    },
    {
      path: '/:pathMatch(.*)*',
      name: 'notFound',
      component: () => import('@/views/NotFoundView.vue'),
      meta: { public: true },
    },
  ],
  scrollBehavior(to, from, savedPosition) {
    if (savedPosition) return savedPosition
    if (to.hash) return { el: to.hash, top: 72 }
    if (to.path !== from.path) return { top: 0 }
    return undefined
  },
})

// 全局前置守卫：除公开页外全部需登录（/ 首页对已登录与游客均公开）
router.beforeEach((to) => {
  if (!to.meta.public && !isAuthenticated()) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  return true
})

// 登录态失效（http 单飞刷新失败）→ 同步清空用户态后回登录页，保留来源
if (typeof window !== 'undefined') {
  window.addEventListener(AUTH_EXPIRED_EVENT, () => {
    // 别的标签页已刷新出新令牌时直接忽略过期广播，避免误清空与误跳转
    if (isAuthenticated()) return
    try {
      useUserStore().logout()
    } catch {
      /* Pinia 未激活的测试上下文跳过 */
    }
    const current = router.currentRoute.value
    if (current.name !== 'login' && !current.meta.public) {
      router.push({ path: '/login', query: { redirect: current.fullPath } })
    }
  })
}

export default router
