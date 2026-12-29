<script setup>
import { ref, computed, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  Folder, FolderPlus, FolderOpen, ChevronRight, Search, UploadCloud, Plus, Trash2, FolderInput,
  MoreHorizontal, Download, Pencil, FileText, Home, ArrowUpDown, CheckSquare, X, Link2, ExternalLink, Eye
} from 'lucide-vue-next'
import { api, query } from '../api'
import { toast } from '../toast'
import { fileMeta, formatBytes, formatDate, editorKind } from '../utils'
import FileDrawer from './FileDrawer.vue'
import BaseModal from './BaseModal.vue'
import FileDropModal from './FileDropModal.vue'
import ConfirmDialog from './ConfirmDialog.vue'
import { useConfirm } from '../confirm'

const props = defineProps({ project: { type: Object, required: true } })
const emit = defineEmits(['changed'])
const route = useRoute()
const router = useRouter()

const folders = ref([])
const collapsedIds = ref([])
const rootFileCount = ref(0)
const docs = ref([])
const total = ref(0)
const totalPages = ref(0)
const folderId = ref('0')
const keyword = ref('')
const sort = ref('updated')
const page = ref(1)
const size = ref(50)
const loading = ref(true)
const uploading = ref(false)
const dragActive = ref(false)
const importing = ref(false)
const uploadModalOpen = ref(false)
const importModalOpen = ref(false)
const createDocOpen = ref(false)
const createDocSaving = ref(false)
const createDocForm = ref({ name: '', extension: 'md', content: '' })
const pendingUploads = ref([])
const pendingImports = ref([])
const selectedKeys = ref([])
const openDocId = ref(null)
const openDocTab = ref('preview')
const exporting = ref(false)

const folderOpen = ref(false)
const folderForm = ref({ name: '', parentId: '0', id: null })
const moveOpen = ref(false)
const moveFolderId = ref('0')
const metaOpen = ref(false)
const linkOpen = ref(false)
const linkMode = ref('create')
const linkTarget = ref(null)
const linkForm = ref({ name: '', url: '' })
const linkSaving = ref(false)
const { confirmState, confirming, ask, confirm, cancel } = useConfirm()
let searchTimer = null

const canUpload = computed(() => props.project.permissions?.includes('file:upload'))
const canUpdate = computed(() => props.project.permissions?.includes('file:update'))
const canDelete = computed(() => props.project.permissions?.includes('file:delete'))
const canDownload = computed(() => props.project.permissions?.includes('file:download'))
const currentFolder = computed(() => folders.value.find((f) => f.id === folderId.value) || null)
const currentLocationLabel = computed(() => currentFolder.value?.path || '项目根目录')
const breadcrumb = computed(() => {
  if (!currentFolder.value) return []
  const parts = currentFolder.value.path.split('/')
  return parts.map((name, index) => {
    const path = parts.slice(0, index + 1).join('/')
    return { name, folder: folders.value.find((f) => f.path === path) }
  }).filter((x) => x.folder)
})
const childFolders = computed(() => folders.value.filter((f) => String(f.parentId) === String(folderId.value)))
const folderTree = computed(() => {
  const groups = new Map()
  const folderIds = new Set(folders.value.map((folder) => folder.id))
  for (const folder of folders.value) {
    const parentKey = String(folder.parentId || '0')
    if (!groups.has(parentKey)) groups.set(parentKey, [])
    groups.get(parentKey).push(folder)
  }
  for (const list of groups.values()) {
    list.sort((a, b) => String(a.name).localeCompare(String(b.name), 'zh-CN'))
  }
  const rows = []
  const seen = new Set()
  const walk = (parentId, depth) => {
    for (const folder of groups.get(String(parentId)) || []) {
      if (seen.has(folder.id)) continue
      seen.add(folder.id)
      const children = (groups.get(String(folder.id)) || []).filter((child) => !seen.has(child.id))
      const collapsed = collapsedIds.value.includes(folder.id)
      rows.push({ ...folder, depth, hasChildren: children.length > 0, collapsed })
      if (children.length > 0 && !collapsed) walk(folder.id, depth + 1)
    }
  }
  const roots = folders.value
    .filter((folder) => String(folder.parentId || '0') === '0' || !folderIds.has(String(folder.parentId)))
    .sort((a, b) => String(a.name).localeCompare(String(b.name), 'zh-CN'))
  for (const root of roots) {
    if (seen.has(root.id)) continue
    seen.add(root.id)
    const children = (groups.get(String(root.id)) || []).filter((child) => !seen.has(child.id))
    const collapsed = collapsedIds.value.includes(root.id)
    rows.push({ ...root, depth: 0, hasChildren: children.length > 0, collapsed })
    if (children.length > 0 && !collapsed) walk(root.id, 1)
  }
  return rows
})
const selectedDocIds = computed(() => docs.value.filter((d) => selectedKeys.value.includes(`file:${d.id}`)).map((d) => d.id))
const selectedFolderIds = computed(() => childFolders.value.filter((f) => selectedKeys.value.includes(`folder:${f.id}`)).map((f) => f.id))
const selectedCount = computed(() => selectedDocIds.value.length + selectedFolderIds.value.length)
const allSelectableKeys = computed(() => [
  ...childFolders.value.map((f) => `folder:${f.id}`),
  ...docs.value.map((d) => `file:${d.id}`),
])
const allSelected = computed(() => allSelectableKeys.value.length > 0 && allSelectableKeys.value.every((key) => selectedKeys.value.includes(key)))

async function loadTree() {
  const tree = await api(`/projects/${props.project.id}/folders/tree`)
  folders.value = tree.folders || []
  const ids = new Set(folders.value.map((folder) => folder.id))
  collapsedIds.value = collapsedIds.value.filter((id) => ids.has(id))
  rootFileCount.value = tree.rootFileCount || 0
}

function toggleFolder(folderId) {
  const index = collapsedIds.value.indexOf(folderId)
  if (index >= 0) {
    collapsedIds.value.splice(index, 1)
    return
  }
  const descendants = []
  const queue = [folderId]
  const visited = new Set(queue)
  while (queue.length > 0) {
    const parentId = queue.shift()
    for (const folder of folders.value) {
      if (String(folder.parentId || '0') !== String(parentId) || visited.has(folder.id)) continue
      visited.add(folder.id)
      descendants.push(folder.id)
      queue.push(folder.id)
    }
  }
  for (const id of [folderId, ...descendants]) {
    if (!collapsedIds.value.includes(id)) collapsedIds.value.push(id)
  }
}

async function loadDocs() {
  loading.value = true
  try {
    const data = await api(`/projects/${props.project.id}/documents${query({
      folderId: folderId.value, keyword: keyword.value, sort: sort.value, page: page.value, size: size.value,
    })}`)
    docs.value = data.items || []
    total.value = data.total || 0
    totalPages.value = data.totalPages || 0
    const allowed = new Set(allSelectableKeys.value)
    selectedKeys.value = selectedKeys.value.filter((key) => allowed.has(key))
  } catch (error) {
    toast.error(error.message)
  } finally {
    loading.value = false
  }
}

async function reloadAll() {
  await Promise.all([loadTree(), loadDocs()])
  emit('changed')
}

function chooseFolder(id) {
  folderId.value = String(id || '0')
  page.value = 1
  selectedKeys.value = []
  loadDocs()
}

function searchLater() {
  clearTimeout(searchTimer)
  searchTimer = setTimeout(() => { page.value = 1; loadDocs() }, 260)
}

function openCreateFolder(parentId = folderId.value) {
  folderForm.value = { name: '', parentId: String(parentId || '0'), id: null }
  folderOpen.value = true
}

function openEditFolder(folder) {
  folderForm.value = { name: folder.name, parentId: String(folder.parentId || '0'), id: folder.id }
  folderOpen.value = true
}

async function saveFolder() {
  if (!folderForm.value.name.trim()) { toast.error('请输入目录名称'); return }
  try {
    if (folderForm.value.id) {
      await api(`/projects/${props.project.id}/folders/${folderForm.value.id}`, {
        method: 'PUT', body: { name: folderForm.value.name, parentId: folderForm.value.parentId },
      })
      toast.success('目录已更新')
    } else {
      await api(`/projects/${props.project.id}/folders`, {
        method: 'POST', body: { name: folderForm.value.name, parentId: folderForm.value.parentId },
      })
      toast.success('目录已创建')
    }
    folderOpen.value = false
    await reloadAll()
  } catch (error) {
    toast.error(error.message)
  }
}

function deleteFolder(folder) {
  ask({
    title: '删除目录',
    message: `确定将目录“${folder.name}”及其中文件移入回收站吗？`,
    confirmText: '移入回收站',
    action: () => performDeleteFolder(folder),
  })
}

async function performDeleteFolder(folder) {
  try {
    await api(`/projects/${props.project.id}/folders/${folder.id}`, { method: 'DELETE' })
    toast.success('目录已移入回收站')
    if (folderId.value === folder.id) folderId.value = String(folder.parentId || '0')
    await reloadAll()
  } catch (error) {
    toast.error(error.message)
  }
}

function openUploadModal() {
  pendingUploads.value = []
  uploadModalOpen.value = true
}

function openCreateDocument() {
  createDocForm.value = { name: '', extension: 'md', content: '' }
  createDocOpen.value = true
}

async function createTextDocument() {
  const name = createDocForm.value.name.trim()
  if (!name) {
    toast.error('请输入文件名')
    return
  }
  createDocSaving.value = true
  try {
    const created = await api(`/projects/${props.project.id}/documents/new`, {
      method: 'POST',
      body: {
        folderId: folderId.value,
        name,
        extension: createDocForm.value.extension,
        content: createDocForm.value.content,
      },
    })
    createDocOpen.value = false
    toast.success(`已新建 ${created.fileName}，并生成 Git 提交 ${created.gitCommitShort || ''}`)
    await reloadAll()
  } catch (error) {
    toast.error(error.message)
  } finally {
    createDocSaving.value = false
  }
}

function openImportModal() {
  pendingImports.value = []
  importModalOpen.value = true
}

async function submitUploads() {
  const files = [...pendingUploads.value]
  if (!files.length) return
  uploading.value = true
  try {
    const form = new FormData()
    files.forEach((file) => form.append('files', file))
    form.append('folderId', folderId.value)
    await api(`/projects/${props.project.id}/documents/upload`, { method: 'POST', body: form })
    toast.success(files.length === 1 ? '文件已上传并提交到 Git 仓库' : `${files.length} 个文件已作为一个提交写入仓库`)
    uploadModalOpen.value = false
    pendingUploads.value = []
    await reloadAll()
  } catch (error) {
    toast.error(error.message)
  } finally {
    uploading.value = false
  }
}

async function submitImports() {
  const files = [...pendingImports.value]
  if (!files.length) return
  importing.value = true
  let completed = 0
  let importedFiles = 0
  let updatedFiles = 0
  let createdFolders = 0
  let failure = null
  try {
    for (const file of files) {
      const form = new FormData()
      form.append('file', file)
      form.append('folderId', folderId.value)
      try {
        const result = await api(`/projects/${props.project.id}/import-zip`, { method: 'POST', body: form })
        completed++
        importedFiles += Number(result.importedFiles || 0)
        updatedFiles += Number(result.updatedFiles || 0)
        createdFolders += Number(result.createdFolders || 0)
      } catch (error) {
        failure = error
        break
      }
    }
    if (completed > 0) {
      const parts = []
      if (importedFiles) parts.push(`新增 ${importedFiles} 个文件`)
      if (updatedFiles) parts.push(`更新 ${updatedFiles} 个同名文件`)
      if (createdFolders) parts.push(`创建 ${createdFolders} 个目录`)
      toast.success(parts.length ? `ZIP 导入完成：${parts.join('，')}` : 'ZIP 导入完成')
      pendingImports.value = files.slice(completed)
      await reloadAll()
    }
    if (failure) {
      toast.error(failure.message)
    } else {
      importModalOpen.value = false
      pendingImports.value = []
    }
  } finally {
    importing.value = false
  }
}

function onDrop(event) {
  dragActive.value = false
  const files = Array.from(event.dataTransfer?.files || [])
  if (!files.length) return
  pendingUploads.value = files
  uploadModalOpen.value = true
}

function toggleSelect(kind, id) {
  const key = `${kind}:${id}`
  const index = selectedKeys.value.indexOf(key)
  if (index >= 0) selectedKeys.value.splice(index, 1)
  else selectedKeys.value.push(key)
}

function toggleAll() {
  selectedKeys.value = allSelected.value ? [] : [...allSelectableKeys.value]
}

function isSelected(kind, id) {
  return selectedKeys.value.includes(`${kind}:${id}`)
}

function batchDelete() {
  if (!selectedCount.value) return
  ask({
    title: '批量移入回收站',
    message: `确定将选中的 ${selectedCount.value} 项移入回收站吗？`,
    detail: '选中的目录会连同其子目录和文件一并移入回收站。',
    confirmText: '移入回收站',
    action: performBatchDelete,
  })
}

async function performBatchDelete() {
  try {
    for (const folder of selectedFolderIds.value) {
      await api(`/projects/${props.project.id}/folders/${folder}`, { method: 'DELETE' })
    }
    if (selectedDocIds.value.length) {
      await api(`/projects/${props.project.id}/documents/batch-delete`, {
        method: 'POST', body: { ids: selectedDocIds.value },
      })
    }
    toast.success('所选内容已移入回收站')
    selectedKeys.value = []
    await reloadAll()
  } catch (error) {
    toast.error(error.message)
  }
}

function openBatchMove() {
  moveFolderId.value = folderId.value
  moveOpen.value = true
}

async function batchMove() {
  try {
    const target = folders.value.find((f) => f.id === moveFolderId.value)
    for (const folder of childFolders.value.filter((f) => selectedFolderIds.value.includes(f.id))) {
      if (folder.id === moveFolderId.value || (target && target.path.startsWith(`${folder.path}/`))) {
        throw new Error('不能将目录移动到自身或其子目录')
      }
    }
    for (const folder of childFolders.value.filter((f) => selectedFolderIds.value.includes(f.id))) {
      await api(`/projects/${props.project.id}/folders/${folder.id}`, {
        method: 'PUT', body: { name: folder.name, parentId: moveFolderId.value },
      })
    }
    if (selectedDocIds.value.length) {
      await api(`/projects/${props.project.id}/documents/batch-move`, {
        method: 'POST', body: { ids: selectedDocIds.value, folderId: moveFolderId.value },
      })
    }
    moveOpen.value = false
    selectedKeys.value = []
    toast.success('所选内容已移动')
    await reloadAll()
  } catch (error) {
    toast.error(error.message)
  }
}

function download(doc) {
  const link = document.createElement('a')
  link.href = `/sd/api/documents/${doc.id}/download`
  document.body.appendChild(link)
  link.click()
  link.remove()
}

function normalizeHttpUrl(input) {
  let value = String(input || '').replace(/^\uFEFF/, '').trim().replace(/\\/g, '')
  if (!value) throw new Error('请输入跳转链接')
  if (!/^[a-zA-Z][a-zA-Z0-9+.-]*:/.test(value)) value = `https://${value}`
  let parsed
  try {
    parsed = new URL(value)
  } catch (_) {
    throw new Error('链接格式不正确')
  }
  if (!['http:', 'https:'].includes(parsed.protocol)) {
    throw new Error('仅支持 http 或 https 链接')
  }
  return parsed.href
}

function openLink(doc) {
  const open = (value) => {
    try {
      const url = normalizeHttpUrl(value)
      window.open(url, '_blank', 'noopener,noreferrer')
    } catch (error) {
      toast.error(error.message)
    }
  }
  if (doc.linkUrl) {
    open(doc.linkUrl)
  } else {
    api(`/documents/${doc.id}`)
      .then((detail) => open(detail.linkUrl))
      .catch((error) => toast.error(error.message))
  }
}

function openDocument(doc, tab = 'preview') {
  if (doc.extension === 'lnk') openLink(doc)
  else {
    openDocTab.value = tab
    openDocId.value = doc.id
  }
}

function openEditDocument(doc) {
  openDocument(doc, 'editor')
}

function openCreateLink() {
  linkMode.value = 'create'
  linkTarget.value = null
  linkForm.value = { name: '', url: '' }
  linkOpen.value = true
}

async function openEditLink(doc) {
  try {
    const detail = await api(`/documents/${doc.id}`)
    linkMode.value = 'edit'
    linkTarget.value = detail
    linkForm.value = { name: detail.name, url: detail.linkUrl || '' }
    linkOpen.value = true
  } catch (error) {
    toast.error(error.message)
  }
}

async function saveLink() {
  let url
  try {
    url = normalizeHttpUrl(linkForm.value.url)
  } catch (error) {
    toast.error(error.message)
    return
  }
  linkSaving.value = true
  try {
    if (linkMode.value === 'create') {
      await api(`/projects/${props.project.id}/links`, {
        method: 'POST',
        body: { folderId: folderId.value, name: linkForm.value.name, url },
      })
      toast.success('链接已创建')
    } else {
      await api(`/documents/${linkTarget.value.id}/link`, { method: 'PUT', body: { url } })
      toast.success('链接已更新')
    }
    linkOpen.value = false
    linkTarget.value = null
    await reloadAll()
  } catch (error) {
    toast.error(error.message)
  } finally {
    linkSaving.value = false
  }
}

async function exportSelected() {
  if (!selectedCount.value || exporting.value) return
  exporting.value = true
  try {
    const response = await fetch(`/sd/api/projects/${props.project.id}/export`, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ documentIds: selectedDocIds.value, folderIds: selectedFolderIds.value }),
    })
    if (!response.ok) {
      const payload = await response.json().catch(() => null)
      throw new Error(payload?.message || '导出失败')
    }
    const blob = await response.blob()
    const disposition = response.headers.get('content-disposition') || ''
    const match = disposition.match(/filename\*=UTF-8''([^;]+)/i)
    const fileName = match ? decodeURIComponent(match[1]) : `${props.project.code}-selected.zip`
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = fileName
    document.body.appendChild(link)
    link.click()
    link.remove()
    URL.revokeObjectURL(url)
    toast.success('所选内容已导出')
  } catch (error) {
    toast.error(error.message)
  } finally {
    exporting.value = false
  }
}

function onDrawerChanged() {
  reloadAll()
}

function onDrawerDeleted() {
  openDocId.value = null
  openDocTab.value = 'preview'
  reloadAll()
}

function closeDrawer() {
  openDocId.value = null
  openDocTab.value = 'preview'
  router.replace({ query: {} })
}

async function openFromQuery() {
  const id = route.query.doc ? String(route.query.doc) : ''
  if (!id) return
  const detail = await api(`/documents/${id}`)
  if (detail.extension === 'lnk') {
    openLink(detail)
    router.replace({ query: {} })
  } else {
    openDocId.value = id
  }
}

watch(folderId, () => {})
watch(() => route.query.doc, (id) => { if (id) openDocId.value = String(id) })
onMounted(async () => {
  try {
    await Promise.all([loadTree(), loadDocs()])
    await openFromQuery()
  } catch (error) {
    toast.error(error.message)
  }
})
</script>

<template>
  <div class="workspace-grid">
    <aside class="card folder-panel">
      <div class="folder-title" style="display: flex; align-items: center; justify-content: space-between">
        <span>项目文件树</span>
        <button v-if="canUpdate" class="icon-btn" title="在当前位置新建目录" @click="openCreateFolder(folderId)"><FolderPlus /></button>
      </div>
      <div class="folder-list">
        <button class="folder-item" :class="{ active: folderId === '0' }" @click="chooseFolder('0')">
          <Home />项目根目录 <span class="count">{{ rootFileCount }}</span>
        </button>
        <div v-for="folder in folderTree" :key="folder.id" class="folder-item" role="button" tabindex="0"
                :class="{ active: folderId === folder.id, expanded: folder.hasChildren && !folder.collapsed }"
                :style="{ paddingLeft: `${6 + folder.depth * 12}px` }" :title="folder.path"
                @click="chooseFolder(folder.id)" @keydown.enter.prevent="chooseFolder(folder.id)">
          <button v-if="folder.hasChildren" type="button" class="folder-toggle"
                  :title="folder.collapsed ? '展开子目录' : '折叠子目录'"
                  :aria-label="folder.collapsed ? '展开子目录' : '折叠子目录'"
                  @click.stop="toggleFolder(folder.id)" @keydown.stop>
            <ChevronRight />
          </button>
          <span v-else class="folder-toggle-spacer" />
          <FolderOpen v-if="folderId === folder.id || (folder.hasChildren && !folder.collapsed)" /><Folder v-else />
          <span class="folder-name">{{ folder.name }}</span>
          <span class="count">{{ folder.fileCount }}</span>
        </div>
      </div>
    </aside>

    <section class="card files-panel" :class="{ 'drag-over': dragActive }"
             @dragover.prevent="dragActive = true" @dragleave.self="dragActive = false" @drop.prevent="onDrop">
      <div class="files-toolbar">
        <div class="breadcrumb">
          <button @click="chooseFolder('0')"><Home :size="13" style="vertical-align: -2px" /> 根目录</button>
          <template v-for="item in breadcrumb" :key="item.folder.id">
            <ChevronRight :size="13" />
            <button :class="{ current: item.folder.id === folderId }" @click="chooseFolder(item.folder.id)">{{ item.name }}</button>
          </template>
        </div>
        <div class="search-box">
          <Search />
          <input v-model="keyword" class="input" placeholder="筛选当前目录文件…" @input="searchLater" />
        </div>
        <select v-model="sort" class="select" style="width: 112px; height: 35px; font-size: 12px" @change="loadDocs">
          <option value="updated">最近更新</option>
          <option value="oldest">最早更新</option>
          <option value="name">按名称</option>
          <option value="size">按大小</option>
        </select>
        <button v-if="canUpload" class="btn btn-sm" @click="openCreateDocument"><FileText :size="14" />新建文档</button>
        <button v-if="canUpload" class="btn btn-sm" @click="openCreateLink"><Link2 :size="14" />新建链接</button>
        <button v-if="canUpload" class="btn btn-sm" @click="openImportModal"><FolderInput :size="14" />导入 ZIP</button>
        <button v-if="canUpload" class="btn btn-primary btn-sm" @click="openUploadModal"><UploadCloud :size="14" />上传文件</button>
      </div>

      <div v-if="selectedCount" class="batch-bar">
        <CheckSquare :size="15" />已选择 {{ selectedCount }} 项
        <span class="spacer" />
        <button v-if="canDownload" class="btn btn-sm" :disabled="exporting" @click="exportSelected"><Download :size="13" />{{ exporting ? '导出中…' : '导出' }}</button>
        <button v-if="canUpdate" class="btn btn-sm" @click="openBatchMove"><FolderInput :size="13" />移动到</button>
        <button v-if="canDelete" class="btn btn-sm btn-danger" @click="batchDelete"><Trash2 :size="13" />删除</button>
        <button class="btn btn-sm btn-ghost" @click="selectedKeys = []"><X :size="13" />取消</button>
      </div>

      <div v-if="loading" class="loading-box"><span class="spinner" /><span>读取项目仓库…</span></div>
      <template v-else>
        <div v-if="!docs.length && !childFolders.length && !keyword" class="empty-state">
          <div class="empty-icon"><FileText /></div>
          <h3>{{ canUpload ? '这个目录还是空的' : '这个目录暂无文件' }}</h3>
          <button v-if="canUpload" class="btn btn-primary" @click="openUploadModal"><UploadCloud :size="15" />上传文件</button>
        </div>
        <div v-else class="table-wrap">
          <table class="data-table">
            <thead>
              <tr>
                <th style="width: 38px"><input class="row-check" type="checkbox" :checked="allSelected" @change="toggleAll" /></th>
                <th>名称</th><th>标签</th><th>大小</th><th>版本</th><th>更新人</th><th>更新时间</th><th style="width: 115px"></th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="folder in childFolders" :key="folder.id" :class="{ selected: isSelected('folder', folder.id) }" style="cursor: pointer" @dblclick="chooseFolder(folder.id)">
                <td><input class="row-check" type="checkbox" :checked="isSelected('folder', folder.id)" @click.stop @change="toggleSelect('folder', folder.id)" /></td>
                <td>
                  <div class="file-name-cell">
                    <span class="file-tile" style="background: var(--amber-soft); color: var(--amber); font-size: 15px"><FolderOpen /></span>
                    <div style="min-width: 0"><div class="name">{{ folder.name }}</div><div class="path">{{ folder.path }}</div></div>
                  </div>
                </td>
                <td><span class="badge badge-amber">目录</span></td>
                <td>{{ folder.fileCount }} 个文件</td><td>—</td><td>—</td><td>{{ formatDate(folder.updateDate) }}</td>
                <td>
                  <div class="cell-actions">
                    <button class="icon-btn" title="打开目录" @click.stop="chooseFolder(folder.id)"><FolderOpen /></button>
                    <button v-if="canUpdate" class="icon-btn" title="编辑目录" @click.stop="openEditFolder(folder)"><Pencil /></button>
                    <button v-if="canDelete" class="icon-btn danger" title="删除目录" @click.stop="deleteFolder(folder)"><Trash2 /></button>
                  </div>
                </td>
              </tr>
              <tr v-for="doc in docs" :key="doc.id" :class="{ selected: isSelected('file', doc.id) }">
                <td><input class="row-check" type="checkbox" :checked="isSelected('file', doc.id)" @click.stop @change="toggleSelect('file', doc.id)" /></td>
                <td style="cursor: pointer" @click="openDocument(doc)">
                  <div class="file-name-cell">
                    <span class="file-tile" :style="{ background: fileMeta(doc.extension).bg, color: fileMeta(doc.extension).color }">
                      <Link2 v-if="doc.extension === 'lnk'" :size="15" />
                      <template v-else>{{ fileMeta(doc.extension).label }}</template>
                    </span>
                    <div style="min-width: 0"><div class="name">{{ doc.name }}</div><div class="path">{{ doc.fileName }}</div></div>
                  </div>
                </td>
                <td><div class="tags"><span v-for="tag in doc.tagList" :key="tag" class="tag">{{ tag }}</span><span v-if="!doc.tagList?.length" style="color: var(--muted-2)">—</span></div></td>
                <td>{{ formatBytes(doc.sizeBytes) }}</td>
                <td><span class="badge">v{{ doc.currentVersionNo }}</span></td>
                <td>{{ doc.updaterName || '—' }}</td>
                <td>{{ formatDate(doc.updateDate) }}</td>
                <td>
                  <div class="cell-actions">
                    <template v-if="doc.extension === 'lnk'">
                      <button v-if="canUpdate" class="icon-btn" title="编辑链接" @click="openEditLink(doc)"><Pencil /></button>
                      <button class="icon-btn" title="打开链接" @click="openLink(doc)"><ExternalLink /></button>
                    </template>
                    <template v-else>
                      <button v-if="project.permissions?.includes('file:download')" class="icon-btn" title="下载" @click="download(doc)"><Download /></button>
                      <button v-if="canUpdate && editorKind(doc.extension)" class="icon-btn" title="编辑" @click.stop="openEditDocument(doc)"><Pencil /></button>
                      <button class="icon-btn" title="预览" @click.stop="openDocument(doc)"><Eye /></button>
                    </template>
                  </div>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-if="total > size" class="pager">
          <span>共 {{ total }} 个文件 · 第 {{ page }} / {{ totalPages }} 页</span>
          <div class="pager-actions">
            <button class="btn btn-sm" :disabled="page <= 1" @click="page--; loadDocs()">上一页</button>
            <button class="btn btn-sm" :disabled="page >= totalPages" @click="page++; loadDocs()">下一页</button>
          </div>
        </div>
      </template>
    </section>

    <FileDrawer v-if="openDocId" :document-id="openDocId" :project="project" :initial-tab="openDocTab" @close="closeDrawer" @changed="onDrawerChanged" @deleted="onDrawerDeleted" />

    <BaseModal v-if="folderOpen" :title="folderForm.id ? '编辑目录' : '新建目录'" @close="folderOpen = false">
      <div class="form-grid">
        <div class="field"><label>目录名称</label><input v-model="folderForm.name" class="input" placeholder="请输入目录名称" maxlength="150" @keyup.enter="saveFolder" /></div>
        <div class="field"><label>上级目录</label>
          <select v-model="folderForm.parentId" class="select">
            <option value="0">/ 项目根目录</option>
            <option v-for="folder in folders.filter((f) => f.id !== folderForm.id)" :key="folder.id" :value="folder.id">{{ folder.path }}</option>
          </select>
        </div>
      </div>
      <template #footer><button class="btn" @click="folderOpen = false">取消</button><button class="btn btn-primary" @click="saveFolder">{{ folderForm.id ? '保存修改' : '创建目录' }}</button></template>
    </BaseModal>

    <BaseModal v-if="moveOpen" title="批量移动所选内容" @close="moveOpen = false">
      <div class="field"><label>目标目录</label>
        <select v-model="moveFolderId" class="select">
          <option value="0">/ 项目根目录</option>
          <option v-for="folder in folders" :key="folder.id" :value="folder.id">{{ folder.path }}</option>
        </select>
      </div>
      <template #footer><button class="btn" @click="moveOpen = false">取消</button><button class="btn btn-primary" @click="batchMove">确认移动</button></template>
    </BaseModal>

    <BaseModal v-if="linkOpen" :title="linkMode === 'create' ? '新建链接' : '编辑链接'" @close="linkOpen = false">
      <div class="form-grid">
        <div class="field full">
          <label>链接名称</label>
          <input v-model="linkForm.name" class="input" placeholder="例如 项目官网" maxlength="150" :disabled="linkMode === 'edit'" />
        </div>
        <div class="field full">
          <label>跳转链接</label>
          <input v-model="linkForm.url" class="input" placeholder="https://example.com" @keyup.enter="saveLink" />
        </div>
      </div>
      <template #footer>
        <button class="btn" @click="linkOpen = false">取消</button>
        <button class="btn btn-primary" :disabled="linkSaving" @click="saveLink">{{ linkSaving ? '保存中…' : (linkMode === 'create' ? '创建链接' : '保存链接') }}</button>
      </template>
    </BaseModal>

    <BaseModal v-if="createDocOpen" title="新建文档" @close="createDocOpen = false">
      <div class="form-grid">
        <div class="field">
          <label>文件名</label>
          <input v-model="createDocForm.name" class="input" maxlength="180" placeholder="例如：产品说明" @keyup.enter="createTextDocument" />
        </div>
        <div class="field">
          <label>文档类型</label>
          <select v-model="createDocForm.extension" class="select">
            <option value="txt">TXT 纯文本 (.txt)</option>
            <option value="md">Markdown (.md)</option>
            <option value="json">JSON (.json)</option>
          </select>
        </div>
        <div class="field full">
          <label>初始内容（可选）</label>
          <textarea v-model="createDocForm.content" class="textarea" style="min-height: 150px" placeholder="可以留空，创建后再编辑" />
        </div>
      </div>
      <div class="card-sub" style="margin-top: 10px">创建位置：“{{ currentLocationLabel }}”。扩展名将自动设置为 .{{ createDocForm.extension }}，创建后会显示在当前列表中。</div>
      <template #footer>
        <button class="btn" @click="createDocOpen = false">取消</button>
        <button class="btn btn-primary" :disabled="createDocSaving" @click="createTextDocument">{{ createDocSaving ? '创建中…' : '创建文档' }}</button>
      </template>
    </BaseModal>

    <FileDropModal v-if="uploadModalOpen" v-model:files="pendingUploads" title="上传文件"
                   :hint="`上传至：「${currentLocationLabel}」。同名文件将作为新版本提交。`"
                   :submitting="uploading" submitting-text="上传中…" confirm-text="上传文件"
                   @confirm="submitUploads" @cancel="uploadModalOpen = false" @invalid="toast.error" />

    <FileDropModal v-if="importModalOpen" v-model:files="pendingImports" title="导入 ZIP" accept=".zip"
                   :multiple="false"
                   :hint="`压缩包内的文件和目录会解压到当前目录：「${currentLocationLabel}」。同名文件将作为新版本处理。`"
                   :submitting="importing" submitting-text="导入中…" confirm-text="导入 ZIP"
                   @confirm="submitImports" @cancel="importModalOpen = false" @invalid="toast.error" />

    <ConfirmDialog v-if="confirmState" :title="confirmState.title" :message="confirmState.message"
                   :detail="confirmState.detail" :confirm-text="confirmState.confirmText"
                   :loading="confirming" @confirm="confirm" @cancel="cancel" />
  </div>
</template>
