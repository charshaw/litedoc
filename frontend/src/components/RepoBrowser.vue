<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import {
  GitBranch, Folder, FileText, ChevronRight, Copy, Download, GitCommitHorizontal, Clock3
} from 'lucide-vue-next'
import { api, query, copyText } from '../api'
import { toast } from '../toast'
import { fileMeta, formatBytes, formatDate } from '../utils'
import FilePreview from './FilePreview.vue'
import BaseModal from './BaseModal.vue'

const props = defineProps({ project: { type: Object, required: true } })
const router = useRouter()
const tree = ref(null)
const loading = ref(true)
const selected = ref(null)
const selectedLoading = ref(false)
const cloneInfo = ref(null)
const cloneOpen = ref(false)
const readmePreview = ref(null)

const crumbs = computed(() => {
  const path = tree.value?.path || ''
  if (!path) return []
  const parts = path.split('/')
  return parts.map((name, index) => ({ name, path: parts.slice(0, index + 1).join('/') }))
})

async function loadTree(path = '') {
  loading.value = true
  try {
    tree.value = await api(`/projects/${props.project.id}/repo/tree${query({ ref: props.project.defaultBranch, path })}`)
  } catch (error) {
    toast.error(error.message)
  } finally {
    loading.value = false
  }
}

async function loadBlob(path) {
  selectedLoading.value = true
  selected.value = { path, loading: true }
  try {
    const data = await api(`/projects/${props.project.id}/repo/blob${query({ ref: props.project.defaultBranch, path })}`)
    selected.value = data
  } catch (error) {
    toast.error(error.message)
    selected.value = null
  } finally {
    selectedLoading.value = false
  }
}

async function openItem(item) {
  if (item.type === 'directory') {
    selected.value = null
    await loadTree(item.path)
  } else {
    await loadBlob(item.path)
  }
}

async function enterRoot() {
  selected.value = null
  await loadTree('')
}

function rawUrl(path, download = false) {
  return `/sd/api/projects/${props.project.id}/repo/raw${query({ ref: props.project.defaultBranch, path, download })}`
}

function downloadSelected() {
  if (!selected.value?.path) return
  const link = document.createElement('a')
  link.href = rawUrl(selected.value.path, true)
  document.body.appendChild(link)
  link.click()
  link.remove()
}

async function copy(value) {
  try { await copyText(value); toast.success('仓库地址已复制') } catch (_) { toast.error('复制失败') }
}

onMounted(async () => {
  try {
    cloneInfo.value = await api(`/projects/${props.project.id}/clone-info`)
  } catch (_) {}
  await loadTree('')
  const readme = tree.value?.items?.find((item) => item.type === 'file' && item.name.toLowerCase() === 'readme.md')
  if (readme) await loadBlob(readme.path)
})
</script>

<template>
  <div class="repo-layout">
    <div class="stack">
      <section class="card">
        <div class="repo-header">
          <span class="branch-pill"><GitBranch />{{ project.defaultBranch }}</span>
          <div class="repo-crumb">
            <button @click="enterRoot">{{ project.code }}</button>
            <template v-for="crumb in crumbs" :key="crumb.path">
              <ChevronRight :size="13" />
              <button @click="loadTree(crumb.path)">{{ crumb.name }}</button>
            </template>
          </div>
          <span style="flex: 1" />
          <span class="commit-sha">{{ tree?.commit?.slice(0, 8) }}</span>
        </div>
        <div v-if="loading" class="loading-box"><span class="spinner" /><span>读取 Git tree…</span></div>
        <div v-else-if="!tree?.items?.length" class="empty-state" style="padding: 36px">
          <div class="empty-icon"><Folder /></div><h3>目录为空</h3><p>在“文件”页上传文件后，文件路径会出现在 Git tree 中。</p>
        </div>
        <div v-else>
          <div v-for="item in tree.items" :key="item.path" class="repo-tree-item" :class="item.type" @click="openItem(item)">
            <Folder v-if="item.type === 'directory'" />
            <FileText v-else />
            <span class="name">{{ item.name }}</span>
            <span v-if="item.type === 'file'" class="badge" :style="{ background: fileMeta(item.path.split('.').pop()).bg, color: fileMeta(item.path.split('.').pop()).color }">{{ fileMeta(item.path.split('.').pop()).label }}</span>
            <span v-if="item.type === 'file'" class="meta">{{ formatBytes(item.size) }}</span>
            <ChevronRight v-if="item.type === 'directory'" :size="14" />
          </div>
        </div>
      </section>

      <section v-if="selected" class="card">
        <div class="card-header">
          <div>
            <h2 class="card-title">{{ selected.path || '正在读取…' }}</h2>
            <div class="card-sub" v-if="!selected.loading">{{ selected.binary ? '二进制文件' : '文件内容预览' }} · {{ formatBytes(selected.sizeBytes) }} · blob {{ selected.blobId?.slice(0, 8) }}</div>
          </div>
          <button v-if="!selected.loading" class="btn btn-sm" @click="downloadSelected"><Download :size="14" />下载原文件</button>
        </div>
        <div class="card-body">
          <div v-if="selected.loading" class="loading-box"><span class="spinner" /></div>
          <div v-else-if="selected.binary" class="empty-state" style="padding: 28px">
            <div class="empty-icon"><FileText /></div>
            <h3>这是一个二进制文件</h3>
            <p>仓库浏览器不直接展示二进制内容，可下载后使用本地应用打开。</p>
            <button class="btn btn-primary" @click="downloadSelected"><Download :size="14" />下载 {{ selected.path.split('/').pop() }}</button>
          </div>
          <FilePreview v-else :preview="selected.preview" />
        </div>
      </section>
    </div>

    <aside class="stack">
      <section class="card card-pad">
        <div style="display: flex; align-items: flex-start; gap: 10px; justify-content: space-between">
          <h3 style="margin: 0 0 5px; font-size: 17px">{{ project.name }}</h3>
          <button class="btn btn-sm btn-primary" :disabled="!cloneInfo" @click="cloneOpen = true"><Copy :size="13" />克隆</button>
        </div>
        <p style="color: var(--muted); font-size: 12.5px; margin: 0 0 16px">{{ project.description || '暂无项目说明' }}</p>
        <dl class="info-list">
          <div class="info-row" style="grid-template-columns: 92px 1fr"><dt>默认分支</dt><dd><GitBranch :size="13" style="vertical-align: -2px; color: var(--green)" /> {{ project.defaultBranch }}</dd></div>
          <div class="info-row" style="grid-template-columns: 92px 1fr"><dt>仓库标识</dt><dd class="mono">{{ project.repoKey }}.git</dd></div>
          <div class="info-row" style="grid-template-columns: 92px 1fr"><dt>仓库占用</dt><dd>{{ formatBytes(project.repoSize) }}</dd></div>
          <div class="info-row" style="grid-template-columns: 92px 1fr"><dt>最新提交</dt><dd><Clock3 :size="12" style="vertical-align: -2px" /> {{ formatDate(project.lastCommitDate) }}</dd></div>
        </dl>
        <button class="btn btn-sm" style="width: 100%; margin-top: 12px" @click="router.push(`/projects/${project.id}/commits`)"><GitCommitHorizontal :size="14" />查看完整提交历史</button>
      </section>

      <BaseModal v-if="cloneOpen && cloneInfo" title="克隆项目 Git 仓库" @close="cloneOpen = false">
        <div class="field">
          <label>仓库地址</label>
          <div class="share-link" style="margin-top: 0">
            <code>{{ cloneInfo.url }}</code>
            <button class="icon-btn" title="复制地址" @click="copy(cloneInfo.url)"><Copy /></button>
          </div>
        </div>
        <div class="field" style="margin-top: 14px">
          <label>克隆命令</label>
          <div class="code-block">git clone http://{{ cloneInfo.loginName }}:&lt;个人访问令牌&gt;@{{ cloneInfo.url.replace(/^https?:\/\//, '') }}</div>
        </div>
        <template #footer>
          <button class="btn btn-primary" @click="router.push('/settings/tokens'); cloneOpen = false">生成访问令牌</button>
          <button class="btn" @click="cloneOpen = false">关闭</button>
        </template>
      </BaseModal>
    </aside>
  </div>
</template>
