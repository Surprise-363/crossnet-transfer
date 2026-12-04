<script setup>
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useAuthStore } from '../store/auth'

const router = useRouter()
const auth = useAuthStore()
const loading = ref(false)
const formRef = ref(null)
const form = reactive({ username: '', password: '' })

const rules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

const demos = [
  { label: '内网用户', username: 'alice', password: 'alice123' },
  { label: '外网用户', username: 'bob', password: 'bob123' },
  { label: '审批员', username: 'approver', password: 'approver123' },
  { label: '管理员', username: 'admin', password: 'admin123' }
]

function fill(demo) {
  form.username = demo.username
  form.password = demo.password
}

async function submit() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  loading.value = true
  try {
    const user = await auth.login(form.username.trim(), form.password)
    ElMessage.success(`欢迎回来，${user.displayName}`)
    router.push(user.roleCode === 'ADMIN' ? '/admin/info' : '/dashboard')
  } catch {
    // 错误提示由请求拦截器处理
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-brand">
        <div class="logo-badge">
          <el-icon><Switch /></el-icon>
        </div>
        <div>
          <div class="login-title">跨网文件传输系统</div>
          <div class="login-sub">审批管控 · 分片断点续传 · 完整性校验</div>
        </div>
      </div>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent="submit">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" placeholder="请输入用户名" size="large" clearable>
            <template #prefix>
              <el-icon><User /></el-icon>
            </template>
          </el-input>
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input
            v-model="form.password"
            type="password"
            placeholder="请输入密码"
            size="large"
            show-password
            @keyup.enter="submit"
          >
            <template #prefix>
              <el-icon><Lock /></el-icon>
            </template>
          </el-input>
        </el-form-item>
        <el-button type="primary" size="large" style="width: 100%; margin-top: 6px" :loading="loading" @click="submit">
          登 录
        </el-button>
      </el-form>

      <div class="demo-accounts">
        <div style="margin-bottom: 4px">演示账号（点击填入）：</div>
        <div style="display: flex; gap: 8px; flex-wrap: wrap">
          <el-tag
            v-for="demo in demos"
            :key="demo.username"
            size="small"
            effect="plain"
            style="cursor: pointer"
            @click="fill(demo)"
          >
            {{ demo.label }} {{ demo.username }}
          </el-tag>
        </div>
        <div style="margin-top: 6px">普通用户 alice/alice123（内网）、bob/bob123（外网）；审批员 approver/approver123；管理员 admin/admin123</div>
      </div>
    </div>
  </div>
</template>