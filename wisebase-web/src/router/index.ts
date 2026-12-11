import { createRouter, createWebHistory } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '@/stores/auth'

/**
 * 路由表：
 * - /login 免登录；其余页面被全局前置守卫保护（无 token 一律跳登录）
 * - /chat 支持 query 预选会话与知识库（从知识库详情页「进入问答」跳入）
 */
const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', name: 'login', component: () => import('@/views/LoginView.vue'), meta: { public: true } },
    { path: '/', redirect: '/kbs' },
    { path: '/kbs', name: 'kbs', component: () => import('@/views/KbListView.vue') },
    { path: '/kbs/:kbId', name: 'kb-detail', component: () => import('@/views/KbDetailView.vue') },
    { path: '/chat', name: 'chat', component: () => import('@/views/ChatView.vue') },
    { path: '/digest', name: 'digest', component: () => import('@/views/DigestView.vue') },
    { path: '/debug', name: 'debug', component: () => import('@/views/DebugView.vue') },
    {
      path: '/admin',
      name: 'admin',
      component: () => import('@/views/AdminView.vue'),
      meta: { requiresAdmin: true }
    },
    { path: '/learn', name: 'learn-home', component: () => import('@/views/LearnHomeView.vue') },
    {
      path: '/learn/new',
      name: 'learn-new',
      component: () => import('@/views/LearnWizardView.vue')
    },
    {
      path: '/learn/goals/:id',
      name: 'learn-goal',
      component: () => import('@/views/GoalDetailView.vue')
    },
    {
      path: '/learn/plans/:id',
      name: 'learn-plan',
      component: () => import('@/views/PlanDetailView.vue')
    },
    {
      path: '/learn/lessons/:id/outline',
      name: 'learn-lesson-outline',
      component: () => import('@/views/LessonOutlineView.vue')
    },
    {
      path: '/learn/lessons/:id',
      name: 'learn-lesson',
      component: () => import('@/views/LearnLessonView.vue')
    },
    {
      path: '/learn/jobs/:id',
      name: 'learn-job',
      component: () => import('@/views/JobProgressView.vue')
    },
    { path: '/:pathMatch(.*)*', redirect: '/kbs' }
  ]
})

router.beforeEach((to) => {
  const auth = useAuthStore()
  if (to.meta.public) {
    return true
  }
  // Q-01：token 已改为 HttpOnly Cookie（前端不可读），登录态以本地用户资料为快照，
  // Cookie 过期时由首个接口的 401 统一兜底跳登录
  if (!auth.user) {
    return { path: '/login', query: { redirect: to.fullPath } }
  }
  // 管理后台仅 ADMIN 可进入（后端 @RequireRole 兜底，此处避免普通用户看到空页面）
  if (to.meta.requiresAdmin && auth.user.role !== 'ADMIN') {
    ElMessage.warning('仅管理员可访问管理后台')
    return { path: '/kbs' }
  }
  return true
})

export default router
