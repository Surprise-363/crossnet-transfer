<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { roleApi, userApi } from '../api'
import { formatTime } from '../utils/format'
import { useWideScreen } from '../composables/useWideScreen'
import { useZones } from '../composables/useZones'

const isWide = useWideScreen()
const { zones, load: loadZones } = useZones()
const loading = ref(false)
const users = ref([])
const roles = ref([])
const dialogVisible = ref(false)
const editingId = ref(null)
const saving = ref(false)
const formRef = ref(null)

const form = reactive({
  username: '',
  password: '',
  displayName: '',
  email: '',
  roleCode: '',
  zoneCode: '',
  enabled: true
})

const rules = computed(() => ({
  username: editingId.value
    ? []
    : [
        { required: true, message: '请输入用户名', trigger: 'blur' },
        { pattern: /^[a-zA-Z0-9_.-]{3,50}$/, message: '3-50 位字母、数字或 _ . -', trigger: 'blur' }
      ],
  password: editingId.value
    ? [{ min: 6, max: 64, message: '密码长度需为 6-64 位', trigger: 'blur' }]
    : [
        { required: true, message: '请输入初始密码', trigger: 'blur' },
        { min: 6, max: 64, message: '密码长度需为 6-64 位', trigger: 'blur' }
      ],
  displayName: [{ required: true, message: '请输入姓名', trigger: 'blur' }],
  roleCode: [{ required: true, message: '请选择角色', trigger: 'change' }],
  zoneCode: [{ required: true, message: '请选择所属区域', trigger: 'change' }],
  email: [{
    validator: (rule, value, callback) => {
      if (!value) return callback()
      if (!/^\S+@\S+\.\S+$/.test(value)) return callback(new Error('邮箱格式不正确'))
      callback()
    },
    trigger: 'blur'
  }]
}))

const dialogTitle = computed(() => (editingId.value ? '编辑用户' : '新建用户'))

function roleTagType(code) {
  return code === 'ADMIN' ? 'danger' : code === 'APPROVER' ? 'warning' : 'info'
}

async function load() {
  loading.value = true
  try {
    users.value = await userApi.list()
  } finally {
    loading.value = false
  }
}

async function loadOptions() {
  const [roleList] = await Promise.all([roleApi.list(), loadZones()])
  roles.value = roleList
}

function openCreate() {
  editingId.value = null
  const defaultRole = roles.value.find((item) => item.code === 'USER' && item.enabled) || roles.value.find((item) => item.enabled)
  const defaultZone = zones.value.find((item) => item.enabled)
  Object.assign(form, {
    username: '',
    password: '',
    displayName: '',
    email: '',
    roleCode: defaultRole?.code || '',
    zoneCode: defaultZone?.code || '',
    enabled: true
  })
  dialogVisible.value = true
}

function openEdit(row) {
  editingId.value = row.id
  Object.assign(form, {
    username: row.username,
    password: '',
    displayName: row.displayName,
    email: row.email || '',
    roleCode: row.roleCode,
    zoneCode: row.zoneCode,
    enabled: row.enabled
  })
  dialogVisible.value = true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    if (editingId.value) {
      await userApi.update(editingId.value, {
        displayName: form.displayName.trim(),
        email: form.email.trim() || null,
        roleCode: form.roleCode,
        zoneCode: form.zoneCode,
        enabled: form.enabled,
        password: form.password || null
      })
      ElMessage.success('用户信息已更新')
    } else {
      await userApi.create({
        username: form.username.trim(),
        password: form.password,
        displayName: form.displayName.trim(),
        email: form.email.trim() || null,
        roleCode: form.roleCode,
        zoneCode: form.zoneCode,
        enabled: form.enabled
      })
      ElMessage.success('用户创建成功')
    }
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

onMounted(async () => {
  await Promise.all([load(), loadOptions().catch(() => {})])
})
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div class="section-title" style="margin-bottom: 0">用户与权限</div>
      <el-button type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon> 新建用户
      </el-button>
    </div>

    <el-table v-loading="loading" :data="users">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column prop="username" label="用户名" width="140">
        <template #default="{ row }"><span class="mono">{{ row.username }}</span></template>
      </el-table-column>
      <el-table-column prop="displayName" label="姓名" min-width="140" />
      <el-table-column label="邮箱" width="190">
        <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ row.email || '-' }}</span></template>
      </el-table-column>
      <el-table-column label="角色" width="130">
        <template #default="{ row }">
          <el-tag :type="roleTagType(row.roleCode)" size="small" effect="light">{{ row.roleName || row.roleCode }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="所属区域" width="110">
        <template #default="{ row }">
          <el-tag :type="row.zoneCode === 'OUTER' ? 'success' : 'primary'" size="small" effect="plain">{{ row.zoneName || row.zoneCode }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="light">
            {{ row.enabled ? '启用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="创建时间" width="160">
        <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.createdAt) }}</span></template>
      </el-table-column>
      <el-table-column label="操作" width="100" :fixed="isWide ? 'right' : false">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="520px" :close-on-click-modal="false">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="用户名" prop="username">
          <el-input v-model="form.username" :disabled="Boolean(editingId)" placeholder="登录账号" />
        </el-form-item>
        <el-form-item :label="editingId ? '重置密码' : '初始密码'" prop="password">
          <el-input v-model="form.password" type="password" show-password :placeholder="editingId ? '留空则不修改密码' : '至少 6 位'" />
        </el-form-item>
        <el-form-item label="姓名" prop="displayName">
          <el-input v-model="form.displayName" placeholder="显示名称" />
        </el-form-item>
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="form.email" placeholder="用于接收审批通知，可留空" />
        </el-form-item>
        <el-form-item label="角色" prop="roleCode">
          <el-select v-model="form.roleCode" placeholder="请选择角色" style="width: 100%">
            <el-option
              v-for="item in roles"
              :key="item.id"
              :label="item.enabled ? item.name : `${item.name}（已停用）`"
              :value="item.code"
              :disabled="!item.enabled && item.code !== form.roleCode"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="所属区域" prop="zoneCode">
          <el-select v-model="form.zoneCode" placeholder="请选择区域" style="width: 100%">
            <el-option
              v-for="item in zones"
              :key="item.id"
              :label="item.enabled ? item.name : `${item.name}（已停用）`"
              :value="item.code"
              :disabled="!item.enabled && item.code !== form.zoneCode"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="账号状态">
          <el-switch v-model="form.enabled" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>