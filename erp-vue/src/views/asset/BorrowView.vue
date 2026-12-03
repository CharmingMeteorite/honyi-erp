<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../../lib/api.js'
import { hasPermission } from '../../lib/auth.js'
import { statusTagType } from '../../lib/status.js'

const rows = ref([])
const total = ref(0)
const loading = ref(false)
const loadError = ref('')
const filters = reactive({ status: '', keyword: '', overdue: false, page: 1, size: 20 })

const createVisible = ref(false)
const saving = ref(false)
const form = reactive({
  borrowerMode: 'INTERNAL', borrowerUserId: null, borrowerName: '', borrowerOrg: '', borrowerPhone: '',
  borrowDate: '', expectedReturnDate: '', remark: '', deviceIds: [],
})
const userOptions = ref([])
const deviceOptions = ref([])
const contactName = ref('')

const detailVisible = ref(false)
const detail = ref(null)
const warehouses = ref([])

const returnVisible = ref(false)
const returning = ref(false)
const returnForm = reactive({ actualReturnDate: '', warehouseId: null, remark: '', items: [] })

const statusLabels = {
  PENDING: '待审批', APPROVED: '待发放', BORROWED: '借用中',
  RETURNED: '已归还', REJECTED: '已驳回', CANCELLED: '已取消',
}
const statusLabel = value => statusLabels[value] || value
const today = () => {
  const d = new Date()
  return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`
}
const canApprove = computed(() => hasPermission('asset.borrow.approve'))
const canExecute = computed(() => hasPermission('asset.borrow.execute'))
const canReturn = computed(() => hasPermission('asset.borrow.return'))
const canCancel = computed(() => hasPermission('asset.borrow.cancel'))

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const data = await api.borrows({ ...filters, overdue: filters.overdue || undefined })
    rows.value = data.list
    total.value = data.total
  } catch (error) {
    rows.value = []
    total.value = 0
    loadError.value = error.message
  } finally {
    loading.value = false
  }
}
function search() { filters.page = 1; load() }
function resetFilters() { Object.assign(filters, { status: '', keyword: '', overdue: false, page: 1 }); load() }

async function searchUsers(keyword = '') {
  try {
    const data = await api.deviceUserOptions({ keyword, page: 1, size: 50 })
    userOptions.value = data.list || []
  } catch (error) { ElMessage.error(error.message) }
}
async function searchDevices(keyword = '') {
  try { deviceOptions.value = await api.borrowDeviceOptions({ keyword }) } catch (error) { ElMessage.error(error.message) }
}
async function openCreate() {
  Object.assign(form, {
    borrowerMode: 'INTERNAL', borrowerUserId: null, borrowerName: '', borrowerOrg: '', borrowerPhone: '',
    borrowDate: today(), expectedReturnDate: '', remark: '', deviceIds: [],
  })
  contactName.value = ''
  createVisible.value = true
  await Promise.all([searchUsers(''), searchDevices('')])
}
async function save() {
  if (!form.borrowDate || !form.expectedReturnDate) { ElMessage.warning('请填写借用日期和预计归还日期'); return }
  if (!form.deviceIds.length) { ElMessage.warning('请选择借用设备'); return }
  if (form.borrowerMode === 'INTERNAL' && !form.borrowerUserId) { ElMessage.warning('请选择内部借用人'); return }
  if (form.borrowerMode === 'EXTERNAL' && !form.borrowerOrg.trim()) { ElMessage.warning('请填写借用单位'); return }
  saving.value = true
  try {
    await api.createBorrow({
      borrowerUserId: form.borrowerMode === 'INTERNAL' ? form.borrowerUserId : null,
      borrowerName: form.borrowerMode === 'EXTERNAL' ? (contactName.value || form.borrowerOrg) : null,
      borrowerOrg: form.borrowerMode === 'EXTERNAL' ? form.borrowerOrg : null,
      borrowerPhone: form.borrowerMode === 'EXTERNAL' ? form.borrowerPhone : null,
      borrowDate: form.borrowDate,
      expectedReturnDate: form.expectedReturnDate,
      remark: form.remark,
      deviceIds: form.deviceIds,
    })
    createVisible.value = false
    ElMessage.success('借用单已创建')
    await load()
  } catch (error) { ElMessage.error(error.message) } finally { saving.value = false }
}

async function openDetail(row) {
  try {
    detail.value = await api.borrow(row.id)
    detailVisible.value = true
  } catch (error) { ElMessage.error(error.message) }
}
async function act(action, label) {
  if (!detail.value) return
  let reason = ''
  try {
    if (action === 'cancel' || action === 'reject') {
      const result = await ElMessageBox.prompt(`请填写${label}原因`, label, { inputPlaceholder: '例如：设备临时留用' })
      reason = result.value || ''
    } else {
      await ElMessageBox.confirm(`确认${label}？`, label, { type: 'warning' })
    }
  } catch { return }
  try {
    detail.value = await api.borrowAction(detail.value.id, action, { version: detail.value.version, reason })
    ElMessage.success(`${label}成功`)
    await load()
  } catch (error) { ElMessage.error(error.message) }
}
async function openReturn() {
  try {
    if (!warehouses.value.length) {
      const data = await api.warehouses({ page: 1, size: 100, status: true })
      warehouses.value = data.list || []
    }
    returnForm.actualReturnDate = today()
    returnForm.warehouseId = warehouses.value[0]?.id || null
    returnForm.remark = ''
    returnForm.items = (detail.value.items || []).map(item => ({ deviceId: item.deviceId, deviceCode: item.deviceCode, condition: 'NORMAL', remark: '' }))
    returnVisible.value = true
  } catch (error) { ElMessage.error(error.message) }
}
async function submitReturn() {
  returning.value = true
  try {
    detail.value = await api.borrowAction(detail.value.id, 'return', {
      version: detail.value.version,
      actualReturnDate: returnForm.actualReturnDate,
      warehouseId: returnForm.warehouseId,
      remark: returnForm.remark,
      items: returnForm.items.map(item => ({ deviceId: item.deviceId, condition: item.condition, remark: item.remark })),
    })
    returnVisible.value = false
    ElMessage.success('归还登记完成')
    await load()
  } catch (error) { ElMessage.error(error.message) } finally { returning.value = false }
}

onMounted(load)
</script>

<template>
  <section class="page">
    <header class="page-head">
      <div><h1>借用管理</h1><p class="muted">登记设备借出与归还，状态由借用单驱动，逾期可筛选。</p></div>
      <el-button v-if="hasPermission('asset.borrow.create')" type="primary" @click="openCreate">新建借用</el-button>
    </header>

    <section class="panel">
      <el-form inline class="filter-bar" @submit.prevent="search">
        <el-form-item><el-input v-model="filters.keyword" placeholder="单号、借用人、单位、设备编号" clearable @keyup.enter="search" /></el-form-item>
        <el-form-item>
          <el-select v-model="filters.status" clearable placeholder="借用状态">
            <el-option v-for="(label, value) in statusLabels" :key="value" :label="label" :value="value" />
          </el-select>
        </el-form-item>
        <el-form-item><el-checkbox v-model="filters.overdue">仅看逾期</el-checkbox></el-form-item>
        <el-form-item><el-button type="primary" :loading="loading" @click="search">查询</el-button><el-button @click="resetFilters">重置</el-button></el-form-item>
      </el-form>
      <el-alert v-if="loadError" type="error" :title="loadError" :closable="false" show-icon />
      <el-table v-loading="loading" :data="rows" row-key="id" empty-text="暂无借用单">
        <el-table-column prop="borrowNo" label="借用单号" min-width="230" show-overflow-tooltip />
        <el-table-column label="借用人" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ row.borrowerName }}<span v-if="row.borrowerOrg" class="muted">（{{ row.borrowerOrg }}）</span></template>
        </el-table-column>
        <el-table-column prop="deviceCount" label="设备数" width="90" />
        <el-table-column prop="borrowDate" label="借出日期" width="120" />
        <el-table-column prop="expectedReturnDate" label="预计归还" width="120" />
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <el-tag :type="statusTagType(row.status)" size="small">{{ statusLabel(row.status) }}</el-tag>
            <el-tag v-if="row.overdue" type="danger" size="small" class="overdue">逾期</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }"><el-button link @click="openDetail(row)">详情</el-button></template>
        </el-table-column>
      </el-table>
      <el-pagination v-model:current-page="filters.page" v-model:page-size="filters.size" :total="total" :page-sizes="[10, 20, 50, 100]" layout="total, sizes, prev, pager, next" @current-change="load" @size-change="search" />
    </section>

    <el-dialog v-model="createVisible" title="新建借用单" width="720px" destroy-on-close>
      <el-form label-width="96px">
        <el-form-item label="借用对象">
          <el-radio-group v-model="form.borrowerMode">
            <el-radio-button label="INTERNAL">内部员工</el-radio-button>
            <el-radio-button label="EXTERNAL">外部单位</el-radio-button>
          </el-radio-group>
        </el-form-item>
        <template v-if="form.borrowerMode === 'INTERNAL'">
          <el-form-item label="借用人" required>
            <el-select v-model="form.borrowerUserId" filterable remote :remote-method="searchUsers" placeholder="搜索员工姓名或用户名" style="width:100%">
              <el-option v-for="user in userOptions" :key="user.id" :label="`${user.realName}（${user.username}）`" :value="user.id" />
            </el-select>
          </el-form-item>
        </template>
        <template v-else>
          <el-form-item label="借用单位" required><el-input v-model="form.borrowerOrg" maxlength="100" placeholder="例如：高桥金帆小学" /></el-form-item>
          <el-form-item label="联系人"><el-input v-model="contactName" maxlength="100" /></el-form-item>
          <el-form-item label="联系电话"><el-input v-model="form.borrowerPhone" maxlength="32" /></el-form-item>
        </template>
        <el-form-item label="借用设备" required>
          <el-select v-model="form.deviceIds" multiple filterable remote :remote-method="searchDevices" placeholder="搜索在库设备编号或产品" style="width:100%">
            <el-option v-for="device in deviceOptions" :key="device.id" :label="`${device.deviceCode} · ${device.productName || '未关联产品'}`" :value="device.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="借出日期" required><el-date-picker v-model="form.borrowDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        <el-form-item label="预计归还" required><el-date-picker v-model="form.expectedReturnDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="form.remark" type="textarea" maxlength="500" show-word-limit :rows="2" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="createVisible = false">取消</el-button><el-button type="primary" :loading="saving" @click="save">保存</el-button></template>
    </el-dialog>

    <el-dialog v-model="detailVisible" title="借用单详情" width="860px">
      <template v-if="detail">
        <el-descriptions :column="2" border>
          <el-descriptions-item label="借用单号">{{ detail.borrowNo }}</el-descriptions-item>
          <el-descriptions-item label="状态"><el-tag :type="statusTagType(detail.status)">{{ statusLabel(detail.status) }}</el-tag></el-descriptions-item>
          <el-descriptions-item label="借用人">{{ detail.borrowerName }}</el-descriptions-item>
          <el-descriptions-item label="借用单位">{{ detail.borrowerOrg || '内部' }}</el-descriptions-item>
          <el-descriptions-item label="借出日期">{{ detail.borrowDate }}</el-descriptions-item>
          <el-descriptions-item label="预计归还">{{ detail.expectedReturnDate }}</el-descriptions-item>
          <el-descriptions-item label="实际归还">{{ detail.actualReturnDate || '未归还' }}</el-descriptions-item>
          <el-descriptions-item label="归还仓库">{{ detail.returnWarehouseName || '-' }}</el-descriptions-item>
          <el-descriptions-item label="创建人">{{ detail.creatorName }}</el-descriptions-item>
          <el-descriptions-item label="经办/领取">{{ detail.executorName || '-' }}</el-descriptions-item>
          <el-descriptions-item label="审批人">{{ detail.approverName || '-' }}</el-descriptions-item>
          <el-descriptions-item label="审批说明">{{ detail.approverComment || detail.rejectReason || '-' }}</el-descriptions-item>
        </el-descriptions>
        <h3>借用设备</h3>
        <el-table :data="detail.items" size="small">
          <el-table-column prop="deviceCode" label="设备编号" min-width="150" />
          <el-table-column prop="productName" label="产品" min-width="150" />
          <el-table-column label="归还状况" width="120">
            <template #default="{ row }">{{ { NORMAL: '正常', DAMAGED: '损坏', MISSING: '缺失' }[row.returnCondition] || '-' }}</template>
          </el-table-column>
          <el-table-column prop="returnRemark" label="备注" min-width="160" show-overflow-tooltip />
        </el-table>
        <p v-if="detail.remark" class="muted">备注：{{ detail.remark }}</p>
      </template>
      <template #footer>
        <el-button @click="detailVisible = false">关闭</el-button>
        <template v-if="detail">
          <el-button v-if="detail.status === 'PENDING' && canApprove" type="danger" @click="act('reject', '驳回')">驳回</el-button>
          <el-button v-if="detail.status === 'PENDING' && canApprove" type="primary" @click="act('approve', '审批通过')">审批通过</el-button>
          <el-button v-if="detail.status === 'APPROVED' && canExecute" type="primary" @click="act('execute', '发放')">发放</el-button>
          <el-button v-if="detail.status === 'BORROWED' && canReturn" type="primary" @click="openReturn">登记归还</el-button>
          <el-button v-if="(detail.status === 'PENDING' || detail.status === 'APPROVED') && canCancel" @click="act('cancel', '取消')">取消借用</el-button>
        </template>
      </template>
    </el-dialog>

    <el-dialog v-model="returnVisible" title="登记归还" width="760px">
      <el-form label-width="96px">
        <el-form-item label="归还日期" required><el-date-picker v-model="returnForm.actualReturnDate" type="date" value-format="YYYY-MM-DD" style="width:100%" /></el-form-item>
        <el-form-item label="入库仓库"><el-select v-model="returnForm.warehouseId" clearable filterable placeholder="设备缺失时可留空" style="width:100%"><el-option v-for="w in warehouses" :key="w.id" :label="w.warehouseName" :value="w.id" /></el-select></el-form-item>
        <el-form-item label="归还备注"><el-input v-model="returnForm.remark" type="textarea" maxlength="500" show-word-limit :rows="2" /></el-form-item>
      </el-form>
      <el-table :data="returnForm.items" size="small">
        <el-table-column prop="deviceCode" label="设备编号" min-width="150" />
        <el-table-column label="设备状况" width="160">
          <template #default="{ row }">
            <el-select v-model="row.condition">
              <el-option label="正常" value="NORMAL" /><el-option label="损坏" value="DAMAGED" /><el-option label="缺失" value="MISSING" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="备注" min-width="200"><template #default="{ row }"><el-input v-model="row.remark" maxlength="255" /></template></el-table-column>
      </el-table>
      <template #footer><el-button @click="returnVisible = false">取消</el-button><el-button type="primary" :loading="returning" @click="submitReturn">确认归还</el-button></template>
    </el-dialog>
  </section>
</template>

<style scoped>
.overdue { margin-left: 4px; }
.filter-bar .el-select { width: 170px; }
</style>
