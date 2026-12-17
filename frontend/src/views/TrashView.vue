<script setup>
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { Trash2, RotateCcw, Folder, FileText, AlertTriangle, RefreshCw } from 'lucide-vue-next'
import { api, query } from '../api'
import { toast } from '../toast'
import { fileMeta, formatBytes, formatDate } from '../utils'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import { useConfirm } from '../confirm'

const router = useRouter()
const items = ref([])
const total = ref(0)
const loading = ref(true)
const { confirmState, confirming, ask, confirm, cancel } = useConfirm()
let loadSeq = 0

async function load() {
  const seq = ++loadSeq
  loading.value = true
  try {
    const data = await api(`/trash${query({ page: 1, size: 100 })}`)
    if (seq !== loadSeq) return
    items.value = data.items || []
    total.value = data.total || 0
  } catch (error) {
    toast.error(error.message)
  } finally {
    if (seq === loadSeq) loading.value = false
  }
}

async function restore(item) {
  const path = item.type === 'FILE' ? `/trash/documents/${item.id}/restore` : `/trash/folders/${item.id}/restore`
  try {
    await api(path, { method: 'POST' })
    toast.success(item.type === 'FILE' ? '文件已恢复并生成新的 Git 提交' : '目录及其中文件已恢复')
    load()
  } catch (error) { toast.error(error.message) }
}

function purge(item) {
  ask({
    title: item.type === 'FOLDER' ? '彻底清理目录' : '彻底清理文件',
    message: `确定彻底清理“${item.name}”吗？`,
    detail: '清理后无法恢复，对应 Git 历史仍会保留在项目仓库中。',
    confirmText: '彻底清理',
    action: () => performPurge(item),
  })
}

async function performPurge(item) {
  const path = item.type === 'FILE' ? `/trash/documents/${item.id}` : `/trash/folders/${item.id}`
  try {
    await api(path, { method: 'DELETE' })
    toast.success('元数据已彻底清理')
    load()
  } catch (error) { toast.error(error.message) }
}

onMounted(() => Promise.all([load(), new Promise((r) => setTimeout(r, 150))]))
</script>

<template>
  <div>
    <div class="page-head">
      <div>
        <h1 class="page-title">回收站</h1>
      </div>
      <button class="btn" @click="load(true)"><RefreshCw :size="15" />刷新</button>
    </div>
    <div v-if="loading" class="loading-box"><span class="spinner" /></div>
    <div v-else-if="!items.length" class="card empty-state">
      <div class="empty-icon"><Trash2 /></div>
      <h3>回收站是空的</h3>
      <p>从项目文件页删除的文件和目录会暂存在这里。</p>
      <button class="btn btn-primary" @click="router.push('/projects')">返回项目仓库</button>
    </div>
    <section v-else class="card">
      <div class="card-header">
        <div><h2 class="card-title">已删除内容</h2><div class="card-sub">共 {{ total }} 项</div></div>
      </div>
      <div class="card-body" style="padding-top: 0">
        <div v-for="item in items" :key="`${item.type}-${item.id}`" class="trash-item">
          <span v-if="item.type === 'FOLDER'" class="file-tile" style="background: var(--amber-soft); color: var(--amber)"><Folder :size="18" /></span>
          <span v-else class="file-tile" :style="{ background: fileMeta(item.extension).bg, color: fileMeta(item.extension).color }">{{ fileMeta(item.extension).label }}</span>
          <div class="trash-info">
            <div style="font-weight: 700">{{ item.name }} <span class="badge" style="margin-left: 4px">{{ item.type === 'FOLDER' ? '目录' : '文件' }}</span></div>
            <div class="trash-meta">
              <span>项目：{{ item.projectName }}</span>
              <span>原路径：{{ item.path }}</span>
              <span v-if="item.type === 'FILE'">{{ formatBytes(item.sizeBytes) }} · v{{ item.currentVersionNo }}</span>
              <span>删除人：{{ item.deletedByName || '—' }}</span>
              <span>删除时间：{{ formatDate(item.deletedDate) }}</span>
            </div>
          </div>
          <div class="trash-actions">
            <button class="btn btn-sm btn-soft" @click="restore(item)"><RotateCcw :size="13" />恢复</button>
            <button class="btn btn-sm btn-danger" @click="purge(item)"><Trash2 :size="13" />彻底清理</button>
          </div>
        </div>
      </div>
    </section>

    <ConfirmDialog v-if="confirmState" :title="confirmState.title" :message="confirmState.message"
                   :detail="confirmState.detail" :confirm-text="confirmState.confirmText"
                   :loading="confirming" @confirm="confirm" @cancel="cancel" />
  </div>
</template>
