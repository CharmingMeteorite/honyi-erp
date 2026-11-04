<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { api } from '../../lib/api.js'
import { authState, hasPermission } from '../../lib/auth.js'
const loading = ref(false), saving = ref(false), visible = ref(false), editingId = ref(null)
const loadError = ref('')
const rows = ref([]), total = ref(0), departments = ref([])
const filters = reactive({ keyword: '', status: null, page: 1, size: 20 })
const form = reactive({ warehouseCode: '', warehouseName: '', departmentId: null, remark: '' })
async function load() {
  loading.value = true
  loadError.value = ''
  try { const data = await api.warehouses(filters); rows.value = data.list; total.value = data.total }
  catch (error) { rows.value = []; total.value = 0; loadError.value = error.message; ElMessage.error(error.message) } finally { loading.value = false }
}
async function open(row) {
  editingId.value = row?.id || null
  Object.assign(form, row ? { warehouseCode: row.warehouseCode, warehouseName: row.warehouseName, departmentId: row.departmentId, remark: row.remark } : { warehouseCode: '', warehouseName: '', departmentId: authState.user?.department?.id || null, remark: '' })
  try { departments.value = await api.warehouseDepartments(); visible.value = true } catch (error) { ElMessage.error(error.message) }
}
async function save() {
  if (saving.value) return
  if (!form.warehouseName.trim()) return ElMessage.warning('请填写仓库名称')
  saving.value = true
  try {
    if (editingId.value) await api.updateWarehouse(editingId.value, form)
    else await api.createWarehouse(form)
    visible.value = false; ElMessage.success('仓库已保存'); await load()
  } catch (error) { ElMessage.error(error.message) } finally { saving.value = false }
}
async function changeStatus(row) {
  try {
    await ElMessageBox.confirm(row.status ? '停用后该仓库不能创建或完成期初库存，确认停用？' : '确认启用该仓库？', '仓库状态')
    await api.warehouseStatus(row.id, !row.status); ElMessage.success('状态已更新'); await load()
  } catch (error) { if (error !== 'cancel' && error !== 'close') ElMessage.error(error.message) }
}
onMounted(load)
</script>
<template>
  <div class="page">
    <div class="page-head"><div><h2>仓库管理</h2><p class="page-subtitle">维护仓库名称、所属部门与启用状态，编码由系统自动生成</p></div><el-button v-if="hasPermission('system.warehouse.create') && authState.user?.dataScope !== 'SELF'" type="primary" @click="open()">新增仓库</el-button></div>
    <div class="filter-bar business-filters"><el-input v-model="filters.keyword" placeholder="编码 / 名称" clearable @keyup.enter="filters.page = 1; load()" /><el-select v-model="filters.status" placeholder="全部状态" clearable><el-option label="启用" :value="true" /><el-option label="停用" :value="false" /></el-select><div class="filter-actions"><el-button type="primary" :loading="loading" @click="filters.page = 1; load()">查询仓库</el-button><el-button @click="Object.assign(filters, { keyword: '', status: null, page: 1 }); load()">重置</el-button></div></div>
    <el-alert v-if="loadError" type="error" :title="loadError" :closable="false" show-icon />
    <div class="result-heading"><strong>仓库列表</strong><span v-if="!loading && !loadError">共 {{ total }} 个仓库</span><span v-else-if="loading">正在查询仓库…</span></div>
    <el-table v-loading="loading" :data="rows" :empty-text="loadError ? '查询失败，请重试' : '当前条件下暂无仓库'"><el-table-column prop="warehouseCode" label="仓库编码" min-width="150" show-overflow-tooltip><template #default="{ row }"><span class="record-code">{{ row.warehouseCode }}</span></template></el-table-column><el-table-column prop="warehouseName" label="仓库名称" min-width="170" show-overflow-tooltip><template #default="{ row }"><span class="record-name">{{ row.warehouseName }}</span></template></el-table-column><el-table-column label="所属部门" min-width="150" show-overflow-tooltip><template #default="{ row }">{{ row.departmentName || '全局' }}</template></el-table-column><el-table-column label="状态" width="90"><template #default="{ row }"><el-tag :type="row.status ? 'success' : 'info'">{{ row.status ? '启用' : '停用' }}</el-tag></template></el-table-column><el-table-column prop="remark" label="备注" min-width="170" show-overflow-tooltip /><el-table-column label="操作" width="150" fixed="right"><template #default="{ row }"><el-button v-if="hasPermission('system.warehouse.update')" link @click="open(row)">编辑</el-button><el-button v-if="hasPermission('system.warehouse.disable')" link @click="changeStatus(row)">{{ row.status ? '停用' : '启用' }}</el-button></template></el-table-column></el-table>
    <el-pagination v-model:current-page="filters.page" :page-size="filters.size" :total="total" layout="total, prev, pager, next" @current-change="load" />
    <el-dialog v-model="visible" :title="editingId ? '编辑仓库' : '新增仓库'" width="520px">
      <el-form label-width="100px" class="business-form"><el-form-item label="编码"><el-input v-if="editingId" v-model="form.warehouseCode" disabled /><span v-else class="code-hint">保存后自动生成，例如 CK000001</span></el-form-item><el-form-item label="名称" required><el-input v-model="form.warehouseName" maxlength="100" /></el-form-item><el-form-item label="所属部门"><el-select v-model="form.departmentId" :disabled="!!editingId" clearable filterable placeholder="全局仓库可留空"><el-option v-for="d in departments" :key="d.id" :value="d.id" :label="d.departmentName" /></el-select></el-form-item><el-alert title="所属部门用于数据范围控制，创建后固定。部门范围用户只能创建本部门及下级部门仓库。" :closable="false" /><el-form-item label="备注"><el-input v-model="form.remark" type="textarea" maxlength="500" /></el-form-item></el-form>
      <template #footer><el-button @click="visible = false">取消</el-button><el-button type="primary" :loading="saving" @click="save">保存</el-button></template>
    </el-dialog>
  </div>
</template>

<style scoped>
.page-subtitle { margin: 7px 0 0; color: var(--text-secondary); font-size: 13px; }
.filter-bar .el-input, .filter-bar .el-select { width: 188px; }
.code-hint { color: var(--text-secondary); font-size: 13px; }
</style>
