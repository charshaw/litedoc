<script setup>
import { ref, computed, onMounted } from 'vue'
import { UserPlus, Users, Trash2, ShieldCheck, Crown } from 'lucide-vue-next'
import { api, query } from '../api'
import { toast } from '../toast'
import { initials, formatDate } from '../utils'
import ConfirmDialog from './ConfirmDialog.vue'
import { useConfirm } from '../confirm'

const props = defineProps({ project: { type: Object, required: true } })
const emit = defineEmits(['changed'])
const members = ref([])
const roles = ref([])
const users = ref([])
const selectedUser = ref('')
const selectedRole = ref('')
const loading = ref(true)
const adding = ref(false)
const { confirmState, confirming, ask, confirm, cancel } = useConfirm()

const canManage = computed(() => props.project.permissions?.includes('project:member'))

async function load() {
  loading.value = true
  try {
    const [memberData, roleData, userData] = await Promise.all([
      api(`/projects/${props.project.id}/members`),
      api('/roles/assignable'),
      api('/users/lookup'),
    ])
    members.value = memberData
    roles.value = roleData
    users.value = userData
    if (!selectedRole.value && roles.value.length) selectedRole.value = roles.value.find((r) => r.code === 'READER')?.id || roles.value[0].id
  } catch (error) {
    toast.error(error.message)
  } finally {
    loading.value = false
  }
}

const availableUsers = computed(() => users.value.filter((u) => !members.value.some((m) => m.userId === u.id)))

async function addMember() {
  if (!selectedUser.value || !selectedRole.value) { toast.error('请选择用户和项目角色'); return }
  adding.value = true
  try {
    await api(`/projects/${props.project.id}/members`, {
      method: 'POST', body: { userId: selectedUser.value, roleId: selectedRole.value },
    })
    selectedUser.value = ''
    toast.success('项目成员已添加')
    await load()
    emit('changed')
  } catch (error) {
    toast.error(error.message)
  } finally {
    adding.value = false
  }
}

async function updateRole(member, roleId) {
  try {
    await api(`/projects/${props.project.id}/members/${member.userId}`, { method: 'PUT', body: { roleId } })
    toast.success(`${member.name} 的角色已更新`)
    await load()
    emit('changed')
  } catch (error) {
    toast.error(error.message)
    await load()
  }
}

function removeMember(member) {
  ask({
    title: '移除项目成员',
    message: `确定将 ${member.name} 移出项目吗？`,
    detail: '移出后该用户将无法访问本项目的文件与仓库。',
    confirmText: '移除成员',
    action: () => performRemoveMember(member),
  })
}

async function performRemoveMember(member) {
  try {
    await api(`/projects/${props.project.id}/members/${member.userId}`, { method: 'DELETE' })
    toast.success('项目成员已移除')
    await load()
    emit('changed')
  } catch (error) {
    toast.error(error.message)
  }
}

onMounted(load)
</script>

<template>
  <div class="stack">
    <section v-if="canManage" class="card card-pad">
      <div style="display: flex; align-items: center; gap: 11px; flex-wrap: wrap">
        <span class="stat-icon" style="background: var(--green-soft); color: var(--green)"><UserPlus /></span>
        <div style="flex: 1; min-width: 180px">
          <div style="font-weight: 800">添加项目成员</div>
          <div style="color: var(--muted); font-size: 12px; margin-top: 2px">只有被加入项目的成员才可以访问项目文件或克隆仓库。</div>
        </div>
        <select v-model="selectedUser" class="select" style="width: 190px">
          <option value="">选择系统用户</option>
          <option v-for="user in availableUsers" :key="user.id" :value="user.id">{{ user.name }}（{{ user.loginName }}）</option>
        </select>
        <select v-model="selectedRole" class="select" style="width: 190px">
          <option v-for="role in roles" :key="role.id" :value="role.id">{{ role.name }} · {{ role.code }}</option>
        </select>
        <button class="btn btn-primary" :disabled="adding" @click="addMember"><UserPlus :size="15" />{{ adding ? '添加中…' : '加入项目' }}</button>
      </div>
    </section>

    <div v-if="loading" class="loading-box"><span class="spinner" /></div>
    <template v-else>
      <section class="card">
        <div class="card-header">
          <div><h2 class="card-title">项目成员</h2><div class="card-sub">{{ members.length }} 位成员</div></div>
        </div>
        <div class="card-body">
          <div v-for="member in members" :key="member.userId" class="member-row">
            <span class="avatar" :style="{ background: member.avatarColor || '#6B7FA3' }">{{ initials(member.name) }}</span>
            <div class="member-info">
              <div class="member-name">{{ member.name }} <span style="color: var(--muted); font-weight: 500; font-size: 11.5px">@{{ member.loginName }}</span></div>
              <div class="member-email">{{ member.email || '未填写邮箱' }} · 加入于 {{ formatDate(member.createDate, false) }}</div>
            </div>
            <span v-if="member.roleCode === 'PM'" class="badge badge-lime"><Crown :size="12" />PM</span>
            <select v-if="canManage && member.userId !== project.ownerId" :value="member.roleId" class="select" style="width: 170px; height: 34px; font-size: 12px" @change="updateRole(member, $event.target.value)">
              <option v-for="role in roles" :key="role.id" :value="role.id">{{ role.name }} · {{ role.code }}</option>
            </select>
            <span v-else class="badge badge-green">{{ member.roleName }} · {{ member.roleCode }}</span>
            <button v-if="canManage && member.userId !== project.ownerId" class="icon-btn danger" title="移除成员" @click="removeMember(member)"><Trash2 /></button>
          </div>
        </div>
      </section>

    </template>

    <ConfirmDialog v-if="confirmState" :title="confirmState.title" :message="confirmState.message"
                   :detail="confirmState.detail" :confirm-text="confirmState.confirmText"
                   :loading="confirming" @confirm="confirm" @cancel="cancel" />
  </div>
</template>
