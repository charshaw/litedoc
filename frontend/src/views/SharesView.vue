<script setup>
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { Link2, Copy, ExternalLink, Trash2, LockKeyhole, Download, Eye, Plus } from 'lucide-vue-next'
import { api, copyText } from '../api'
import { toast } from '../toast'
import { fileMeta, formatDate } from '../utils'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import { useConfirm } from '../confirm'

const router = useRouter()
const shares = ref([])
const loading = ref(true)
const origin = window.location.origin
const { confirmState, confirming, ask, confirm, cancel } = useConfirm()

async function load() {
  loading.value = true
  try { shares.value = await api('/shares') } catch (error) { toast.error(error.message) } finally { loading.value = false }
}

async function copy(share) {
  try {
    await copyText(`${window.location.origin}${share.shareUrl}`)
    toast.success('分享链接已复制')
  } catch (_) { toast.error('复制失败') }
}

function revoke(share) {
  ask({
    title: '撤销分享',
    message: `确定撤销“${share.fileName}”的分享链接吗？`,
    detail: '撤销后访客将无法继续访问。',
    confirmText: '撤销分享',
    action: () => performRevoke(share),
  })
}

async function performRevoke(share) {
  try {
    await api(`/shares/${share.id}`, { method: 'DELETE' })
    toast.success('分享已撤销')
    load()
  } catch (error) { toast.error(error.message) }
}

onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <div class="eyebrow">External sharing</div>
        <h1 class="page-title">我的分享</h1>
        <p class="page-subtitle">通过受控链接向非项目成员分享单份文档；支持密码、有效期和下载开关。</p>
      </div>
      <button class="btn btn-primary" @click="router.push('/projects')"><Plus />从项目选择文档</button>
    </div>
    <div v-if="loading" class="loading-box"><span class="spinner" /></div>
    <div v-else-if="!shares.length" class="card empty-state">
      <div class="empty-icon"><Link2 /></div>
      <h3>还没有分享链接</h3>
      <p>进入任一项目，打开文档详情并点击“分享”，即可生成只读外链。</p>
      <button class="btn btn-primary" @click="router.push('/projects')">进入项目仓库</button>
    </div>
    <div v-else class="share-grid">
      <article v-for="share in shares" :key="share.id" class="card share-card">
        <div class="share-top">
          <span class="file-tile" :style="{ background: fileMeta(share.extension).bg, color: fileMeta(share.extension).color }">{{ fileMeta(share.extension).label }}</span>
          <div class="share-main">
            <div style="display: flex; align-items: center; gap: 7px; flex-wrap: wrap">
              <strong style="font-size: 15px">{{ share.fileName }}</strong>
              <span class="badge" :class="share.active ? 'badge-green' : 'badge-red'">{{ share.active ? '有效' : '已失效' }}</span>
              <span v-if="share.hasPassword" class="badge badge-amber"><LockKeyhole :size="11" />密码</span>
            </div>
            <div style="color: var(--muted); font-size: 11.5px; margin-top: 4px">{{ share.projectName }} · 创建人 {{ share.creatorName || '—' }} · {{ formatDate(share.createDate) }}</div>
          </div>
        </div>
        <div class="share-link">
          <code>{{ origin }}{{ share.shareUrl }}</code>
          <button class="icon-btn" title="复制" @click="copy(share)"><Copy /></button>
        </div>
        <div class="share-stats">
          <span><Eye :size="13" style="vertical-align: -2px" /> {{ share.visitCount }} 次访问</span>
          <span><Download :size="13" style="vertical-align: -2px" /> {{ share.allowDownload ? '允许下载' : '仅在线预览' }}</span>
          <span>{{ share.expireDate ? `到期 ${formatDate(share.expireDate, false)}` : '永久有效' }}</span>
        </div>
        <div class="share-actions">
          <button class="btn btn-sm" :disabled="!share.active" @click="copy(share)"><Copy :size="13" />复制链接</button>
          <button class="btn btn-sm" :disabled="!share.active" @click="router.push(`/s/${share.token}`)"><ExternalLink :size="13" />打开预览</button>
          <span style="flex: 1" />
          <button class="btn btn-sm btn-danger" :disabled="!share.active" @click="revoke(share)"><Trash2 :size="13" />撤销</button>
        </div>
      </article>
    </div>

    <ConfirmDialog v-if="confirmState" :title="confirmState.title" :message="confirmState.message"
                   :detail="confirmState.detail" :confirm-text="confirmState.confirmText"
                   :loading="confirming" @confirm="confirm" @cancel="cancel" />
  </div>
</template>
