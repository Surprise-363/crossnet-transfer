<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { zoneApi } from '../api'
import { useWideScreen } from '../composables/useWideScreen'
import { useZones } from '../composables/useZones'

const isWide = useWideScreen()
const { refresh: refreshZoneCache } = useZones()
const loading = ref(false)
const zones = ref([])
const dialogVisible = ref(false)
const editingId = ref(null)
const saving = ref(false)
const formRef = ref(null)

const form = reactive({
  code: '',
  name: '',
  description: '',
  enabled: true,
  ipRanges: '',
  excludeRanges: ''
})

// 后端以逗号分隔存储，编辑时转为每行一个 CIDR 便于阅读
function rangesToLines(text) {
  return (text || '').split(/[,;\s]+/).filter(Boolean).join('\n')
}

const rules = computed(() => ({
  code: editingId.value
    ? []
    : [
        { required: true, message: '请输入区域编码', trigger: 'blur' },
        { max: 50, message: '区域编码不能超过 50 个字符', trigger: 'blur' }
      ],
  name: [
    { required: true, message: '请输入区域名称', trigger: 'blur' },
    { max: 50, message: '区域名称不能超过 50 个字符', trigger: 'blur' }
  ]
}))

const dialogTitle = computed(() => (editingId.value ? '编辑区域' : '新建区域'))

async function load() {
  loading.value = true
  try {
    zones.value = await zoneApi.adminList()
  } finally {
    loading.value = false
  }
}

async function afterChange() {
  await load()
  // 同步刷新全局区域缓存，保证其它页面的区域名称即时更新
  refreshZoneCache().catch(() => {})
}

function openCreate() {
  editingId.value = null
  Object.assign(form, { code: '', name: '', description: '', enabled: true, ipRanges: '', excludeRanges: '' })
  dialogVisible.value = true
}

function openEdit(row) {
  editingId.value = row.id
  Object.assign(form, {
    code: row.code,
    name: row.name,
    description: row.description || '',
    enabled: row.enabled,
    ipRanges: rangesToLines(row.ipRanges),
    excludeRanges: rangesToLines(row.excludeRanges)
  })
  dialogVisible.value = true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    if (editingId.value) {
      await zoneApi.update(editingId.value, {
        name: form.name.trim(),
        description: form.description.trim() || null,
        enabled: form.enabled,
        // 传空串（而非 null）以便清空已配置的 IP 段；null 在后端表示“保持原值”
        ipRanges: form.ipRanges.trim(),
        excludeRanges: form.excludeRanges.trim()
      })
      ElMessage.success('区域已更新')
    } else {
      await zoneApi.create({
        code: form.code.trim(),
        name: form.name.trim(),
        description: form.description.trim() || null,
        ipRanges: form.ipRanges.trim(),
        excludeRanges: form.excludeRanges.trim()
      })
      ElMessage.success('区域创建成功')
    }
    dialogVisible.value = false
    await afterChange()
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`确定删除区域「${row.name}」吗？删除后不可恢复。`, '删除区域', {
      type: 'warning', confirmButtonText: '确定删除', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await zoneApi.remove(row.id)
  ElMessage.success('区域已删除')
  await afterChange()
}

onMounted(load)
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div>
        <div class="section-title" style="margin-bottom: 4px">区域管理</div>
        <div class="muted">维护跨网传输的网络区域；内置区域不可删除</div>
      </div>
      <el-button type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon> 新建区域
      </el-button>
    </div>

    <el-table v-loading="loading" :data="zones">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column label="区域编码" width="150">
        <template #default="{ row }"><span class="mono">{{ row.code }}</span></template>
      </el-table-column>
      <el-table-column prop="name" label="区域名称" min-width="140" />
      <el-table-column label="IP 段" min-width="200">
        <template #default="{ row }">
          <div class="mono" style="font-size: 12px">{{ row.ipRanges || '-' }}</div>
          <div v-if="row.excludeRanges" class="muted" style="font-size: 11px">排除：{{ row.excludeRanges }}</div>
        </template>
      </el-table-column>
      <el-table-column label="说明" min-width="200" show-overflow-tooltip>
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
      <el-table-column label="操作" width="130" :fixed="isWide ? 'right' : false">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button link type="danger" :disabled="row.builtin" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="520px" :close-on-click-modal="false">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="区域编码" prop="code">
          <el-input v-model="form.code" :disabled="Boolean(editingId)" placeholder="如 DMZ，创建后不可修改" />
        </el-form-item>
        <el-form-item label="区域名称" prop="name">
          <el-input v-model="form.name" placeholder="如 隔离区" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="200" show-word-limit placeholder="区域用途说明，可留空" />
        </el-form-item>
        <el-form-item label="IP 段">
          <el-input
            v-model="form.ipRanges"
            type="textarea"
            :rows="3"
            placeholder="每行一个 CIDR，如 192.168.113.0/24；登录 IP 命中即归属该区域，允许与其它区域重叠"
          />
        </el-form-item>
        <el-form-item label="排除 IP 段">
          <el-input
            v-model="form.excludeRanges"
            type="textarea"
            :rows="2"
            placeholder="每行一个 CIDR，命中则即使落在 IP 段内也不归属该区域，可留空"
          />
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