import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '../store/auth'
import LoginView from '../views/LoginView.vue'
import LayoutView from '../views/LayoutView.vue'
import AdminLayoutView from '../views/AdminLayoutView.vue'

const routes = [
  {
    path: '/login',
    name: 'login',
    component: LoginView,
    meta: { public: true, title: '登录' }
  },
  {
    path: '/',
    component: LayoutView,
    redirect: '/dashboard',
    children: [
      {
        path: 'dashboard',
        name: 'dashboard',
        component: () => import('../views/DashboardView.vue'),
        meta: { title: '工作台' }
      },
      {
        path: 'transfers',
        name: 'transfers',
        component: () => import('../views/TransfersView.vue'),
        meta: { title: '我的传输' }
      },
      {
        path: 'approvals',
        name: 'approvals',
        component: () => import('../views/ApprovalsView.vue'),
        meta: { title: '审批工作台', roles: ['APPROVER', 'ADMIN'] }
      },
      {
        path: 'batches',
        name: 'batches',
        component: () => import('../views/BatchesView.vue'),
        meta: { title: '批量传输' }
      },
      {
        path: 'inbox',
        name: 'inbox',
        component: () => import('../views/InboxView.vue'),
        meta: { title: '接收箱' }
      }
    ]
  },
  {
    path: '/admin',
    component: AdminLayoutView,
    redirect: '/admin/info',
    meta: { roles: ['ADMIN'] },
    children: [
      {
        path: 'info',
        name: 'admin-info',
        component: () => import('../views/AdminInfoView.vue'),
        meta: { title: '系统信息' }
      },
      {
        path: 'config',
        name: 'admin-config',
        component: () => import('../views/AdminConfigView.vue'),
        meta: { title: '系统配置' }
      },
      {
        path: 'users',
        name: 'admin-users',
        component: () => import('../views/UsersView.vue'),
        meta: { title: '用户管理' }
      },
      {
        path: 'roles',
        name: 'admin-roles',
        component: () => import('../views/AdminRolesView.vue'),
        meta: { title: '角色管理' }
      },
      {
        path: 'zones',
        name: 'admin-zones',
        component: () => import('../views/AdminZonesView.vue'),
        meta: { title: '区域管理' }
      },
      {
        path: 'levels',
        name: 'admin-levels',
        component: () => import('../views/AdminSecurityLevelsView.vue'),
        meta: { title: '密级管理' }
      },
      {
        path: 'dlp',
        name: 'admin-dlp',
        component: () => import('../views/AdminDlpRulesView.vue'),
        meta: { title: 'DLP 规则' }
      },
      {
        path: 'flows',
        name: 'admin-flows',
        component: () => import('../views/AdminFlowsView.vue'),
        meta: { title: '审批流管理' }
      },
      {
        path: 'jobs',
        name: 'admin-jobs',
        component: () => import('../views/AdminJobsView.vue'),
        meta: { title: '定时任务' }
      },
      {
        path: 'mail',
        name: 'admin-mail',
        component: () => import('../views/MailView.vue'),
        meta: { title: '邮件管理' }
      },
      {
        path: 'reports',
        name: 'admin-reports',
        component: () => import('../views/StatisticsView.vue'),
        meta: { title: '报表查看' }
      },
      {
        path: 'audit',
        name: 'admin-audit',
        component: () => import('../views/AuditView.vue'),
        meta: { title: '审计日志' }
      }
    ]
  },
  { path: '/:pathMatch(.*)*', redirect: '/dashboard' }
]

const router = createRouter({
  history: createWebHistory(),
  routes
})

function canAccessRoles(auth, roles) {
  if (roles.includes(auth.user?.roleCode)) return true
  // 动态角色：拥有对应权限即可访问（admin:access / task:approve）
  if (roles.includes('ADMIN') && auth.isAdmin) return true
  if (roles.includes('APPROVER') && auth.isApprover) return true
  return false
}

router.beforeEach(async (to) => {
  const auth = useAuthStore()
  if (to.meta.public) {
    if (auth.isLoggedIn && to.path === '/login') {
      return auth.user?.roleCode === 'ADMIN' ? '/admin/info' : '/dashboard'
    }
    return true
  }
  if (!auth.isLoggedIn) {
    return '/login'
  }
  if (!auth.user) {
    try {
      await auth.fetchMe()
    } catch {
      auth.logout()
      return '/login'
    }
  }
  if (to.meta.roles && !canAccessRoles(auth, to.meta.roles)) {
    return auth.user.roleCode === 'ADMIN' ? '/admin/info' : '/dashboard'
  }
  return true
})

router.afterEach((to) => {
  document.title = to.meta.title ? `${to.meta.title} - 跨网文件传输系统` : '跨网文件传输系统'
})

export default router