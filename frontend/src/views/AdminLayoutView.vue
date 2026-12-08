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
onBeforeUnmount(() => window.removeEventListener('resize', syncCollapsed))

const menuItems = [
  { path: '/admin/info', label: '系统信息', icon: 'Monitor' },
  { path: '/admin/config', label: '系统配置', icon: 'Setting' },
  { path: '/admin/users', label: '用户管理', icon: 'User' },
  { path: '/admin/roles', label: '角色管理', icon: 'Avatar' },
  { path: '/admin/zones', label: '区域管理', icon: 'MapLocation' },
  { path: '/admin/levels', label: '密级管理', icon: 'CollectionTag' },
  { path: '/admin/dlp', label: 'DLP 规则', icon: 'Lock' },
  { path: '/admin/flows', label: '审批流管理', icon: 'Share' },
  { path: '/admin/jobs', label: '定时任务', icon: 'Timer' },
  { path: '/admin/mail', label: '邮件管理', icon: 'Message' },
  { path: '/admin/reports', label: '报表查看', icon: 'DataAnalysis' },
  { path: '/admin/audit', label: '审计日志', icon: 'Tickets' }
]

const pageTitle = computed(() => route.meta.title || '管理端')

function goUserPortal() {
  router.push('/dashboard')
}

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
    <el-aside :width="collapsed ? '64px' : '232px'" class="app-aside admin-aside">
      <div class="app-logo" :class="{ 'is-collapsed': collapsed }">
        <div class="logo-badge admin-badge">
          <el-icon><Setting /></el-icon>
        </div>
        <span v-show="!collapsed">管理端</span>
      </div>
      <el-menu :default-active="route.path" :collapse="collapsed" :collapse-transition="false" router>
        <el-menu-item v-for="item in menuItems" :key="item.path" :index="item.path">
          <el-icon><component :is="item.icon" /></el-icon>
          <template #title><span>{{ item.label }}</span></template>
        </el-menu-item>
      </el-menu>
      <div v-show="!collapsed" class="app-aside-footer">
        <el-button link type="primary" style="color: #9ecbff" @click="goUserPortal">
          <el-icon style="margin-right: 4px"><Switch /></el-icon> 返回用户端
        </el-button>
      </div>
    </el-aside>

    <el-container>
      <el-header class="app-header">
        <div class="page-title">{{ pageTitle }}</div>
        <div class="header-user">
          <el-tag type="danger" effect="light" size="small">管理端</el-tag>
          <el-button size="small" @click="goUserPortal">用户端</el-button>
          <el-dropdown trigger="click" @command="handleCommand">
            <span style="display: inline-flex; align-items: center; gap: 6px; cursor: pointer">
              <el-avatar :size="30" style="background: #d97706; font-size: 13px">
                {{ auth.user?.displayName?.slice(0, 1) || 'A' }}
              </el-avatar>
              <span class="user-name" style="font-size: 14px">{{ auth.user?.displayName }}</span>
              <el-icon><ArrowDown /></el-icon>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item disabled>账号：{{ auth.user?.username }}</el-dropdown-item>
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

<style scoped>
.admin-aside {
  background: linear-gradient(180deg, #1a1030 0%, #2a1650 100%);
}
.admin-badge {
  background: linear-gradient(135deg, #f59e0b, #d97706);
}
</style>