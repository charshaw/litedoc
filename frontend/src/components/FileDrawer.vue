<script setup>
import { ref, computed, onBeforeUnmount, onMounted, watch } from 'vue'
import {
  X, Download, History, Info, Eye, UploadCloud, RotateCcw, Share2, Pencil, Trash2, Copy, FolderInput, CheckCircle2,
  Maximize2, Minimize2,
} from 'lucide-vue-next'
import { api, query, copyText } from '../api'
import { toast } from '../toast'
import { fileMeta, formatBytes, formatDate } from '../utils'
import { editorKind } from '../utils'
import FilePreview from './FilePreview.vue'
import DocumentEditor from './DocumentEditor.vue'
import BaseModal from './BaseModal.vue'
import ConfirmDialog from './ConfirmDialog.vue'
import { useConfirm } from '../confirm'

const props = defineProps({
  documentId: { type: String, required: true },
  project: { type: Object, required: true },
  initialTab: { type: String, default: 'preview' },
})
const emit = defineEmits(['close', 'changed', 'deleted'])

const doc = ref(null)
const drawerRef = ref(null)
const versions = ref([])
const preview = ref(null)
const loading = ref(true)
const previewLoading = ref(true)
const tab = ref(props.initialTab)
const fullscreen = ref(false)
const editorDirty = ref(false)
const fileInput = ref(null)
const uploading = ref(false)
const newNote = ref('')
const editOpen = ref(false)
const editForm = ref({ name: '', description: '', tags: '' })
const moveOpen = ref(false)
const moveForm = ref({ folderId: '0', fileName: '' })
const folders = ref([])
const shareOpen = ref(false)
const shareForm = ref({ password: '', expireDate: '', allowDownload: true })
const createdShare = ref(null)
const saving = ref(false)
const { confirmState, confirming, ask, confirm, cancel } = useConfirm()

const meta = computed(() => fileMeta(doc.value?.extension))
const canEditDocument = computed(() => Boolean(
  doc.value && props.project.permissions?.includes('file:update') && editorKind(doc.value.extension),
))
const shareUrl = computed(() => createdShare.value ? `${window.location.origin}${createdShare.value.shareUrl}` : '')

async function load() {
  loading.value = true
  previewLoading.value = true
  try {
    const [detail, vers, prev, tree] = await Promise.all([
      api(`/documents/${props.documentId}`),
      api(`/documents/${props.documentId}/versions`),
      api(`/documents/${props.documentId}/preview`).catch(() => null),
      api(`/projects/${props.project.id}/folders/tree`).catch(() => ({ folders: [] })),
    ])
    doc.value = detail
    versions.value = vers || []
    preview.value = prev
    folders.value = tree.folders || []
  } catch (error) {
    toast.error(error.message)
    emit('close')
  } finally {
    loading.value = false
    previewLoading.value = false
  }
}

function openTab(nextTab) {
  if (nextTab === tab.value) return
  if (tab.value === 'editor' && editorDirty.value) {
    ask({
      title: '放弃未保存的编辑？',
      message: '当前编辑内容尚未保存为新版本。',
      detail: '离开编辑后，本次未保存的修改将丢失。',
      confirmText: '放弃修改',
      tone: 'danger',
      action: () => {
        editorDirty.value = false
        tab.value = nextTab
      },
    })
    return
  }
  tab.value = nextTab
}

function requestClose() {
  if (tab.value === 'editor' && editorDirty.value) {
    ask({
      title: '关闭前放弃未保存的编辑？',
      message: '当前编辑内容尚未保存为新版本。',
      detail: '关闭文件面板后，本次未保存的修改将丢失。',
      confirmText: '放弃并关闭',
      tone: 'danger',
      action: () => {
        editorDirty.value = false
        exitFullscreen()
        emit('close')
      },
    })
    return
  }
  exitFullscreen()
  emit('close')
}

function toggleFullscreen() {
  if (fullscreen.value) {
    exitFullscreen()
    return
  }
  fullscreen.value = true
  notifyFullscreenLayout()
  const element = drawerRef.value
  if (element?.requestFullscreen && document.fullscreenEnabled) {
    element.requestFullscreen()
      .then(notifyFullscreenLayout)
      .catch(() => {
        // Fall back to the viewport-sized drawer when native fullscreen is unavailable.
      })
  }
}

function exitFullscreen() {
  fullscreen.value = false
  notifyFullscreenLayout()
  if (document.fullscreenElement === drawerRef.value && document.exitFullscreen) {
    document.exitFullscreen().then(notifyFullscreenLayout).catch(() => {})
  }
}

function handleFullscreenChange() {
  if (!document.fullscreenElement && fullscreen.value) {
    fullscreen.value = false
  }
  notifyFullscreenLayout()
}

function notifyFullscreenLayout() {
  requestAnimationFrame(() => {
    requestAnimationFrame(() => {
      window.dispatchEvent(new CustomEvent('litedoc:fullscreen-change', {
        detail: { fullscreen: fullscreen.value },
      }))
    })
  })
}

function handleWindowKeydown(event) {
  if (event.key === 'Escape' && fullscreen.value && !confirmState.value) {
    exitFullscreen()
  }
}

async function onEditorSaved(updatedDoc) {
  doc.value = updatedDoc
  emit('changed')
  try {
    const [vers, prev] = await Promise.all([
      api(`/documents/${props.documentId}/versions`),
      api(`/documents/${props.documentId}/preview`).catch(() => null),
    ])
    versions.value = vers || []
    preview.value = prev
  } catch (error) {
    toast.error(error.message)
  }
}

function download(versionId = '') {
  const href = `/sd/api/documents/${props.documentId}/download${query({ versionId })}`
  const link = document.createElement('a')
  link.href = href
  link.download = ''
  document.body.appendChild(link)
  link.click()
  link.remove()
}

async function uploadVersion(event) {
  const file = event.target.files?.[0]
  event.target.value = ''
  if (!file) return
  uploading.value = true
  try {
    const form = new FormData()
    form.append('file', file)
    form.append('note', newNote.value || '')
    doc.value = await api(`/documents/${props.documentId}/versions`, { method: 'POST', body: form })
    toast.success('新版本已提交到 Git 仓库')
    newNote.value = ''
    await load()
    emit('changed')
  } catch (error) {
    toast.error(error.message)
  } finally {
    uploading.value = false
  }
}

function restoreVersion(version) {
  ask({
    title: '恢复历史版本',
    message: `确定将文件恢复到 v${version.versionNo} 吗？`,
    detail: '系统会创建新的恢复提交，原有 Git 历史不会被改写。',
    confirmText: '恢复版本',
    tone: 'primary',
    action: () => performRestoreVersion(version),
  })
}

async function performRestoreVersion(version) {
  try {
    doc.value = await api(`/documents/${props.documentId}/versions/${version.id}/restore`, { method: 'POST' })
    toast.success(`已恢复自 v${version.versionNo}，并生成新的 Git 提交`)
    await load()
    emit('changed')
  } catch (error) {
    toast.error(error.message)
  }
}

function openEdit() {
  editForm.value = { name: doc.value.name, description: doc.value.description || '', tags: doc.value.tags || '' }
  editOpen.value = true
}

async function saveEdit() {
  saving.value = true
  try {
    doc.value = await api(`/documents/${props.documentId}`, { method: 'PUT', body: editForm.value })
    editOpen.value = false
    toast.success('文件信息已更新')
    emit('changed')
  } catch (error) {
    toast.error(error.message)
  } finally {
    saving.value = false
  }
}

function openMove() {
  moveForm.value = { folderId: doc.value.folderId || '0', fileName: doc.value.fileName }
  moveOpen.value = true
}

async function saveMove() {
  saving.value = true
  try {
    doc.value = await api(`/documents/${props.documentId}/move`, { method: 'POST', body: moveForm.value })
    moveOpen.value = false
    toast.success('文件路径已更新并提交到 Git 仓库')
    emit('changed')
  } catch (error) {
    toast.error(error.message)
  } finally {
    saving.value = false
  }
}

function removeDocument() {
  ask({
    title: '移入回收站',
    message: `确定将“${doc.value.name}”移入回收站吗？`,
    detail: '当前版本会从最新文件中移除，历史版本仍可通过 Git 恢复。',
    confirmText: '移入回收站',
    action: performRemoveDocument,
  })
}

async function performRemoveDocument() {
  try {
    await api(`/documents/${props.documentId}`, { method: 'DELETE' })
    toast.success('文件已移入回收站')
    emit('changed')
    emit('deleted')
  } catch (error) {
    toast.error(error.message)
  }
}

function openShare() {
  shareForm.value = { password: '', expireDate: '', allowDownload: true }
  createdShare.value = null
  shareOpen.value = true
}

async function createShare() {
  saving.value = true
  try {
    createdShare.value = await api('/shares', {
      method: 'POST',
      body: { fileId: props.documentId, ...shareForm.value },
    })
    toast.success('分享链接已创建')
  } catch (error) {
    toast.error(error.message)
  } finally {
    saving.value = false
  }
}

async function copy(value) {
  try {
    await copyText(value)
    toast.success('分享链接已复制')
  } catch (_) {
    toast.error('复制失败')
  }
}

watch(() => props.documentId, () => {
  tab.value = props.initialTab
  exitFullscreen()
  editorDirty.value = false
  load()
})
onMounted(() => {
  load()
  window.addEventListener('keydown', handleWindowKeydown)
  document.addEventListener('fullscreenchange', handleFullscreenChange)
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleWindowKeydown)
  document.removeEventListener('fullscreenchange', handleFullscreenChange)
  if (document.fullscreenElement === drawerRef.value && document.exitFullscreen) {
    document.exitFullscreen().catch(() => {})
  }
})
</script>

<template>
  <Teleport to="body">
    <div class="drawer-mask" @click="requestClose" />
    <aside ref="drawerRef" class="drawer drawer-wide" :class="{ 'drawer-fullscreen': fullscreen }">
      <div v-if="loading || !doc" class="loading-box" style="height: 100%"><span class="spinner" /><span>正在加载文件…</span></div>
      <template v-else>
        <header class="drawer-head">
          <span class="file-tile" :style="{ background: meta.bg, color: meta.color }">{{ meta.label }}</span>
          <div class="drawer-title-wrap">
            <h2 class="drawer-title">{{ doc.name }}</h2>
            <div class="drawer-sub">{{ doc.path }} · v{{ doc.currentVersionNo }} · {{ formatBytes(doc.sizeBytes) }}</div>
          </div>
          <button class="icon-btn" :title="fullscreen ? '退出全屏' : '全屏'" @click="toggleFullscreen">
            <Minimize2 v-if="fullscreen" /><Maximize2 v-else />
          </button>
          <button v-if="project.permissions?.includes('file:download')" class="btn btn-sm" @click="download()"><Download :size="14" />下载</button>
          <button v-if="project.permissions?.includes('share:manage')" class="btn btn-sm" @click="openShare"><Share2 :size="14" />分享</button>
          <button class="icon-btn" @click="requestClose"><X /></button>
        </header>
        <div class="drawer-tabs">
          <button class="drawer-tab" :class="{ active: tab === 'preview' }" @click="openTab('preview')"><Eye :size="14" style="vertical-align: -2px" /> 预览</button>
          <button v-if="canEditDocument" class="drawer-tab" :class="{ active: tab === 'editor' }" @click="openTab('editor')"><Pencil :size="14" style="vertical-align: -2px" /> 编辑</button>
          <button class="drawer-tab" :class="{ active: tab === 'versions' }" @click="openTab('versions')"><History :size="14" style="vertical-align: -2px" /> 版本 ({{ versions.length }})</button>
          <button class="drawer-tab" :class="{ active: tab === 'info' }" @click="openTab('info')"><Info :size="14" style="vertical-align: -2px" /> 信息</button>
        </div>
        <div class="drawer-body" :class="{ 'drawer-body-editor': tab === 'editor' }">
          <template v-if="tab === 'preview'">
            <FilePreview :preview="preview" :loading="previewLoading" />
          </template>

          <template v-else-if="tab === 'editor'">
            <DocumentEditor
              :document-id="documentId"
              :doc="doc"
              :fullscreen="fullscreen"
              @saved="onEditorSaved"
              @dirty-change="editorDirty = $event"
            />
          </template>

          <template v-else-if="tab === 'versions'">
            <div v-if="project.permissions?.includes('file:update')" class="card card-pad" style="margin-bottom: 16px; background: #f8f9fb">
              <div style="display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap">
                <div style="font-weight: 800">上传一个新版本</div>
                <div style="display: flex; gap: 8px; align-items: center; flex-wrap: wrap">
                  <input v-model="newNote" class="input" style="width: 210px; height: 35px" placeholder="版本说明（可选）" maxlength="240" />
                  <input ref="fileInput" type="file" style="display: none" @change="uploadVersion" />
                  <button class="btn btn-primary btn-sm" :disabled="uploading" @click="fileInput.click()"><UploadCloud :size="14" />{{ uploading ? '上传中…' : '上传文件' }}</button>
                </div>
              </div>
            </div>
            <div class="versions-list">
              <article v-for="version in versions" :key="version.id" class="version-item" :class="{ current: version.versionNo === doc.currentVersionNo }">
                <span class="version-no">v{{ version.versionNo }}</span>
                <div class="version-main">
                  <div class="version-title">
                    <span>{{ version.fileName }}</span>
                    <span v-if="version.versionNo === doc.currentVersionNo" class="badge badge-green">当前版本</span>
                    <span class="commit-sha">{{ version.gitCommit?.slice(0, 8) }}</span>
                  </div>
                  <div class="version-note">{{ version.note || '未填写版本说明' }}</div>
                  <div class="version-meta">{{ version.creatorName || '系统' }} · {{ formatDate(version.createDate) }} · {{ formatBytes(version.sizeBytes) }}</div>
                </div>
                <div class="version-actions">
                  <button v-if="project.permissions?.includes('file:download')" class="btn btn-sm btn-icon" title="下载此版本" @click="download(version.id)"><Download :size="14" /></button>
                  <button v-if="version.versionNo !== doc.currentVersionNo && project.permissions?.includes('file:restore')" class="btn btn-sm" @click="restoreVersion(version)"><RotateCcw :size="13" />恢复</button>
                </div>
              </article>
            </div>
          </template>

          <template v-else>
            <div style="display: flex; gap: 8px; margin-bottom: 16px; flex-wrap: wrap">
              <button v-if="project.permissions?.includes('file:update')" class="btn btn-sm" @click="openEdit"><Pencil :size="14" />编辑信息</button>
              <button v-if="project.permissions?.includes('file:update')" class="btn btn-sm" @click="openMove"><FolderInput :size="14" />移动 / 重命名</button>
              <button v-if="project.permissions?.includes('file:delete')" class="btn btn-sm btn-danger" @click="removeDocument"><Trash2 :size="14" />移入回收站</button>
            </div>
            <dl class="info-list">
              <div class="info-row"><dt>显示名称</dt><dd>{{ doc.name }}</dd></div>
              <div class="info-row"><dt>仓库路径</dt><dd class="mono">{{ doc.path }}</dd></div>
              <div class="info-row"><dt>原始文件名</dt><dd>{{ doc.fileName }}</dd></div>
              <div class="info-row"><dt>说明</dt><dd>{{ doc.description || '—' }}</dd></div>
              <div class="info-row"><dt>标签</dt><dd><span v-if="!doc.tagList?.length">—</span><span v-for="tag in doc.tagList" :key="tag" class="tag" style="margin-right: 5px">{{ tag }}</span></dd></div>
              <div class="info-row"><dt>当前版本</dt><dd>v{{ doc.currentVersionNo }} · {{ formatBytes(doc.sizeBytes) }}</dd></div>
              <div class="info-row"><dt>SHA-256</dt><dd class="mono">{{ doc.checksumSha256 }}</dd></div>
              <div class="info-row"><dt>Git Commit</dt><dd class="mono">{{ doc.gitCommit }}</dd></div>
              <div class="info-row"><dt>Git Blob</dt><dd class="mono">{{ doc.gitBlobId }}</dd></div>
              <div class="info-row"><dt>创建信息</dt><dd>{{ doc.creatorName || '系统' }} · {{ formatDate(doc.createDate) }}</dd></div>
              <div class="info-row"><dt>最后更新</dt><dd>{{ doc.updaterName || '系统' }} · {{ formatDate(doc.updateDate) }}</dd></div>
              <div class="info-row"><dt>下载次数</dt><dd>{{ doc.downloadCount || 0 }}</dd></div>
            </dl>
          </template>
        </div>
      </template>
      <button v-if="fullscreen" class="fullscreen-exit-btn" title="退出全屏" @click="exitFullscreen">
        <Minimize2 :size="15" /><span>退出全屏</span>
      </button>
    </aside>

    <BaseModal v-if="editOpen" title="编辑文件信息" @close="editOpen = false">
      <div class="form-grid">
        <div class="field full"><label>显示名称</label><input v-model="editForm.name" class="input" maxlength="240" /></div>
        <div class="field full"><label>标签</label><input v-model="editForm.tags" class="input" placeholder="多个标签用逗号分隔" /></div>
        <div class="field full"><label>说明</label><textarea v-model="editForm.description" class="textarea" /></div>
      </div>
      <template #footer><button class="btn" @click="editOpen = false">取消</button><button class="btn btn-primary" :disabled="saving" @click="saveEdit">保存</button></template>
    </BaseModal>

    <BaseModal v-if="moveOpen" title="移动 / 重命名文件" @close="moveOpen = false">
      <div class="form-grid">
        <div class="field"><label>目标目录</label>
          <select v-model="moveForm.folderId" class="select">
            <option value="0">/ 项目根目录</option>
            <option v-for="folder in folders" :key="folder.id" :value="folder.id">{{ folder.path }}</option>
          </select>
        </div>
        <div class="field"><label>文件名</label><input v-model="moveForm.fileName" class="input" /></div>
      </div>
      <template #footer><button class="btn" @click="moveOpen = false">取消</button><button class="btn btn-primary" :disabled="saving" @click="saveMove">确认移动</button></template>
    </BaseModal>

    <BaseModal v-if="shareOpen" title="创建文件分享" @close="shareOpen = false">
      <template v-if="!createdShare">
        <div class="form-grid">
          <div class="field"><label>访问密码（可选）</label><input v-model="shareForm.password" class="input" type="password" placeholder="留空表示无需密码" /></div>
          <div class="field"><label>有效期（可选）</label><input v-model="shareForm.expireDate" class="input" type="date" /></div>
          <label class="permission-check full">
            <input v-model="shareForm.allowDownload" type="checkbox" />
            <span><strong>允许下载原文件</strong><small>关闭后访客只能在线预览，服务端也会拒绝下载请求。</small></span>
          </label>
        </div>
      </template>
      <template v-else>
        <div class="empty-icon" style="background: var(--green-soft); color: var(--green)"><CheckCircle2 /></div>
        <h3 style="text-align: center; margin: 0 0 6px">分享链接已生成</h3>
        <p style="text-align: center; color: var(--muted); margin: 0 0 16px">请将链接发送给需要查看文件的人</p>
        <div class="share-link"><code>{{ shareUrl }}</code><button class="icon-btn" @click="copy(shareUrl)"><Copy /></button></div>
        <div class="notice" style="margin-top: 14px" v-if="createdShare.hasPassword">此链接启用了访问密码，请通过其他方式告知对方。</div>
      </template>
      <template #footer>
        <template v-if="!createdShare">
          <button class="btn" @click="shareOpen = false">取消</button>
          <button class="btn btn-primary" :disabled="saving" @click="createShare">生成分享链接</button>
        </template>
        <template v-else>
          <button class="btn btn-primary" @click="copy(shareUrl)"><Copy :size="14" />复制链接</button>
          <button class="btn" @click="shareOpen = false">完成</button>
        </template>
      </template>
    </BaseModal>
  </Teleport>
  <ConfirmDialog v-if="confirmState" :title="confirmState.title" :message="confirmState.message"
                 :detail="confirmState.detail" :confirm-text="confirmState.confirmText"
                 :tone="confirmState.tone || 'danger'" :loading="confirming"
                 @confirm="confirm" @cancel="cancel" />
</template>
