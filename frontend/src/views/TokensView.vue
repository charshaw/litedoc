<script setup>
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { KeyRound, Plus, Copy, Trash2, Terminal, ShieldCheck, CheckCircle2 } from 'lucide-vue-next'
import { api, copyText } from '../api'
import { toast } from '../toast'
import { formatDate } from '../utils'
import BaseModal from '../components/BaseModal.vue'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import { useConfirm } from '../confirm'

const router = useRouter()
const tokens = ref([])
const loading = ref(true)
const createOpen = ref(false)
const form = ref({ name: '', expireDays: 365 })
const saving = ref(false)
const newToken = ref(null)
const { confirmState, confirming, ask, confirm, cancel } = useConfirm()

async function load() {
  loading.value = true
  try { tokens.value = await api('/tokens') } catch (error) { toast.error(error.message) } finally { loading.value = false }
}

async function createToken() {
  if (!form.value.name.trim()) { toast.error('请填写令牌用途'); return }
  saving.value = true
  try {
    newToken.value = await api('/tokens', { method: 'POST', body: form.value })
    createOpen.value = false
    form.value = { name: '', expireDays: 365 }
    toast.success('访问令牌已生成')
    load()
  } catch (error) { toast.error(error.message) } finally { saving.value = false }
}

function revoke(token) {
  ask({
    title: '撤销访问令牌',
    message: `确定撤销令牌“${token.name}”吗？`,
    detail: '使用此令牌的 Git 客户端将无法继续访问。',
    confirmText: '撤销令牌',
    action: () => performRevoke(token),
  })
}

async function performRevoke(token) {
  try {
    await api(`/tokens/${token.id}`, { method: 'DELETE' })
    toast.success('令牌已撤销')
    load()
  } catch (error) { toast.error(error.message) }
}

async function copy(value) {
  try { await copyText(value); toast.success('访问令牌已复制') } catch (_) { toast.error('复制失败') }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">Git 访问令牌</h1>
      </div>
      <button class="btn btn-primary" @click="createOpen = true"><Plus />生成访问令牌</button>
    </div>

    <div v-if="newToken" class="token-banner">
      <div style="display: flex; align-items: center; gap: 8px; margin-bottom: 3px"><CheckCircle2 :size="17" style="color: #4f6b9a" /><span class="label">令牌仅显示这一次，请立即保存</span></div>
      <div class="token-value">
        <code>{{ newToken.token }}</code>
        <button class="btn btn-sm btn-lime" @click="copy(newToken.token)"><Copy :size="13" />复制</button>
        <button class="btn btn-sm" @click="newToken = null">我已保存</button>
      </div>
    </div>

    <section class="card">
      <div class="card-header">
        <div><h2 class="card-title">访问令牌</h2><div class="card-sub">{{ tokens.length }} 个令牌</div></div>
      </div>
      <div v-if="loading" class="loading-box"><span class="spinner" /></div>
      <div v-else-if="!tokens.length" class="empty-state">
        <div class="empty-icon"><KeyRound /></div><h3>还没有访问令牌</h3>
        <button class="btn btn-primary" @click="createOpen = true"><Plus />生成第一个令牌</button>
      </div>
      <div v-else class="card-body" style="padding-top: 0">
        <div v-for="token in tokens" :key="token.id" class="member-row">
          <span class="stat-icon" style="width: 38px; height: 38px; background: var(--green-soft); color: var(--green)"><KeyRound :size="17" /></span>
          <div class="member-info">
            <div class="member-name">{{ token.name }} <span class="mono" style="color: var(--green); font-size: 11px">{{ token.tokenPrefix }}••••••</span></div>
            <div class="member-email">有效期至 {{ formatDate(token.expireDate, false) }} · {{ token.lastUsedDate ? `最近使用 ${formatDate(token.lastUsedDate)}` : '尚未使用' }} · {{ token.revokedDate ? '已撤销' : '有效' }}</div>
          </div>
          <span class="badge" :class="token.revokedDate ? 'badge-red' : 'badge-green'">{{ token.revokedDate ? '已撤销' : '有效' }}</span>
          <button class="icon-btn danger" :disabled="Boolean(token.revokedDate)" title="撤销令牌" @click="revoke(token)"><Trash2 /></button>
        </div>
      </div>
    </section>

    <BaseModal v-if="createOpen" title="生成 Git 访问令牌" @close="createOpen = false">
      <div class="form-grid">
        <div class="field full"><label>用途名称</label><input v-model="form.name" class="input" placeholder="例如 我的笔记本、构建服务器" maxlength="100" /></div>
        <div class="field"><label>有效期</label>
          <select v-model="form.expireDays" class="select">
            <option :value="30">30 天</option><option :value="90">90 天</option><option :value="180">180 天</option><option :value="365">1 年</option>
          </select>
        </div>
      </div>
      <template #footer><button class="btn" @click="createOpen = false">取消</button><button class="btn btn-primary" :disabled="saving" @click="createToken">生成令牌</button></template>
    </BaseModal>

    <ConfirmDialog v-if="confirmState" :title="confirmState.title" :message="confirmState.message"
                   :detail="confirmState.detail" :confirm-text="confirmState.confirmText"
                   :loading="confirming" @confirm="confirm" @cancel="cancel" />
  </div>
</template>
