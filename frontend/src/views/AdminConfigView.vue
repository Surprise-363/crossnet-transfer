<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi } from '../api'

const loading = ref(false)
const items = ref([])
const dialogVisible = ref(false)
const saving = ref(false)
const editing = ref(null)
const editValue = ref('')

async function load() {
  loading.value = true
  try {
    items.value = await adminApi.configCatalog()
  } finally {
    loading.value = false
  }
}

function openEdit(item) {
  editing.value = item
  editValue.value = String(item.value ?? item.defaultValue ?? '')
  dialogVisible.value = true
}

async function save() {
  saving.value = true
  try {
    await adminApi.updateConfig(editing.value.key, editValue.value)
    ElMessage.success('配置已保存，运行时生效')
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function reset(item) {
  await adminApi.updateConfig(item.key, '')
  ElMessage.success('已恢复默认值')
  await load()
}

onMounted(load)
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div>
        <div class="section-title" style="margin-bottom: 4px">系统配置</div>
        <div class="muted">数据库覆盖优先于环境变量默认值；保存后运行时生效，无需重启</div>
      </div>
      <el-button @click="load">
        <el-icon style="margin-right: 4px"><Refresh /></el-icon> 刷新
      </el-button>
    </div>

    <el-table v-loading="loading" :data="items">
      <el-table-column label="配置项" min-width="240">
        <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.key }}</span></template>
      </el-table-column>
      <el-table-column label="分组" width="110">
        <template #default="{ row }">{{ row.group || row.groupName || '-' }}</template>
      </el-table-column>
      <el-table-column label="说明" min-width="180" show-overflow-tooltip>
        <template #default="{ row }">{{ row.description || '-' }}</template>
      </el-table-column>
      <el-table-column label="当前值" min-width="160" show-overflow-tooltip>
        <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.value }}</span></template>
      </el-table-column>
      <el-table-column label="默认值" min-width="140" show-overflow-tooltip>
        <template #default="{ row }"><span class="muted mono" style="font-size: 12px">{{ row.defaultValue }}</span></template>
      </el-table-column>
      <el-table-column label="来源" width="90">
        <template #default="{ row }">
          <el-tag :type="row.overridden ? 'warning' : 'info'" size="small" effect="plain">
            {{ row.overridden ? '已覆盖' : '默认' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="130" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button v-if="row.overridden" link type="warning" @click="reset(row)">重置</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="dialogVisible" title="编辑配置" width="520px" :close-on-click-modal="false">
      <el-form label-width="80px">
        <el-form-item label="配置项">
          <el-input :model-value="editing?.key" disabled />
        </el-form-item>
        <el-form-item label="说明">
          <span class="muted">{{ editing?.description }}</span>
        </el-form-item>
        <el-form-item label="值">
          <el-input v-model="editValue" placeholder="留空表示恢复默认" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>