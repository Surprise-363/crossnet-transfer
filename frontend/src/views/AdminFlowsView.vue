<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { flowApi, userApi } from '../api'
import { useWideScreen } from '../composables/useWideScreen'

const isWide = useWideScreen()
const loading = ref(false)
const flows = ref([])
const users = ref([])
const dialogVisible = ref(false)
const editingId = ref(null)
const saving = ref(false)
const formRef = ref(null)

const form = reactive({
  code: '',
  name: '',
  description: '',
  enabled: true,
  nodes: []
})

const rules = computed(() => ({
  code: editingId.value
    ? []
    : [
        { required: true, message: '请输入流程编码', trigger: 'blur' },
        { max: 50, message: '流程编码不能超过 50 个字符', trigger: 'blur' }
      ],
  name: [
    { required: true, message: '请输入流程名称', trigger: 'blur' },
    { max: 50, message: '流程名称不能超过 50 个字符', trigger: 'blur' }
  ]
}))

const dialogTitle = computed(() => (editingId.value ? '编辑审批流' : '新建审批流'))

// USER 类型节点存储用户 ID（字符串），与后端 approverValue 字符串契约保持一致
const userOptions = computed(() =>
  users.value.map((item) => ({
    value: String(item.id),
    label: `${item.displayName}（${item.username}）`
  }))
)

async function load() {
  loading.value = true
  try {
    flows.value = await flowApi.adminList()
  } finally {
    loading.value = false
  }
}

async function loadUsers() {
  users.value = await userApi.list()
}

function newNode() {
  const nextOrder = form.nodes.reduce((max, node) => Math.max(max, Number(node.nodeOrder) || 0), 0) + 1
  return { nodeOrder: nextOrder, name: '', approverType: 'PERMISSION', approverValue: '', signType: 'ANY' }
}

function openCreate() {
  editingId.value = null
  Object.assign(form, { code: '', name: '', description: '', enabled: true, nodes: [] })
  form.nodes.push(newNode())
  dialogVisible.value = true
}

function openEdit(row) {
  editingId.value = row.id
  Object.assign(form, {
    code: row.code,
    name: row.name,
    description: row.description || '',
    enabled: row.enabled,
    nodes: (row.nodes || []).map((node) => ({
      nodeOrder: node.nodeOrder,
      name: node.name || '',
      approverType: node.approverType || 'PERMISSION',
      approverValue: node.approverValue == null ? '' : String(node.approverValue),
      signType: node.signType || 'ANY'
    }))
  })
  dialogVisible.value = true
}

function addNode() {
  form.nodes.push(newNode())
}

function removeNode(index) {
  form.nodes.splice(index, 1)
}

function onApproverTypeChange(node) {
  node.approverValue = ''
}

function validateNodes() {
  if (!form.nodes.length) {
    ElMessage.warning('请至少添加一个审批节点')
    return false
  }
  const orders = new Set()
  for (const node of form.nodes) {
    const order = Number(node.nodeOrder)
    if (!Number.isInteger(order) || order < 1) {
      ElMessage.warning('节点序号必须为正整数')
      return false
    }
    if (orders.has(order)) {
      ElMessage.warning('节点序号不能重复')
      return false
    }
    orders.add(order)
    if (!node.name?.trim()) {
      ElMessage.warning('请填写每个节点的名称')
      return false
    }
    if (!String(node.approverValue ?? '').trim()) {
      ElMessage.warning(node.approverType === 'USER' ? '请为每个节点选择审批用户' : '请填写每个节点的审批权限编码')
      return false
    }
  }
  return true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  if (!validateNodes()) return
  saving.value = true
  try {
    const nodes = [...form.nodes]
      .sort((a, b) => Number(a.nodeOrder) - Number(b.nodeOrder))
      .map((node) => ({
        nodeOrder: Number(node.nodeOrder),
        name: node.name.trim(),
        approverType: node.approverType,
        approverValue: String(node.approverValue).trim(),
        signType: node.signType
      }))
    if (editingId.value) {
      await flowApi.update(editingId.value, {
        name: form.name.trim(),
        description: form.description.trim() || null,
        enabled: form.enabled,
        nodes
      })
      ElMessage.success('审批流已更新')
    } else {
      await flowApi.create({
        code: form.code.trim(),
        name: form.name.trim(),
        description: form.description.trim() || null,
        nodes
      })
      ElMessage.success('审批流创建成功')
    }
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(`确定删除审批流「${row.name}」吗？删除后不可恢复。`, '删除审批流', {
      type: 'warning', confirmButtonText: '确定删除', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await flowApi.remove(row.id)
  ElMessage.success('审批流已删除')
  await load()
}

onMounted(() => {
  load()
  loadUsers().catch(() => {})
})
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div>
        <div class="section-title" style="margin-bottom: 4px">审批流管理</div>
        <div class="muted">定义多级审批节点；内置流程不可删除，使用中的流程后端会拒绝删除</div>
      </div>
      <el-button type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon> 新建审批流
      </el-button>
    </div>

    <el-table v-loading="loading" :data="flows">
      <el-table-column prop="id" label="ID" width="70" />
      <el-table-column label="流程编码" width="150">
        <template #default="{ row }"><span class="mono">{{ row.code }}</span></template>
      </el-table-column>
      <el-table-column prop="name" label="流程名称" min-width="140" />
      <el-table-column label="说明" min-width="180" show-overflow-tooltip>
        <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ row.description || '-' }}</span></template>
      </el-table-column>
      <el-table-column label="节点数" width="90">
        <template #default="{ row }">{{ row.nodes?.length ?? 0 }}</template>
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

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="860px" :close-on-click-modal="false">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="90px">
        <el-form-item label="流程编码" prop="code">
          <el-input v-model="form.code" :disabled="Boolean(editingId)" placeholder="如 TWO_LEVEL，创建后不可修改" />
        </el-form-item>
        <el-form-item label="流程名称" prop="name">
          <el-input v-model="form.name" placeholder="如 两级审批" />
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="200" show-word-limit placeholder="流程适用场景说明，可留空" />
        </el-form-item>
        <el-form-item v-if="editingId" label="状态">
          <el-switch v-model="form.enabled" active-text="启用" inactive-text="停用" />
        </el-form-item>
        <el-form-item label="审批节点">
          <div style="width: 100%">
            <el-table :data="form.nodes" size="small" border>
              <el-table-column label="序号" width="90">
                <template #default="{ row }">
                  <el-input-number v-model="row.nodeOrder" :min="1" :max="99" :controls="false" style="width: 60px" />
                </template>
              </el-table-column>
              <el-table-column label="节点名称" min-width="130">
                <template #default="{ row }">
                  <el-input v-model="row.name" maxlength="50" placeholder="如 部门审批" />
                </template>
              </el-table-column>
              <el-table-column label="审批人类型" width="125">
                <template #default="{ row }">
                  <el-select v-model="row.approverType" @change="onApproverTypeChange(row)">
                    <el-option label="按权限" value="PERMISSION" />
                    <el-option label="指定用户" value="USER" />
                  </el-select>
                </template>
              </el-table-column>
              <el-table-column label="审批人" min-width="190">
                <template #default="{ row }">
                  <el-select
                    v-if="row.approverType === 'USER'"
                    v-model="row.approverValue"
                    filterable
                    placeholder="请选择用户"
                    style="width: 100%"
                  >
                    <el-option v-for="item in userOptions" :key="item.value" :label="item.label" :value="item.value" />
                  </el-select>
                  <el-input v-else v-model="row.approverValue" placeholder="权限编码，如 task:approve" />
                </template>
              </el-table-column>
              <el-table-column label="签署方式" width="110">
                <template #default="{ row }">
                  <el-select v-model="row.signType">
                    <el-option label="或签" value="ANY" />
                    <el-option label="会签" value="ALL" />
                  </el-select>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="70">
                <template #default="{ $index }">
                  <el-button link type="danger" @click="removeNode($index)">删除</el-button>
                </template>
              </el-table-column>
            </el-table>
            <el-button style="margin-top: 8px" @click="addNode">
              <el-icon style="margin-right: 4px"><Plus /></el-icon> 添加节点
            </el-button>
            <div class="muted" style="font-size: 12px; margin-top: 4px">
              或签：任一审批人通过即可进入下一节点；会签：需全部审批人通过
            </div>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>