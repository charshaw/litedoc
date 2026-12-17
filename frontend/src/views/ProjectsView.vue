<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  FolderKanban, Plus, Search, Files, Users, GitFork, ArrowRight, Trash2,
  Folder, FolderOpen, FolderPlus, ChevronRight, Pencil, FolderInput
} from 'lucide-vue-next'
import { api, query } from '../api'
import { session } from '../session'
import { toast } from '../toast'
import { roleLabel } from '../utils'
import BaseModal from '../components/BaseModal.vue'
import ConfirmDialog from '../components/ConfirmDialog.vue'
import { useConfirm } from '../confirm'

const route = useRoute()
const router = useRouter()
const projects = ref([])
const projectFolders = ref([])
const keyword = ref('')
const loading = ref(true)
const createOpen = ref(false)
const saving = ref(false)
const form = ref({ code: '', name: '', description: '', defaultBranch: 'master', folderId: '0' })
const selectedFolderKey = ref('all')
const collapsedFolderIds = ref([])
const projectFolderOpen = ref(false)
const projectFolderForm = ref({ id: null, name: '', parentId: '0' })
const projectFolderSaving = ref(false)
const projectMoveOpen = ref(false)
const projectMoveTarget = ref(null)
const projectMoveFolderId = ref('0')
const { confirmState, confirming, ask, confirm, cancel } = useConfirm()
let timer = null

const isAdmin = computed(() => session.user?.systemRole === 'ADMIN')

const projectFolderTree = computed(() => {
  const groups = new Map()
  const ids = new Set(projectFolders.value.map((folder) => folder.id))
  for (const folder of projectFolders.value) {
    const key = String(folder.parentId || '0')
    if (!groups.has(key)) groups.set(key, [])
    groups.get(key).push(folder)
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
      const collapsed = collapsedFolderIds.value.includes(folder.id)
      rows.push({ ...folder, depth, hasChildren: children.length > 0, collapsed })
      if (children.length && !collapsed) walk(folder.id, depth + 1)
    }
  }
  const roots = projectFolders.value
    .filter((folder) => String(folder.parentId || '0') === '0' || !ids.has(String(folder.parentId)))
    .sort((a, b) => String(a.name).localeCompare(String(b.name), 'zh-CN'))
  for (const root of roots) {
    if (seen.has(root.id)) continue
    seen.add(root.id)
    const children = (groups.get(String(root.id)) || []).filter((child) => !seen.has(child.id))
    const collapsed = collapsedFolderIds.value.includes(root.id)
    rows.push({ ...root, depth: 0, hasChildren: children.length > 0, collapsed })
    if (children.length && !collapsed) walk(root.id, 1)
  }
  return rows
})

const projectFolderOptions = computed(() => projectFolders.value
  .map((folder) => ({ ...folder, depth: String(folder.path).split('/').length - 1 }))
  .sort((a, b) => String(a.path).localeCompare(String(b.path), 'zh-CN')))

const visibleProjects = computed(() => {
  if (selectedFolderKey.value === 'all') return projects.value
  return projects.value.filter((project) => project.folderId === selectedFolderKey.value)
})

async function load() {
  loading.value = true
  try {
    const [projectData, folderData] = await Promise.all([
      api(`/projects${query({ keyword: keyword.value })}`),
      api('/project-folders'),
    ])
    projects.value = projectData || []
    projectFolders.value = folderData || []
    const ids = new Set(projectFolders.value.map((folder) => folder.id))
    collapsedFolderIds.value = collapsedFolderIds.value.filter((id) => ids.has(id))
    if (selectedFolderKey.value !== 'all' && !ids.has(selectedFolderKey.value)) {
      selectedFolderKey.value = 'all'
    }
  } catch (error) {
    toast.error(error.message)
  } finally {
    loading.value = false
  }
}

function searchLater() {
  clearTimeout(timer)
  timer = setTimeout(load, 220)
}

function selectFolder(key) {
  selectedFolderKey.value = key
}

function toggleProjectFolder(folderId) {
  const index = collapsedFolderIds.value.indexOf(folderId)
  if (index >= 0) {
    collapsedFolderIds.value.splice(index, 1)
    return
  }
  const descendants = []
  const queue = [folderId]
  const visited = new Set(queue)
  while (queue.length) {
    const parentId = queue.shift()
    for (const folder of projectFolders.value) {
      if (String(folder.parentId || '0') !== String(parentId) || visited.has(folder.id)) continue
      visited.add(folder.id)
      descendants.push(folder.id)
      queue.push(folder.id)
    }
  }
  for (const id of [folderId, ...descendants]) {
    if (!collapsedFolderIds.value.includes(id)) collapsedFolderIds.value.push(id)
  }
}

function openCreateProject() {
  const folderId = selectedFolderKey.value !== 'all' ? selectedFolderKey.value : '0'
  form.value = { code: '', name: '', description: '', defaultBranch: 'master', folderId }
  createOpen.value = true
}

async function createProject() {
  if (!form.value.code.trim() || !form.value.name.trim()) {
    toast.error('请填写项目编码和项目名称')
    return
  }
  saving.value = true
  try {
    const created = await api('/projects', { method: 'POST', body: form.value })
    toast.success('项目与 Git 仓库已创建')
    createOpen.value = false
    router.push(`/projects/${created.id}/library`)
  } catch (error) {
    toast.error(error.message)
  } finally {
    saving.value = false
  }
}

function openCreateProjectFolder(parentId = null) {
  const fallbackParent = selectedFolderKey.value !== 'all' ? selectedFolderKey.value : '0'
  projectFolderForm.value = { id: null, name: '', parentId: String(parentId || fallbackParent) }
  projectFolderOpen.value = true
}

function openEditProjectFolder(folder) {
  projectFolderForm.value = { id: folder.id, name: folder.name, parentId: String(folder.parentId || '0') }
  projectFolderOpen.value = true
}

async function saveProjectFolder() {
  if (!projectFolderForm.value.name.trim()) {
    toast.error('请输入目录名称')
    return
  }
  projectFolderSaving.value = true
  try {
    const body = { name: projectFolderForm.value.name, parentId: projectFolderForm.value.parentId }
    if (projectFolderForm.value.id) {
      await api(`/admin/project-folders/${projectFolderForm.value.id}`, { method: 'PUT', body })
      toast.success('项目目录已更新')
    } else {
      await api('/admin/project-folders', { method: 'POST', body })
      toast.success('项目目录已创建')
    }
    projectFolderOpen.value = false
    await load()
  } catch (error) {
    toast.error(error.message)
  } finally {
    projectFolderSaving.value = false
  }
}

function deleteProjectFolder(folder) {
  ask({
    title: '删除项目目录',
    message: `确定删除目录「${folder.name}」吗？`,
    detail: '目录下存在子目录或项目时不能删除。',
    confirmText: '删除目录',
    action: () => performDeleteProjectFolder(folder),
  })
}

async function performDeleteProjectFolder(folder) {
  try {
    await api(`/admin/project-folders/${folder.id}`, { method: 'DELETE' })
    toast.success('项目目录已删除')
    if (selectedFolderKey.value === folder.id) selectedFolderKey.value = 'all'
    await load()
  } catch (error) {
    toast.error(error.message)
  }
}

function openProjectMove(project) {
  projectMoveTarget.value = project
  projectMoveFolderId.value = project.folderId || '0'
  projectMoveOpen.value = true
}

async function saveProjectMove() {
  const project = projectMoveTarget.value
  if (!project) return
  try {
    await api(`/projects/${project.id}`, {
      method: 'PUT',
      body: {
        name: project.name,
        description: project.description || '',
        defaultBranch: project.defaultBranch,
        folderId: projectMoveFolderId.value,
      },
    })
    projectMoveOpen.value = false
    toast.success('项目已移动到新目录')
    await load()
  } catch (error) {
    toast.error(error.message)
  }
}

function deleteProject(project) {
  if (Number(project.fileCount || 0) > 0) {
    toast.error('请先删除项目中的全部文件，再删除项目')
    return
  }
  ask({
    title: '删除项目',
    message: `确定删除项目“${project.name}”吗？`,
    detail: '项目对应的 Git 仓库和服务器最新原始文件将一并删除。',
    confirmText: '删除项目',
    action: () => performDeleteProject(project),
  })
}

async function performDeleteProject(project) {
  try {
    await api(`/projects/${project.id}`, { method: 'DELETE' })
    toast.success('项目已删除')
    load()
  } catch (error) {
    toast.error(error.message)
  }
}

onMounted(() => {
  load()
  if (route.query.new === '1') openCreateProject()
})
</script>

<template>
  <div>
    <div class="page-head">
      <div><h1 class="page-title">项目仓库</h1></div>
      <div class="head-actions">
        <button class="btn btn-primary" @click="openCreateProject"><Plus />新建项目</button>
      </div>
    </div>

    <div class="filter-row">
      <div class="search-box">
        <Search />
        <input v-model="keyword" class="input" placeholder="搜索项目名称、编码或说明…" @input="searchLater" />
      </div>
    </div>

    <div v-if="loading" class="loading-box"><span class="spinner" /><span>正在加载项目仓库…</span></div>
    <div v-else class="project-workspace">
      <aside class="card project-folder-panel">
        <div class="project-folder-title">
          <span>项目目录</span>
          <button v-if="isAdmin" class="icon-btn" title="新建项目目录" @click="openCreateProjectFolder()"><FolderPlus /></button>
        </div>
        <div class="project-folder-list">
          <button class="project-folder-item" :class="{ active: selectedFolderKey === 'all' }" @click="selectFolder('all')">
            <FolderKanban /><span class="folder-name">全部项目</span><span class="count">{{ projects.length }}</span>
          </button>
          <div v-for="folder in projectFolderTree" :key="folder.id" class="project-folder-item"
               :class="{ active: selectedFolderKey === folder.id, expanded: folder.hasChildren && !folder.collapsed }"
               role="button" tabindex="0" :style="{ paddingLeft: `${18 + folder.depth * 12}px` }"
               :title="folder.path" @click="selectFolder(folder.id)" @keydown.enter.prevent="selectFolder(folder.id)">
            <button v-if="folder.hasChildren" type="button" class="folder-toggle"
                    :title="folder.collapsed ? '展开子目录' : '折叠子目录'"
                    @click.stop="toggleProjectFolder(folder.id)" @keydown.stop>
              <ChevronRight />
            </button>
            <span v-else class="folder-toggle-spacer" />
            <FolderOpen v-if="selectedFolderKey === folder.id || (folder.hasChildren && !folder.collapsed)" />
            <Folder v-else />
            <span class="folder-name">{{ folder.name }}</span>
            <span class="count">{{ folder.directProjectCount }}</span>
            <span v-if="isAdmin" class="project-folder-actions">
              <button class="folder-action" title="编辑目录" @click.stop="openEditProjectFolder(folder)"><Pencil /></button>
              <button class="folder-action danger" title="删除目录" @click.stop="deleteProjectFolder(folder)"><Trash2 /></button>
            </span>
          </div>
        </div>
      </aside>

      <div class="project-list-area">
        <div v-if="!projects.length" class="card empty-state">
          <div class="empty-icon"><FolderKanban /></div>
          <h3>还没有可访问的项目</h3>
          <button class="btn btn-primary" @click="openCreateProject"><Plus />创建第一个项目</button>
        </div>
        <div v-else-if="!visibleProjects.length" class="card empty-state">
          <div class="empty-icon"><FolderOpen /></div>
          <h3>当前目录暂无项目</h3>
          <button v-if="isAdmin" class="btn" @click="openCreateProject"><Plus />在此目录新建项目</button>
        </div>
        <div v-else class="project-grid">
          <article v-for="project in visibleProjects" :key="project.id" class="card project-card">
            <div class="project-top">
              <span class="project-icon"><FolderKanban :size="21" /></span>
              <div style="flex: 1; min-width: 0">
                <h3 class="project-name">{{ project.name }}</h3>
                <div class="project-code">{{ project.code }} · {{ project.repoKey?.slice(0, 8) }}.git</div>
              </div>
              <span class="badge" :class="project.currentRole === 'ADMIN' ? 'badge-lime' : 'badge-green'">{{ project.currentRoleName || roleLabel(project.currentRole) }}</span>
            </div>
            <p class="project-desc">{{ project.description || '暂无项目说明' }}</p>
            <div class="project-meta-row">
              <span><Files :size="13" /> {{ project.fileCount }} 个文件</span>
              <span><Users :size="13" /> {{ project.memberCount }} 位成员</span>
              <span v-if="project.folderName"><Folder :size="13" /> {{ project.folderName }}</span>
              <span v-else><FolderOpen :size="13" /> 项目根目录</span>
            </div>
            <div class="project-actions">
              <button class="btn btn-primary btn-sm" @click="router.push(`/projects/${project.id}/library`)">进入项目 <ArrowRight :size="14" /></button>
              <button class="btn btn-sm" title="浏览 Git 仓库" @click="router.push(`/projects/${project.id}/repo`)"><GitFork :size="14" />仓库</button>
              <button v-if="isAdmin" class="btn btn-sm btn-icon" title="移动到项目目录" @click="openProjectMove(project)"><FolderInput :size="14" /></button>
              <button v-if="project.permissions?.includes('project:delete')" class="btn btn-sm btn-icon btn-danger" title="删除项目（需先删除全部文件）" @click="deleteProject(project)"><Trash2 :size="14" /></button>
            </div>
          </article>
        </div>
      </div>
    </div>

    <BaseModal v-if="createOpen" title="创建项目与 Git 仓库" @close="createOpen = false">
      <div class="form-grid">
        <div class="field">
          <label>项目编码</label>
          <input v-model="form.code" class="input" placeholder="例如 PRD、OPS-2026" maxlength="32" />
          <span class="field-hint">2-32 位字母、数字、下划线或短横线</span>
        </div>
        <div class="field">
          <label>默认分支</label>
          <input v-model="form.defaultBranch" class="input" placeholder="master" />
        </div>
        <div class="field full">
          <label>项目名称</label>
          <input v-model="form.name" class="input" placeholder="例如 产品研发资料库" maxlength="150" />
        </div>
        <div v-if="isAdmin" class="field full">
          <label>所属项目目录</label>
          <select v-model="form.folderId" class="select">
            <option value="0">全部项目（根目录）</option>
            <option v-for="folder in projectFolderOptions" :key="folder.id" :value="folder.id">{{ '　'.repeat(folder.depth) }}{{ folder.name }}</option>
          </select>
        </div>
        <div class="field full">
          <label>项目说明</label>
          <textarea v-model="form.description" class="textarea" placeholder="简要说明这个项目的用途和资料范围"></textarea>
        </div>
      </div>
      <template #footer>
        <button class="btn" @click="createOpen = false">取消</button>
        <button class="btn btn-primary" :disabled="saving" @click="createProject">{{ saving ? '正在初始化仓库…' : '创建项目' }}</button>
      </template>
    </BaseModal>

    <BaseModal v-if="projectFolderOpen" :title="projectFolderForm.id ? '编辑项目目录' : '新建项目目录'" @close="projectFolderOpen = false">
      <div class="form-grid">
        <div class="field"><label>目录名称</label><input v-model="projectFolderForm.name" class="input" maxlength="150" placeholder="例如 研发中心" @keyup.enter="saveProjectFolder" /></div>
        <div class="field"><label>上级目录</label>
          <select v-model="projectFolderForm.parentId" class="select">
            <option value="0">全部项目（根目录）</option>
            <option v-for="folder in projectFolderOptions.filter((f) => f.id !== projectFolderForm.id)" :key="folder.id" :value="folder.id">{{ '　'.repeat(folder.depth) }}{{ folder.name }}</option>
          </select>
        </div>
      </div>
      <template #footer>
        <button class="btn" @click="projectFolderOpen = false">取消</button>
        <button class="btn btn-primary" :disabled="projectFolderSaving" @click="saveProjectFolder">保存目录</button>
      </template>
    </BaseModal>

    <BaseModal v-if="projectMoveOpen && projectMoveTarget" title="移动项目" @close="projectMoveOpen = false">
      <div class="field">
        <label>目标项目目录</label>
        <select v-model="projectMoveFolderId" class="select">
          <option value="0">全部项目（根目录）</option>
          <option v-for="folder in projectFolderOptions" :key="folder.id" :value="folder.id">{{ '　'.repeat(folder.depth) }}{{ folder.name }}</option>
        </select>
      </div>
      <template #footer>
        <button class="btn" @click="projectMoveOpen = false">取消</button>
        <button class="btn btn-primary" @click="saveProjectMove">确认移动</button>
      </template>
    </BaseModal>

    <ConfirmDialog v-if="confirmState" :title="confirmState.title" :message="confirmState.message"
                   :detail="confirmState.detail" :confirm-text="confirmState.confirmText"
                   :loading="confirming" @confirm="confirm" @cancel="cancel" />
  </div>
</template>
