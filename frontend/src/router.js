import { createRouter, createWebHistory } from 'vue-router'
import { session } from './session'
import LoginView from './views/LoginView.vue'
import DashboardView from './views/DashboardView.vue'
import ProjectsView from './views/ProjectsView.vue'
import ProjectView from './views/ProjectView.vue'
import TrashView from './views/TrashView.vue'
import TokensView from './views/TokensView.vue'
import AdminUsersView from './views/AdminUsersView.vue'
import AdminRolesView from './views/AdminRolesView.vue'
import AuditsView from './views/AuditsView.vue'
import PublicShareView from './views/PublicShareView.vue'

const routes = [
  { path: '/', redirect: '/dashboard' },
  { path: '/login', component: LoginView, meta: { public: true, title: '登录' } },
  { path: '/s/:token', component: PublicShareView, meta: { public: true, title: '文档分享' } },
  { path: '/dashboard', component: DashboardView, meta: { title: '工作台' } },
  { path: '/projects', component: ProjectsView, meta: { title: '项目仓库' } },
  { path: '/projects/:id/:tab(library|repo|members|commits)?', component: ProjectView, meta: { title: '项目' } },
  { path: '/projects/:id/commits/:sha', component: ProjectView, meta: { title: '提交详情' } },
  { path: '/shares', redirect: '/dashboard' },
  { path: '/trash', component: TrashView, meta: { title: '回收站' } },
  { path: '/settings/tokens', component: TokensView, meta: { title: 'Git 访问令牌', admin: true } },
  { path: '/admin/users', component: AdminUsersView, meta: { title: '用户管理', admin: true } },
  { path: '/admin/roles', component: AdminRolesView, meta: { title: '角色权限', admin: true } },
  { path: '/admin/audits', component: AuditsView, meta: { title: '操作日志', admin: true } },
]

const router = createRouter({
  history: createWebHistory('/sd/'),
  routes,
  scrollBehavior: () => ({ top: 0 }),
})

router.beforeEach(async (to) => {
  if (to.meta.public) return true
  const user = await session.ensure()
  if (!user) return { path: '/login', query: { redirect: to.fullPath } }
  if (to.meta.admin && user.systemRole !== 'ADMIN') return '/dashboard'
  return true
})

router.afterEach((to) => {
  document.title = `${to.meta.title || '文档管理'} · LiteDoc`
})

export default router

