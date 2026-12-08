<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '../store/auth'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const collapsed = ref(false)

function syncCollapsed() {
  collapsed.value = window.innerWidth < 1000
}

onMounted(() => {
  syncCollapsed()
  window.addEventListener('resize', syncCollapsed)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', syncCollapsed)
})

const menuItems = computed(() => {
  const items = [
    { path: '/dashboard', label: '工作台', icon: 'Odometer' },
    { path: '/transfers', label: '我的传输', icon: 'UploadFilled' },
    { path: '/batches', label: '批量传输', icon: 'Files' },
    { path: '/inbox', label: '接收箱', icon: 'Download' }
  ]
  if (auth.isApprover) {
    items.splice(2, 0, { path: '/approvals', label: '审批工作台', icon: 'Checked' })
  }
  if (auth.isAdmin) {
    items.push({ path: '/admin/info', label: '管理端', icon: 'Setting' })
  }
  return items
})

const pageTitle = computed(() => route.meta.title || '跨网文件传输系统')
const role = computed(() => ({
  label: auth.user?.roleName || auth.user?.roleCode || '-',
  type: auth.user?.roleCode === 'ADMIN' ? 'danger' : auth.user?.roleCode === 'APPROVER' ? 'warning' : 'info'
}))
const zone = computed(() => ({
  label: auth.zoneLabel,
  type: auth.user?.zoneCode === 'OUTER' ? 'success' : 'primary'
}))

function handleCommand(command) {
  if (command === 'logout') {
    auth.logout()
    ElMessage.success('已退出登录')
    router.push('/login')
  }
}
</script>

<template>
  <el-container class="app-layout">
    <el-aside :width="collapsed ? '64px' : '232px'" class="app-aside">
      <div class="app-logo" :class="{ 'is-collapsed': collapsed }">
        <div class="logo-badge">
          <el-icon><Switch /></el-icon>
        </div>
        <span v-show="!collapsed">跨网文件传输</span>
      </div>
      <el-menu
        :default-active="route.path"
        :collapse="collapsed"
        :collapse-transition="false"
        router
      >
        <el-menu-item v-for="item in menuItems" :key="item.path" :index="item.path">
          <el-icon><component :is="item.icon" /></el-icon>
          <template #title><span>{{ item.label }}</span></template>
        </el-menu-item>
      </el-menu>
      <div v-show="!collapsed" class="app-aside-footer">
        <div>双网隔离 · 审批摆渡</div>
        <div style="margin-top: 4px">v1.0.0</div>
      </div>
    </el-aside>

    <el-container>
      <el-header class="app-header">
        <div class="page-title">{{ pageTitle }}</div>
        <div class="header-user">
          <el-tag class="hide-narrow" :type="zone.type" effect="light" size="small">{{ zone.label }}</el-tag>
          <el-tag class="hide-narrow" :type="role.type" effect="plain" size="small">{{ role.label }}</el-tag>
          <el-dropdown trigger="click" @command="handleCommand">
            <span style="display: inline-flex; align-items: center; gap: 6px; cursor: pointer">
              <el-avatar :size="30" style="background: #1f6feb; font-size: 13px">
                {{ auth.user?.displayName?.slice(0, 1) || 'U' }}
              </el-avatar>
              <span class="user-name" style="font-size: 14px">{{ auth.user?.displayName }}</span>
              <el-icon><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled>
                  账号：{{ auth.user?.username }}
                </el-dropdown-item>
                <el-dropdown-item divided command="logout">
                  <el-icon><SwitchButton /></el-icon> 退出登录
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>
      <el-main class="app-main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>