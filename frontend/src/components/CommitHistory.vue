<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { GitCommitHorizontal, ArrowLeft, GitBranch, FileText, Folder, ExternalLink } from 'lucide-vue-next'
import { api, query } from '../api'
import { toast } from '../toast'
import { fileMeta, formatBytes, formatDate, initials } from '../utils'

const props = defineProps({ project: { type: Object, required: true } })
const route = useRoute()
const router = useRouter()
const commits = ref([])
const detail = ref(null)
const loading = ref(true)
const sha = computed(() => route.params.sha ? String(route.params.sha) : '')

async function load() {
  loading.value = true
  try {
    if (sha.value) {
      detail.value = await api(`/projects/${props.project.id}/repo/commits/${sha.value}`)
    } else {
      commits.value = await api(`/projects/${props.project.id}/repo/commits${query({ branch: props.project.defaultBranch, limit: 80 })}`)
    }
  } catch (error) {
    toast.error(error.message)
  } finally {
    loading.value = false
  }
}

function openCommit(commit) {
  router.push(`/projects/${props.project.id}/commits/${commit.sha || commit}`)
}

onMounted(load)
</script>

<template>
  <div>
    <div v-if="loading" class="loading-box"><span class="spinner" /><span>读取 Git 提交历史…</span></div>
    <template v-else-if="sha && detail">
      <button class="btn btn-sm btn-ghost" style="margin: 0 0 12px -6px" @click="router.push(`/projects/${project.id}/commits`)"><ArrowLeft :size="14" />返回提交历史</button>
      <section class="card" style="margin-bottom: 16px">
        <div class="card-header">
          <div style="display: flex; align-items: center; gap: 13px">
            <span class="commit-avatar">{{ initials(detail.authorName) }}</span>
            <div>
              <h2 class="card-title">{{ detail.message?.split('\n')[0] }}</h2>
              <div class="card-sub">{{ detail.authorName }} · {{ formatDate(detail.date) }} · <span class="mono" style="color: var(--green)">{{ detail.sha }}</span></div>
            </div>
          </div>
          <span class="badge badge-green"><GitBranch :size="12" />{{ project.defaultBranch }}</span>
        </div>
        <div class="card-body">
          <pre v-if="detail.message" style="margin: 0; white-space: pre-wrap; color: var(--ink-2); font-family: inherit">{{ detail.message }}</pre>
        </div>
      </section>
      <section class="card">
        <div class="card-header">
          <div><h2 class="card-title">提交快照文件</h2><div class="card-sub">此提交中项目仓库包含 {{ detail.files?.length || 0 }} 个文件</div></div>
        </div>
        <div v-for="file in detail.files" :key="file.path" class="commit-files">
          <FileText />
          <span style="flex: 1; min-width: 0; font-weight: 600">{{ file.path }}</span>
          <span class="badge">{{ fileMeta(file.path.split('.').pop()).label }}</span>
          <span style="color: var(--muted); font-size: 11px">{{ formatBytes(file.size) }}</span>
          <span class="mono" style="color: var(--muted)">{{ file.blobId?.slice(0, 8) }}</span>
        </div>
        <div v-if="!detail.files?.length" class="empty-state" style="padding: 34px">此提交的文件树为空</div>
      </section>
    </template>
    <template v-else>
      <section class="card">
        <div class="card-header">
          <div>
            <h2 class="card-title">提交历史</h2>
            <div class="card-sub">分支 {{ project.defaultBranch }} · 共显示最近 {{ commits.length }} 个提交</div>
          </div>
          <button class="btn btn-sm" @click="router.push(`/projects/${project.id}/repo`)"><ExternalLink :size="14" />浏览仓库</button>
        </div>
        <div v-if="!commits.length" class="empty-state">
          <div class="empty-icon"><GitCommitHorizontal /></div><h3>暂无提交</h3><p>上传文件后会在这里出现 Git 提交记录。</p>
        </div>
        <div v-for="commit in commits" :key="commit.sha" class="commit-row" style="cursor: pointer" @click="openCommit(commit)">
          <span class="commit-avatar">{{ initials(commit.authorName) }}</span>
          <div class="commit-body">
            <div class="commit-msg">{{ commit.message }}</div>
            <div class="commit-meta">{{ commit.authorName }} · {{ formatDate(commit.date) }}{{ commit.parentCount === 0 ? ' · 初始提交' : '' }}</div>
          </div>
          <span class="commit-sha">{{ commit.shortSha }}</span>
        </div>
      </section>
    </template>
  </div>
</template>
