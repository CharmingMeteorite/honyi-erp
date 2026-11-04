<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Download, Upload } from '@element-plus/icons-vue'
import {
  api, downloadBusinessImportResult, downloadBusinessImportTemplate,
} from '../../lib/api.js'
import { createRequestId } from '../../lib/request-id.js'

const today = () => {
  const date = new Date()
  return `${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, '0')}-${String(date.getDate()).padStart(2, '0')}`
}
const snapshotDate = ref(today())
const importFile = ref(null)
const requestId = ref('')
const preview = ref(null)
const previewLoading = ref(false)
const applying = ref(false)
const rowFilter = ref('ALL')
const batches = ref([])
const batchTotal = ref(0)
const batchLoading = ref(false)
const batchDetail = ref(null)
const batchDetailVisible = ref(false)
const filters = reactive({ page: 1, size: 20 })

const statusLabels = {
  PENDING_CREATE: '待新增',
  CREATED: '已新增',
  SKIP: '已一致',
  CONFLICT: '冲突',
  PERMISSION_DENIED: '权限不足',
  DEPENDENCY_BLOCKED: '依赖阻断',
  FAILED: '失败',
  RUNNING: '执行中',
  COMPLETED: '已完成',
  COMPLETED_WITH_ISSUES: '完成但有异常',
}
const isProblem = status => ['CONFLICT', 'PERMISSION_DENIED', 'DEPENDENCY_BLOCKED', 'FAILED'].includes(status)
const visibleRows = computed(() => {
  const rows = preview.value?.rows || []
  return rowFilter.value === 'PROBLEM' ? rows.filter(row => isProblem(row.resultStatus)) : rows
})
const sheetRows = computed(() => Object.entries(preview.value?.sheets || {}).map(([name, values]) => ({ name, ...values })))
const hasPending = computed(() => (preview.value?.createRows || 0) > 0)

function saveBlob(blob, filename) {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  document.body.appendChild(link)
  link.click()
  link.remove()
  setTimeout(() => URL.revokeObjectURL(url), 60_000)
}
async function downloadTemplate() {
  try {
    saveBlob(await downloadBusinessImportTemplate(), '完整业务数据导入模板.xlsx')
  } catch (error) { ElMessage.error(error.message) }
}
async function selectFile(uploadFile) {
  const file = uploadFile.raw
  if (!file) return
  if (!file.name.toLowerCase().endsWith('.xlsx')) {
    ElMessage.warning('请选择系统提供的 .xlsx 模板')
    return
  }
  importFile.value = file
  preview.value = null
  requestId.value = createRequestId()
  previewLoading.value = true
  try {
    preview.value = await api.previewBusinessImport(file, snapshotDate.value)
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    previewLoading.value = false
  }
}
async function applyImport() {
  if (!importFile.value || !preview.value || applying.value || !hasPending.value) return
  try {
    await ElMessageBox.confirm(
      `快照日期 ${snapshotDate.value}。将导入 ${preview.value.createRows} 条合法记录，${preview.value.problemRows} 条问题记录不会写入。是否继续？`,
      '确认完整业务数据导入',
      { type: 'warning', confirmButtonText: '确认导入', cancelButtonText: '取消' },
    )
    applying.value = true
    const result = await api.applyBusinessImport(
      importFile.value, snapshotDate.value, preview.value.fileSha256, requestId.value,
    )
    preview.value = result
    ElMessage.success(`导入完成，新增 ${result.createRows} 条，问题 ${result.problemRows} 条`)
    await loadBatches()
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') ElMessage.error(error.message)
  } finally {
    applying.value = false
  }
}
async function loadBatches() {
  batchLoading.value = true
  try {
    const data = await api.businessImports(filters)
    batches.value = data.list || []
    batchTotal.value = data.total || 0
  } catch (error) {
    ElMessage.error(error.message)
  } finally {
    batchLoading.value = false
  }
}
async function openBatch(row) {
  try {
    batchDetail.value = await api.businessImport(row.id)
    batchDetailVisible.value = true
  } catch (error) { ElMessage.error(error.message) }
}
async function downloadResult(row) {
  try {
    saveBlob(await downloadBusinessImportResult(row.id || row.batchId), `业务数据导入结果-${row.batchNo}.xlsx`)
  } catch (error) { ElMessage.error(error.message) }
}
onMounted(loadBatches)
</script>

<template>
  <div class="page import-page">
    <div class="page-head">
      <div>
        <h2>完整业务数据导入</h2>
        <p class="page-subtitle">使用一个工作簿导入当前部门、仓库、主数据、设备和库存快照</p>
      </div>
      <el-button @click="downloadTemplate"><el-icon><Download /></el-icon>下载 Excel 模板</el-button>
    </div>
    <el-alert type="info" :closable="false" show-icon title="只导入当前状态，不重建历史单据。已有记录内容一致时跳过，不一致时进入冲突清单，不会覆盖。设备人员未提供时保持为空。" />

    <section class="import-start">
      <div class="import-field">
        <span>快照日期</span>
        <el-date-picker v-model="snapshotDate" type="date" value-format="YYYY-MM-DD" :disabled-date="date => date.getTime() > Date.now()" />
      </div>
      <el-upload :auto-upload="false" :show-file-list="false" accept=".xlsx" :on-change="selectFile">
        <el-button type="primary" :disabled="previewLoading || applying"><el-icon><Upload /></el-icon>选择 Excel 并预检</el-button>
      </el-upload>
      <span v-if="importFile" class="file-name">{{ importFile.name }}</span>
    </section>
    <div v-if="previewLoading" class="import-loading"><el-skeleton :rows="4" animated /></div>

    <template v-if="preview">
      <section class="summary-grid">
        <div><small>总行数</small><strong>{{ preview.totalRows }}</strong></div>
        <div class="create"><small>待新增</small><strong>{{ preview.createRows }}</strong></div>
        <div class="skip"><small>已一致</small><strong>{{ preview.skipRows }}</strong></div>
        <div class="problem"><small>问题行</small><strong>{{ preview.problemRows }}</strong></div>
        <div><small>完成</small><strong>{{ preview.completedRows }}</strong></div>
      </section>
      <div class="preview-actions">
        <el-tag v-if="preview.status" :type="preview.status === 'COMPLETED' ? 'success' : preview.status === 'COMPLETED_WITH_ISSUES' ? 'warning' : 'info'">
          {{ statusLabels[preview.status] || preview.status }}
        </el-tag>
        <span v-if="preview.batchNo" class="record-code">{{ preview.batchNo }}</span>
        <span class="muted">快照日期：{{ preview.snapshotDate }}</span>
        <span class="muted">文件 SHA-256：{{ preview.fileSha256 }}</span>
        <el-button v-if="preview.batchId" @click="downloadResult(preview)">下载完整结果</el-button>
      </div>
      <el-alert v-if="!preview.importable && !preview.batchId" type="warning" :closable="false" title="当前工作簿没有可新增记录，请先处理问题或确认已有数据是否已一致。" />
      <el-alert v-else-if="preview.problemRows" type="warning" :closable="false" title="问题行不会阻断其他合法行。确认后将一次提交所有待新增记录。" />
      <el-alert v-else-if="preview.importable" type="success" :closable="false" title="预检通过，可以导入。" />

      <div class="result-heading"><strong>工作表汇总</strong><span>失败、冲突、权限和依赖问题分开展示</span></div>
      <el-table :data="sheetRows" class="sheet-summary">
        <el-table-column prop="name" label="工作表" min-width="130" />
        <el-table-column prop="total" label="总行数" width="90" />
        <el-table-column prop="create" label="新增" width="90" />
        <el-table-column prop="skip" label="一致" width="90" />
        <el-table-column prop="conflict" label="冲突" width="90" />
        <el-table-column prop="permissionDenied" label="权限" width="90" />
        <el-table-column prop="dependencyBlocked" label="依赖阻断" width="100" />
        <el-table-column prop="failed" label="失败" width="90" />
      </el-table>

      <div class="result-heading row-heading">
        <strong>逐行预检结果</strong>
        <el-radio-group v-model="rowFilter" size="small">
          <el-radio-button value="ALL">全部</el-radio-button>
          <el-radio-button value="PROBLEM">只看问题</el-radio-button>
        </el-radio-group>
        <span v-if="preview.rowsTruncated" class="muted">界面仅显示部分行，完整体检见结果文件</span>
      </div>
      <el-table :data="visibleRows" max-height="460">
        <el-table-column prop="sheetName" label="工作表" width="110" />
        <el-table-column prop="excelRow" label="Excel行" width="85" />
        <el-table-column prop="objectName" label="对象" min-width="170" show-overflow-tooltip />
        <el-table-column prop="businessKey" label="编码/键" min-width="150" show-overflow-tooltip />
        <el-table-column label="结果" width="105">
          <template #default="{ row }"><el-tag :type="isProblem(row.resultStatus) ? 'danger' : row.resultStatus === 'SKIP' ? 'info' : 'success'">{{ statusLabels[row.resultStatus] || row.resultStatus }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="message" label="说明" min-width="280" show-overflow-tooltip />
        <el-table-column prop="targetId" label="目标ID" width="90" />
      </el-table>
      <div class="confirm-bar">
        <el-button @click="downloadResult(preview)" v-if="preview.batchId">下载导入结果</el-button>
        <el-button type="primary" :loading="applying" :disabled="!hasPending || !!preview.batchId" @click="applyImport">
          一键导入合法记录
        </el-button>
      </div>
    </template>

    <section class="history-section">
      <div class="result-heading">
        <strong>导入批次历史</strong>
        <span>共 {{ batchTotal }} 个批次</span>
        <el-button link :loading="batchLoading" @click="loadBatches">刷新</el-button>
      </div>
      <el-table v-loading="batchLoading" :data="batches">
        <el-table-column prop="batchNo" label="批次号" min-width="250" show-overflow-tooltip />
        <el-table-column prop="snapshotDate" label="快照日期" width="120" />
        <el-table-column label="状态" width="120"><template #default="{ row }"><el-tag :type="row.status === 'COMPLETED' ? 'success' : row.status === 'COMPLETED_WITH_ISSUES' ? 'warning' : 'info'">{{ statusLabels[row.status] || row.status }}</el-tag></template></el-table-column>
        <el-table-column prop="createRows" label="新增" width="80" />
        <el-table-column prop="skipRows" label="一致" width="80" />
        <el-table-column prop="problemRows" label="问题" width="80" />
        <el-table-column prop="operatorName" label="操作人" width="110" />
        <el-table-column prop="startedAt" label="开始时间" min-width="170" />
        <el-table-column label="操作" width="190" fixed="right"><template #default="{ row }"><el-button link @click="openBatch(row)">详情</el-button><el-button link @click="downloadResult(row)">结果文件</el-button></template></el-table-column>
      </el-table>
      <el-pagination v-model:current-page="filters.page" v-model:page-size="filters.size" :total="batchTotal" layout="total, sizes, prev, pager, next" @current-change="loadBatches" @size-change="filters.page = 1; loadBatches()" />
    </section>

    <el-dialog v-model="batchDetailVisible" title="导入批次详情" width="min(1100px, 96vw)">
      <template v-if="batchDetail">
        <el-descriptions :column="3" border>
          <el-descriptions-item label="批次号">{{ batchDetail.batchNo }}</el-descriptions-item>
          <el-descriptions-item label="快照日期">{{ batchDetail.snapshotDate }}</el-descriptions-item>
          <el-descriptions-item label="状态">{{ statusLabels[batchDetail.status] || batchDetail.status }}</el-descriptions-item>
          <el-descriptions-item label="新增">{{ batchDetail.createRows }}</el-descriptions-item>
          <el-descriptions-item label="一致">{{ batchDetail.skipRows }}</el-descriptions-item>
          <el-descriptions-item label="问题">{{ batchDetail.problemRows }}</el-descriptions-item>
        </el-descriptions>
        <el-table :data="batchDetail.rows" max-height="440" class="batch-detail-table">
          <el-table-column prop="sheetName" label="工作表" width="110" />
          <el-table-column prop="excelRow" label="行" width="70" />
          <el-table-column prop="objectName" label="对象" min-width="170" />
          <el-table-column label="结果" width="105"><template #default="{ row }">{{ statusLabels[row.resultStatus] || row.resultStatus }}</template></el-table-column>
          <el-table-column prop="message" label="说明" min-width="280" show-overflow-tooltip />
        </el-table>
      </template>
      <template #footer><el-button @click="batchDetailVisible = false">关闭</el-button><el-button v-if="batchDetail" @click="downloadResult(batchDetail)">下载结果文件</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page-subtitle { margin: 7px 0 0; color: var(--text-secondary); font-size: 13px; }
.import-start { display: flex; align-items: end; gap: 14px; flex-wrap: wrap; margin: 18px 0; padding: 18px; border: 1px solid var(--line); border-radius: 10px; background: var(--surface-subtle); }
.import-field { display: grid; gap: 7px; color: var(--text-secondary); font-size: 13px; }
.file-name { max-width: 420px; overflow: hidden; color: var(--text-secondary); text-overflow: ellipsis; white-space: nowrap; }
.import-loading { padding: 30px 0; }
.summary-grid { display: grid; grid-template-columns: repeat(5, minmax(120px, 1fr)); gap: 12px; margin: 16px 0; }
.summary-grid > div { display: grid; gap: 8px; padding: 16px; border: 1px solid var(--line); border-radius: 9px; background: var(--surface); }
.summary-grid small { color: var(--text-muted); }
.summary-grid strong { font-size: 25px; }
.summary-grid .create strong { color: var(--brand); }
.summary-grid .skip strong { color: var(--success, #22a06b); }
.summary-grid .problem strong { color: var(--danger, #d53f3f); }
.preview-actions { display: flex; align-items: center; gap: 13px; flex-wrap: wrap; margin: 14px 0; }
.sheet-summary { margin-bottom: 20px; }
.row-heading { gap: 12px; }
.confirm-bar { display: flex; justify-content: flex-end; gap: 10px; margin: 16px 0 26px; }
.history-section { margin-top: 28px; }
.batch-detail-table { margin-top: 16px; }
@media (max-width: 760px) {
  .summary-grid { grid-template-columns: repeat(2, 1fr); }
  .import-start { align-items: stretch; }
}
</style>
