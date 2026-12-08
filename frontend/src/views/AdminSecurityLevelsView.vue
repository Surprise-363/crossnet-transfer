<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { flowApi, securityLevelApi } from '../api'
import { useWideScreen } from '../composables/useWideScreen'
import { useSecurityLevels } from '../composables/useSecurityLevels'

const isWide = useWideScreen()
const { refresh: refreshLevelCache } = useSecurityLevels()

const loading = ref(false)
const levels = ref([])
const flowOptions = ref([])
const dialogVisible = ref(false)
const editingId = ref(null)
const saving = ref(false)
const formRef = ref(null)

const form = reactive({
  code: '',
  name: '',
  sortOrder: 0,
  retentionDays: 90,
  secureDelete: false,
  defaultFlowCode: '',
  description: '',
  enabled: true
})

const rules = computed(() => ({
  code: editingId.value
    ? []
    : [
        { required: true, message: '请输入密级编码', trigger: 'blur' },
        { max: 50, message: '密级编码不能超过 50 个字符', trigger: 'blur' },
        { pattern: /^[A-Za-z0-9_-]+$/, message: '仅允许字母、数字、下划线和中划线', trigger: 'blur' }
      ],
  name: [
    { required: true, message: '请输入密级名称', trigger: 'blur' },
    { max: 50, message: '密级名称不能超过 50 个字符', trigger: 'blur' }
  ]
}))

const dialogTitle = computed(() => (editingId.value ? '编辑密级' : '新建密级'))

async function load() {
  loading.value = true
  try {
    levels.value = await securityLevelApi.adminList()
  } finally {
    loading.value = false
  }
}

async function loadFlows() {
  try {
    const data = await flowApi.options()
    flowOptions.value = Array.isArray(data) ? data : []
  } catch {
    flowOptions.value = []
  }
}

async function afterChange() {
  await load()
  // 同步刷新用户端密级缓存，保证新建任务下拉即时更新
  refreshLevelCache().catch(() => {})
}

function openCreate() {
  editingId.value = null
  Object.assign(form, {
    code: '',
    name: '',
    sortOrder: levels.value.length ? levels.value[levels.value.length - 1].sortOrder + 10 : 10,
    retentionDays: 90,
    secureDelete: false,
    defaultFlowCode: '',
    description: '',
    enabled: true
  })
  loadFlows()
  dialogVisible.value = true
}

function openEdit(row) {
  editingId.value = row.id
  Object.assign(form, {
    code: row.code,
    name: row.name,
    sortOrder: row.sortOrder,
    retentionDays: row.retentionDays,
    secureDelete: row.secureDelete,
    defaultFlowCode: row.defaultFlowCode || '',
    description: row.description || '',
    enabled: row.enabled
  })
  loadFlows()
  dialogVisible.value = true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const payload = {
      name: form.name.trim(),
      sortOrder: form.sortOrder,
      retentionDays: form.retentionDays,
      secureDelete: form.secureDelete,
      defaultFlowCode: form.defaultFlowCode || null,
      description: form.description?.trim() || null,
      enabled: form.enabled
    }
    if (editingId.value) {
      await securityLevelApi.update(editingId.value, payload)
      ElMessage.success('密级已更新')
    } else {
      await securityLevelApi.create({ ...payload, code: form.code.trim() })
      ElMessage.success('密级创建成功')
    }
    dialogVisible.value = false
    await afterChange()
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除密级「${row.name}」吗？内置密级与已被任务引用的密级不可删除。`,
      '删除密级',
      { type: 'warning', confirmButtonText: '确定删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  await securityLevelApi.remove(row.id)
  ElMessage.success('密级已删除')
  await afterChange()
}

onMounted(load)
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div>
        <div class="section-title" style="margin-bottom: 4px">密级管理</div>
        <div class="muted">维护数据密级：留存天数决定任务到期时间，到期后由“留存到期清理”任务删除接收区文件</div>
      </div>
      <el-button type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon> 新建密级
      </el-button>
    </div>

    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="当前版本到期清理为普通删除；安全擦除将在 B1b 加密存储落地后启用"
      style="margin-bottom: 12px"
    />

    <el-table v-loading="loading" :data="levels">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column label="编码" width="110">
        <template #default="{ row }"><span class="mono">{{ row.code }}</span></template>
      </el-table-column>
      <el-table-column prop="name" label="名称" width="130" />
      <el-table-column prop="sortOrder" label="排序" width="80" />
      <el-table-column label="留存" width="110">
        <template #default="{ row }">
          {{ row.retentionDays > 0 ? `${row.retentionDays} 天` : '永久' }}
        </template>
      </el-table-column>
      <el-table-column label="安全擦除" width="100">
        <template #default="{ row }">
          <el-tag :type="row.secureDelete ? 'warning' : 'info'" size="small" effect="plain">
            {{ row.secureDelete ? '要求' : '否' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="默认审批流" width="140">
        <template #default="{ row }">
          <span class="mono" style="font-size: 12px">{{ row.defaultFlowCode || '系统默认' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="说明" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="muted" style="font-size: 12px">{{ row.description || '-' }}</span>
        </template>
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
      <el-table-column label="操作" width="130" :fixed="isWide ? 'right' : false">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" :disabled="row.builtin" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px" :close-on-click-modal="false">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="100px">
        <el-form-item label="密级编码" prop="code">
          <el-input v-model="form.code" :disabled="Boolean(editingId)" placeholder="如 E，创建后不可修改" />
        </el-form-item>
        <el-form-item label="密级名称" prop="name">
          <el-input v-model="form.name" placeholder="如 绝密" />
        </el-form-item>
        <el-form-item label="排序号">
          <el-input-number v-model="form.sortOrder" :min="0" :max="9999" :step="10" />
          <span class="muted" style="margin-left: 10px">数值越小越靠前</span>
        </el-form-item>
        <el-form-item label="留存天数">
          <el-input-number v-model="form.retentionDays" :min="0" :max="3650" :step="1" />
          <span class="muted" style="margin-left: 10px">0 表示永久留存，不自动清理</span>
        </el-form-item>
        <el-form-item label="安全擦除">
          <el-switch v-model="form.secureDelete" active-text="要求" inactive-text="不要求" />
          <span class="muted" style="margin-left: 10px; font-size: 12px">B1a 仅记录标志，清理仍为普通删除</span>
        </el-form-item>
        <el-form-item label="默认审批流">
          <el-select v-model="form.defaultFlowCode" clearable placeholder="系统默认流程" style="width: 100%">
            <el-option v-for="item in flowOptions" :key="item.code" :label="item.name" :value="item.code" />
          </el-select>
          <div class="muted" style="font-size: 12px; width: 100%">创建任务未指定流程时按此密级选择，留空回退系统默认</div>
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="200" show-word-limit />
        </el-form-item>
        <el-form-item v-if="editingId" label="状态">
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