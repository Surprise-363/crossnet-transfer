<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { permissionApi, roleApi } from '../api'
import { useWideScreen } from '../composables/useWideScreen'

const isWide = useWideScreen()
const loading = ref(false)
const roles = ref([])
const permissions = ref([])
const dialogVisible = ref(false)
const editingId = ref(null)
const saving = ref(false)
const formRef = ref(null)

const form = reactive({
  code: '',
  name: '',
  description: '',
  enabled: true,
  permissionCodes: []
})

const rules = computed(() => ({
  code: editingId.value
    ? []
    : [
        { required: true, message: '请输入角色编码', trigger: 'blur' },
        { max: 50, message: '角色编码不能超过 50 个字符', trigger: 'blur' }
      ],
  name: [
    { required: true, message: '请输入角色名称', trigger: 'blur' },
    { max: 50, message: '角色名称不能超过 50 个字符', trigger: 'blur' }
  ]
}))

const dialogTitle = computed(() => (editingId.value ? '编辑角色' : '新建角色'))

const permissionGroups = computed(() => {
  const groups = []
  const index = new Map()
  for (const item of permissions.value) {
    const groupName = item.groupName || '其他'
    if (!index.has(groupName)) {
      const group = { name: groupName, items: [] }
      index.set(groupName, group)
      groups.push(group)
    }
    index.get(groupName).items.push(item)
  }
  return groups
})

async function load() {
  loading.value = true
  try {
    roles.value = await roleApi.list()
  } finally {
    loading.value = false
  }
}

async function loadPermissions() {
  permissions.value = await permissionApi.list()
}

function openCreate() {
  editingId.value = null
  Object.assign(form, { code: '', name: '', description: '', enabled: true, permissionCodes: [] })
  dialogVisible.value = true
}

function openEdit(row) {
  editingId.value = row.id
  Object.assign(form, {
    code: row.code,
    name: row.name,
    description: row.description || '',
    enabled: row.enabled,
    permissionCodes: [...(row.permissions || [])]
  })
  dialogVisible.value = true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    if (editingId.value) {
      await roleApi.update(editingId.value, {
        name: form.name.trim(),
        description: form.description.trim() || null,
        enabled: form.enabled,
        permissionCodes: form.permissionCodes
      })
      ElMessage.success('角色已更新')
    } else {
      await roleApi.create({
        code: form.code.trim(),
        name: form.name.trim(),
        description: form.description.trim() || null,
        permissionCodes: form.permissionCodes
      })
      ElMessage.success('角色创建成功')
    }
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`确定删除角色「${row.name}」吗？删除后不可恢复。`, '删除角色', {
      type: 'warning', confirmButtonText: '确定删除', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await roleApi.remove(row.id)
  ElMessage.success('角色已删除')
  await load()
}

onMounted(() => {
  load()
  loadPermissions().catch(() => {})
})
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div>
        <div class="section-title" style="margin-bottom: 4px">角色管理</div>
        <div class="muted">自定义角色与权限组合；内置角色不可删除</div>
      </div>
      <el-button type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon> 新建角色
      </el-button>
    </div>

    <el-table v-loading="loading" :data="roles">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column label="角色编码" width="150">
        <template #default="{ row }"><span class="mono">{{ row.code }}</span></template>
      </el-table-column>
      <el-table-column prop="name" label="角色名称" min-width="140" />
      <el-table-column label="说明" min-width="180" show-overflow-tooltip>
        <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ row.description || '-' }}</span></template>
      </el-table-column>
      <el-table-column label="来源" width="90">
        <template #default="{ row }">
          <el-tag :type="row.builtin ? 'warning' : 'info'" size="small" effect="plain">
            {{ row.builtin ? '内置' : '自定义' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="90">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="light">
            {{ row.enabled ? '启用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="权限数" width="90">
        <template #default="{ row }">{{ row.permissions?.length ?? 0 }}</template>
      </el-table-column>
      <el-table-column label="操作" width="130" :fixed="isWide ? 'right' : false">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" :disabled="row.builtin" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="620px" :close-on-click-modal="false">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="角色编码" prop="code">
          <el-input v-model="form.code" :disabled="Boolean(editingId)" placeholder="如 AUDITOR，创建后不可修改" />
        </el-form-item>
        <el-form-item label="角色名称" prop="name">
          <el-input v-model="form.name" placeholder="如 审计员" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="200" show-word-limit placeholder="角色职责说明，可留空" />
        </el-form-item>
        <el-form-item v-if="editingId" label="状态">
          <el-switch v-model="form.enabled" active-text="启用" inactive-text="停用" />
        </el-form-item>
        <el-form-item label="权限">
          <el-select
            v-model="form.permissionCodes"
            multiple
            filterable
            collapse-tags
            collapse-tags-tooltip
            placeholder="请选择权限"
            style="width: 100%"
          >
            <el-option-group v-for="group in permissionGroups" :key="group.name" :label="group.name">
              <el-option
                v-for="item in group.items"
                :key="item.code"
                :label="`${item.name}（${item.code}）`"
                :value="item.code"
              />
            </el-option-group>
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>