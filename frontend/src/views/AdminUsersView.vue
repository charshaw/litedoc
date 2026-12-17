<script setup>
import { ref, onMounted } from 'vue'
import { Search, UserPlus, Pencil, KeyRound, UserX, UserCheck } from 'lucide-vue-next'
import { api, query } from '../api'
import { session } from '../session'
import { toast } from '../toast'
import { formatDate, initials } from '../utils'
import BaseModal from '../components/BaseModal.vue'

const users = ref([])
const keyword = ref('')
const loading = ref(true)
const modalOpen = ref(false)
const editing = ref(null)
const form = ref({ loginName: '', password: '', name: '', email: '', phone: '', systemRole: 'USER', loginFlag: '0' })
const saving = ref(false)
const resetOpen = ref(false)
const resetTarget = ref(null)
const resetPassword = ref('')
let timer = null

async function load() {
  loading.value = true
  try { users.value = await api(`/admin/users${query({ keyword: keyword.value })}`) } catch (error) { toast.error(error.message) } finally { loading.value = false }
}

function searchLater() { clearTimeout(timer); timer = setTimeout(load, 240) }

function openCreate() {
  editing.value = null
  form.value = { loginName: '', password: '', name: '', email: '', phone: '', systemRole: 'USER', loginFlag: '0' }
  modalOpen.value = true
}

function openEdit(user) {
  editing.value = user
  form.value = { loginName: user.loginName, password: '', name: user.name, email: user.email || '', phone: user.phone || '', systemRole: user.systemRole, loginFlag: user.loginFlag }
  modalOpen.value = true
}

async function save() {
  if (!form.value.name.trim()) { toast.error('请输入姓名'); return }
  saving.value = true
  try {
    if (editing.value) {
      await api(`/admin/users/${editing.value.id}`, { method: 'PUT', body: form.value })
      toast.success('用户已更新')
    } else {
      await api('/admin/users', { method: 'POST', body: form.value })
      toast.success('用户已创建')
    }
    modalOpen.value = false
    load()
  } catch (error) { toast.error(error.message) } finally { saving.value = false }
}

function openReset(user) {
  resetTarget.value = user
  resetPassword.value = ''
  resetOpen.value = true
}

async function doReset() {
  if (resetPassword.value.length < 8) { toast.error('新密码至少 8 位'); return }
  saving.value = true
  try {
    await api(`/admin/users/${resetTarget.value.id}/password`, { method: 'PUT', body: { password: resetPassword.value } })
    resetOpen.value = false
    toast.success(`已重置 ${resetTarget.value.name} 的密码`)
  } catch (error) { toast.error(error.message) } finally { saving.value = false }
}

async function toggleStatus(user) {
  const next = user.loginFlag === '0' ? '1' : '0'
  try {
    await api(`/admin/users/${user.id}`, { method: 'PUT', body: { name: user.name, email: user.email, phone: user.phone, systemRole: user.systemRole, loginFlag: next } })
    toast.success(next === '0' ? '用户已启用' : '用户已停用')
    load()
  } catch (error) { toast.error(error.message) }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div><h1 class="page-title">用户管理</h1></div>
      <button class="btn btn-primary" @click="openCreate"><UserPlus />新增用户</button>
    </div>
    <div class="filter-row">
      <div class="search-box"><Search /><input v-model="keyword" class="input" placeholder="搜索登录名、姓名或邮箱…" @input="searchLater" /></div>
      <span class="badge badge-green">{{ users.length }} 位用户</span>
    </div>
    <section class="card">
      <div v-if="loading" class="loading-box"><span class="spinner" /></div>
      <div v-else class="table-wrap">
        <table class="data-table">
          <thead><tr><th>用户</th><th>登录名</th><th>联系方式</th><th>系统角色</th><th>状态</th><th>最后登录</th><th style="width: 145px"></th></tr></thead>
          <tbody>
            <tr v-for="user in users" :key="user.id">
              <td><div class="file-name-cell"><span class="avatar" :style="{ background: user.avatarColor }">{{ initials(user.name) }}</span><div><div class="cell-main">{{ user.name }} <span v-if="user.id === session.user?.id" class="badge badge-lime" style="margin-left: 4px">当前账号</span></div><div class="cell-sub">创建于 {{ formatDate(user.createDate, false) }}</div></div></div></td>
              <td class="mono">{{ user.loginName }}</td>
              <td><div>{{ user.email || '—' }}</div><div class="cell-sub">{{ user.phone || '未填写电话' }}</div></td>
              <td><span class="badge" :class="user.systemRole === 'ADMIN' ? 'badge-lime' : ''">{{ user.systemRole === 'ADMIN' ? '系统管理员' : '普通用户' }}</span></td>
              <td><span class="badge" :class="user.loginFlag === '0' ? 'badge-green' : 'badge-red'">{{ user.loginFlag === '0' ? '正常' : '已停用' }}</span></td>
              <td><div>{{ formatDate(user.loginDate) }}</div><div class="cell-sub">{{ user.loginIp || '尚未登录' }}</div></td>
              <td><div class="cell-actions">
                <button class="icon-btn" title="编辑" @click="openEdit(user)"><Pencil /></button>
                <button class="icon-btn" title="重置密码" @click="openReset(user)"><KeyRound /></button>
                <button v-if="user.id !== session.user?.id" class="icon-btn" :class="{ danger: user.loginFlag === '0' }" :title="user.loginFlag === '0' ? '停用' : '启用'" @click="toggleStatus(user)">
                  <UserX v-if="user.loginFlag === '0'" /><UserCheck v-else />
                </button>
              </div></td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>

    <BaseModal v-if="modalOpen" :title="editing ? '编辑用户' : '新增用户'" @close="modalOpen = false">
      <div class="form-grid">
        <div class="field"><label>登录名</label><input v-model="form.loginName" class="input" :disabled="Boolean(editing)" placeholder="3-32 位字母数字" /></div>
        <div v-if="!editing" class="field"><label>初始密码</label><input v-model="form.password" class="input" type="password" placeholder="至少 8 位" /></div>
        <div class="field"><label>姓名</label><input v-model="form.name" class="input" /></div>
        <div class="field"><label>邮箱</label><input v-model="form.email" class="input" type="email" /></div>
        <div class="field"><label>电话</label><input v-model="form.phone" class="input" /></div>
        <div class="field"><label>系统角色</label><select v-model="form.systemRole" class="select"><option value="USER">普通用户</option><option value="ADMIN">系统管理员</option></select></div>
        <div v-if="editing" class="field"><label>账号状态</label><select v-model="form.loginFlag" class="select"><option value="0">正常</option><option value="1">停用</option></select></div>
      </div>
      <template #footer><button class="btn" @click="modalOpen = false">取消</button><button class="btn btn-primary" :disabled="saving" @click="save">{{ editing ? '保存修改' : '创建用户' }}</button></template>
    </BaseModal>

    <BaseModal v-if="resetOpen && resetTarget" :title="`重置 ${resetTarget.name} 的密码`" @close="resetOpen = false">
      <div class="field"><label>新密码</label><input v-model="resetPassword" class="input" type="password" placeholder="至少 8 位" @keyup.enter="doReset" /></div>
      <template #footer><button class="btn" @click="resetOpen = false">取消</button><button class="btn btn-primary" :disabled="saving" @click="doReset">确认重置</button></template>
    </BaseModal>
  </div>
</template>
