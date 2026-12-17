<script setup>
import { ref, computed, onMounted } from 'vue'
import { ShieldCheck, Plus, Pencil, Trash2, Lock, Check } from 'lucide-vue-next'
import { api } from '../api'
import { toast } from '../toast'
import { formatDate } from '../utils'
import BaseModal from '../components/BaseModal.vue'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import { useConfirm } from '../confirm'

const roles = ref([])
const permissions = ref([])
const loading = ref(true)
const modalOpen = ref(false)
const catalogOpen = ref(false)
const editing = ref(null)
const form = ref({ name: '', code: '', useable: true, permissionCodes: [] })
const saving = ref(false)
const { confirmState, confirming, ask, confirm, cancel } = useConfirm()

const groups = computed(() => {
  const result = {}
  for (const p of permissions.value) (result[p.group] ||= []).push(p)
  return result
})

async function load() {
  loading.value = true
  try {
    const [r, p] = await Promise.all([api('/admin/roles'), api('/admin/permissions')])
    roles.value = r
    permissions.value = p
  } catch (error) { toast.error(error.message) } finally { loading.value = false }
}

function openCreate() {
  editing.value = null
  form.value = { name: '', code: '', useable: true, permissionCodes: ['project:view', 'file:view', 'file:download'] }
  modalOpen.value = true
}

function openEdit(role) {
  editing.value = role
  form.value = { name: role.name, code: role.code, useable: role.useable, permissionCodes: [...(role.permissionCodes || [])] }
  modalOpen.value = true
}

function togglePermission(code) {
  const index = form.value.permissionCodes.indexOf(code)
  if (index >= 0) form.value.permissionCodes.splice(index, 1)
  else form.value.permissionCodes.push(code)
}

async function save() {
  if (!form.value.name.trim() || !form.value.code.trim()) { toast.error('请填写角色名称和编码'); return }
  saving.value = true
  try {
    if (editing.value) {
      await api(`/admin/roles/${editing.value.id}`, { method: 'PUT', body: form.value })
      toast.success('角色与授权已更新')
    } else {
      await api('/admin/roles', { method: 'POST', body: form.value })
      toast.success('自定义角色已创建')
    }
    modalOpen.value = false
    load()
  } catch (error) { toast.error(error.message) } finally { saving.value = false }
}

function remove(role) {
  ask({
    title: '删除角色',
    message: `确定删除自定义角色“${role.name}”吗？`,
    confirmText: '删除角色',
    action: () => performRemove(role),
  })
}

async function performRemove(role) {
  try {
    await api(`/admin/roles/${role.id}`, { method: 'DELETE' })
    toast.success('角色已删除')
    load()
  } catch (error) { toast.error(error.message) }
}

function permissionName(code) {
  return permissions.value.find((p) => p.code === code)?.name || code
}

onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">角色与权限</h1>
      </div>
      <div class="head-actions">
        <button class="btn" @click="catalogOpen = true"><ShieldCheck :size="15" />查看权限目录</button>
        <button class="btn btn-primary" @click="openCreate"><Plus />新增角色</button>
      </div>
    </div>

    <section class="card">
      <div class="card-header">
        <div><h2 class="card-title">角色列表</h2><div class="card-sub">可配置角色名称、启停状态和内置权限点授权</div></div>
        <span class="badge badge-green">{{ roles.length }} 个角色</span>
      </div>
      <div v-if="loading" class="loading-box"><span class="spinner" /></div>
      <div v-else class="table-wrap">
        <table class="data-table">
          <thead><tr><th>角色名称</th><th>角色编码</th><th>类型</th><th>状态</th><th>成员数</th><th>已授权权限</th><th>更新时间</th><th style="width: 90px"></th></tr></thead>
          <tbody>
            <tr v-for="role in roles" :key="role.id">
              <td><div class="cell-main">{{ role.name }}</div></td>
              <td><span class="role-code">{{ role.code }}</span></td>
              <td><span class="badge" :class="role.isSys ? 'badge-lime' : 'badge-blue'">{{ role.isSys ? '内置' : '自定义' }}</span></td>
              <td><span class="badge" :class="role.useable ? 'badge-green' : 'badge-red'">{{ role.useable ? '启用' : '停用' }}</span></td>
              <td>{{ role.memberCount }} 人</td>
              <td>
                <div class="cell-main">{{ role.permissionCodes?.length || 0 }} / {{ permissions.length }} 项</div>
                <div class="cell-sub">{{ role.permissionCodes?.slice(0, 3).map(permissionName).join('、') || '未分配权限' }}{{ role.permissionCodes?.length > 3 ? ' 等' : '' }}</div>
              </td>
              <td>{{ formatDate(role.updateDate, false) }}</td>
              <td>
                <div class="cell-actions">
                  <button class="icon-btn" title="编辑角色与授权" @click="openEdit(role)"><Pencil /></button>
                  <button v-if="!role.isSys" class="icon-btn danger" title="删除角色" @click="remove(role)"><Trash2 /></button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <BaseModal v-if="modalOpen" :title="editing ? '编辑角色与授权' : '新增项目角色'" size="lg" @close="modalOpen = false">
      <div class="form-grid">
        <div class="field"><label>角色名称</label><input v-model="form.name" class="input" placeholder="例如 测试负责人" maxlength="50" /></div>
        <div class="field"><label>角色编码</label><input v-model="form.code" class="input" placeholder="例如 QA_LEAD" maxlength="32" :disabled="editing?.isSys" /></div>
        <div class="field full">
          <label>角色状态</label>
          <select v-model="form.useable" class="select"><option :value="true">启用</option><option :value="false">停用</option></select>
        </div>
      </div>
      <div style="margin-top: 18px">
        <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 10px">
          <strong style="font-size: 13px">分配权限点</strong>
          <button class="btn btn-sm btn-ghost" @click="form.permissionCodes = form.permissionCodes.length ? [] : permissions.map((p) => p.code)">
            {{ form.permissionCodes.length ? '清空' : '全选' }}
          </button>
        </div>
        <div v-for="(items, group) in groups" :key="group" class="permission-group">
          <div class="permission-group-title">{{ group }}</div>
          <div class="permission-grid">
            <label v-for="p in items" :key="p.code" class="permission-check" :style="{ borderColor: form.permissionCodes.includes(p.code) ? 'var(--green-2)' : '', background: form.permissionCodes.includes(p.code) ? '#f4f7fc' : '' }">
              <input type="checkbox" :checked="form.permissionCodes.includes(p.code)" @change="togglePermission(p.code)" />
              <span><strong>{{ p.name }} <span class="mono" style="color: var(--green); font-weight: 500">{{ p.code }}</span></strong><small>{{ p.description }}</small></span>
            </label>
          </div>
        </div>
      </div>
      <template #footer><button class="btn" @click="modalOpen = false">取消</button><button class="btn btn-primary" :disabled="saving" @click="save">保存角色与授权</button></template>
    </BaseModal>

    <BaseModal v-if="catalogOpen" title="内置权限目录" size="lg" @close="catalogOpen = false">
      <div class="preview-table-wrap" style="max-height: 56vh">
        <table class="data-table">
          <thead><tr><th>分组</th><th>权限名称</th><th>权限编码</th><th>说明</th></tr></thead>
          <tbody>
            <tr v-for="p in permissions" :key="p.code">
              <td><span class="badge">{{ p.group }}</span></td>
              <td><div class="cell-main">{{ p.name }}</div></td>
              <td><span class="role-code">{{ p.code }}</span></td>
              <td style="color: var(--muted)">{{ p.description }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <template #footer><button class="btn btn-primary" @click="catalogOpen = false">关闭</button></template>
    </BaseModal>

    <ConfirmDialog v-if="confirmState" :title="confirmState.title" :message="confirmState.message"
                   :detail="confirmState.detail" :confirm-text="confirmState.confirmText"
                   :loading="confirming" @confirm="confirm" @cancel="cancel" />
  </div>
</template>
