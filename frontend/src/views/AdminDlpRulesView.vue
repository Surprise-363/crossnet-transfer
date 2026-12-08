<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { dlpApi } from '../api'
import { useWideScreen } from '../composables/useWideScreen'

const isWide = useWideScreen()

const loading = ref(false)
const rules = ref([])
const dialogVisible = ref(false)
const editingId = ref(null)
const saving = ref(false)
const formRef = ref(null)

const form = reactive({
  name: '',
  pattern: '',
  severity: 'MEDIUM',
  action: 'WARN',
  enabled: true,
  description: ''
})

const tester = reactive({
  pattern: '',
  sample: '',
  testing: false,
  result: null
})

const severityMeta = {
  HIGH: { label: '高', type: 'danger' },
  MEDIUM: { label: '中', type: 'warning' },
  LOW: { label: '低', type: 'info' }
}

const dialogTitle = computed(() => (editingId.value ? '编辑 DLP 规则' : '新建 DLP 规则'))

const formRules = {
  name: [
    { required: true, message: '请输入规则名', trigger: 'blur' },
    { max: 120, message: '规则名不能超过 120 个字符', trigger: 'blur' }
  ],
  pattern: [
    { required: true, message: '请输入正则表达式', trigger: 'blur' },
    { max: 500, message: '正则表达式不能超过 500 个字符', trigger: 'blur' }
  ]
}

function severityOf(value) {
  return severityMeta[value] || { label: value, type: 'info' }
}

async function load() {
  loading.value = true
  try {
    rules.value = await dlpApi.list()
  } finally {
    loading.value = false
  }
}

function openCreate() {
  editingId.value = null
  Object.assign(form, {
    name: '',
    pattern: '',
    severity: 'MEDIUM',
    action: 'WARN',
    enabled: true,
    description: ''
  })
  dialogVisible.value = true
}

function openEdit(row) {
  editingId.value = row.id
  Object.assign(form, {
    name: row.name,
    pattern: row.pattern,
    severity: row.severity,
    action: row.action,
    enabled: row.enabled,
    description: row.description || ''
  })
  dialogVisible.value = true
}

async function save() {
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const payload = {
      name: form.name.trim(),
      pattern: form.pattern.trim(),
      severity: form.severity,
      action: form.action,
      enabled: form.enabled,
      description: form.description?.trim() || null
    }
    if (editingId.value) {
      await dlpApi.update(editingId.value, payload)
      ElMessage.success('DLP 规则已更新')
    } else {
      await dlpApi.create(payload)
      ElMessage.success('DLP 规则创建成功')
    }
    dialogVisible.value = false
    await load()
  } finally {
    saving.value = false
  }
}

async function remove(row) {
  try {
    await ElMessageBox.confirm(
      `确定删除规则「${row.name}」吗？删除后重启服务时内置种子规则会重新初始化。`,
      '删除 DLP 规则',
      { type: 'warning', confirmButtonText: '确定删除', cancelButtonText: '取消' }
    )
  } catch {
    return
  }
  await dlpApi.remove(row.id)
  ElMessage.success('规则已删除')
  await load()
}

async function runTest() {
  if (!tester.pattern?.trim()) {
    ElMessage.warning('请先填写正则表达式')
    return
  }
  tester.testing = true
  try {
    tester.result = await dlpApi.test(tester.pattern.trim(), tester.sample || '')
  } catch {
    tester.result = null
  } finally {
    tester.testing = false
  }
}

function applyRuleToTester(row) {
  tester.pattern = row.pattern
  tester.result = null
}

onMounted(load)
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div>
        <div class="section-title" style="margin-bottom: 4px">DLP 规则库</div>
        <div class="muted">上传合片后对明文抽取文本逐条匹配；只记录规则名与命中次数，不保存匹配原文</div>
      </div>
      <el-button type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon> 新建规则
      </el-button>
    </div>

    <el-alert
      type="warning"
      :closable="false"
      show-icon
      title="默认全部告警放行（WARN）；仅当规则动作为 BLOCK 时命中会清理文件并拒绝上传完成。二进制与图片不做 OCR，抽取失败按 SKIPPED 放行"
      style="margin-bottom: 12px"
    />

    <el-table v-loading="loading" :data="rules">
      <el-table-column prop="id" label="ID" width="64" />
      <el-table-column label="规则名" width="140" show-overflow-tooltip>
        <template #default="{ row }">{{ row.name }}</template>
      </el-table-column>
      <el-table-column label="严重级别" width="96">
        <template #default="{ row }">
          <el-tag :type="severityOf(row.severity).type" size="small" effect="plain">
            {{ severityOf(row.severity).label }} · {{ row.severity }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="处置" width="96">
        <template #default="{ row }">
          <el-tag :type="row.action === 'BLOCK' ? 'danger' : 'success'" size="small" effect="light">
            {{ row.action === 'BLOCK' ? '阻断' : '告警' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="正则表达式" min-width="200" show-overflow-tooltip>
        <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.pattern }}</span></template>
      </el-table-column>
      <el-table-column label="说明" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          <span class="muted" style="font-size: 12px">{{ row.description || '-' }}</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="88">
        <template #default="{ row }">
          <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="light">
            {{ row.enabled ? '启用' : '停用' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="150" :fixed="isWide ? 'right' : false">
        <template #default="{ row }">
          <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
          <el-button link type="primary" @click="applyRuleToTester(row)">试用</el-button>
          <el-button link type="danger" @click="remove(row)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="panel" style="margin-top: 16px; padding: 16px">
      <div class="section-title">正则在线测试</div>
      <div class="muted" style="font-size: 12px; margin-bottom: 10px">
        样例文本仅在服务端内存中匹配，返回是否命中与次数，不回显匹配内容。
      </div>
      <el-form label-width="90px">
        <el-form-item label="正则表达式">
          <el-input v-model="tester.pattern" placeholder="例如 \b1[3-9]\d{9}\b" maxlength="500" clearable />
        </el-form-item>
        <el-form-item label="样例文本">
          <el-input
            v-model="tester.sample"
            type="textarea"
            :rows="4"
            maxlength="20000"
            show-word-limit
            placeholder="粘贴一段样例文本，例如：联系手机 13800138000"
          />
        </el-form-item>
        <el-form-item label="测试结果">
          <div>
            <el-button type="primary" :loading="tester.testing" @click="runTest">执行测试</el-button>
            <template v-if="tester.result">
              <el-tag
                :type="tester.result.matched ? 'danger' : 'success'"
                size="small"
                effect="light"
                style="margin-left: 10px"
              >
                {{ tester.result.matched ? `命中 ${tester.result.matchCount} 次` : '未匹配' }}
              </el-tag>
            </template>
          </div>
        </el-form-item>
      </el-form>
    </div>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px" :close-on-click-modal="false">
      <el-form ref="formRef" :model="form" :rules="formRules" label-width="96px">
        <el-form-item label="规则名" prop="name">
          <el-input v-model="form.name" maxlength="120" show-word-limit placeholder="如 客户手机号" />
        </el-form-item>
        <el-form-item label="正则表达式" prop="pattern">
          <el-input v-model="form.pattern" maxlength="500" placeholder="Java 正则，如 \b1[3-9]\d{9}\b" />
        </el-form-item>
        <el-form-item label="严重级别">
          <el-select v-model="form.severity" style="width: 100%">
            <el-option label="低（LOW）" value="LOW" />
            <el-option label="中（MEDIUM）" value="MEDIUM" />
            <el-option label="高（HIGH）" value="HIGH" />
          </el-select>
        </el-form-item>
        <el-form-item label="命中处置">
          <el-radio-group v-model="form.action">
            <el-radio value="WARN">告警放行（WARN）</el-radio>
            <el-radio value="BLOCK">阻断（BLOCK）</el-radio>
          </el-radio-group>
          <div class="muted" style="font-size: 12px; width: 100%">
            BLOCK 命中会清理隔离区文件、拒绝上传完成并写审计
          </div>
        </el-form-item>
        <el-form-item label="说明">
          <el-input v-model="form.description" type="textarea" :rows="2" maxlength="500" show-word-limit />
        </el-form-item>
        <el-form-item label="状态">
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