<script setup>
import { ref, onMounted, computed } from 'vue'
import { useRouter } from 'vue-router'
import {
  FolderKanban, Files, HardDrive, Plus, UploadCloud, ArrowUpRight, FileText
} from 'lucide-vue-next'
import { api } from '../api'
import { session } from '../session'
import { fileMeta, formatBytes, formatDate } from '../utils'

const router = useRouter()
const data = ref(null)
const loading = ref(true)

const greeting = computed(() => {
  const hour = new Date().getHours()
  if (hour < 6) return '夜深了'
  if (hour < 12) return '上午好'
  if (hour < 18) return '下午好'
  return '晚上好'
})

const maxTypeCount = computed(() => {
  if (!data.value?.typeDistribution?.length) return 1
  return Math.max(...data.value.typeDistribution.map((x) => Number(x.count || 0)), 1)
})

async function load() {
  loading.value = true
  try {
    data.value = await api('/dashboard')
  } finally {
    loading.value = false
  }
}

function openDoc(doc) {
  router.push({ path: `/projects/${doc.projectId}/library`, query: { doc: doc.id } })
}

onMounted(load)
</script>

<template>
  <div>
    <section class="hero-strip">
      <div class="hero-copy">
        <h1>{{ greeting }}，{{ session.user?.name }}</h1>
        <p>你参与的项目里共有 {{ data?.fileCount || 0 }} 个文件，仓库占用 {{ formatBytes(data?.repoSize) }}。</p>
      </div>
      <div class="hero-actions">
        <button class="btn btn-lime" @click="router.push({ path: '/projects', query: { new: '1' } })"><Plus />新建项目</button>
        <button class="btn" @click="router.push('/projects')"><UploadCloud />进入项目上传</button>
      </div>
    </section>

    <div v-if="loading" class="loading-box"><span class="spinner" /><span>正在整理工作空间…</span></div>
    <template v-else-if="data">
      <div class="stats-grid stats-grid-three">
        <div class="card stat-card">
          <span class="stat-icon" style="background: var(--green-soft); color: var(--green)"><FolderKanban /></span>
          <div><div class="stat-value">{{ data.projectCount }}</div><div class="stat-label">可访问项目</div></div>
        </div>
        <div class="card stat-card">
          <span class="stat-icon" style="background: #eaf0fa; color: var(--blue)"><Files /></span>
          <div><div class="stat-value">{{ data.fileCount }}</div><div class="stat-label">项目文件</div></div>
        </div>
        <div class="card stat-card">
          <span class="stat-icon" style="background: var(--amber-soft); color: var(--amber)"><HardDrive /></span>
          <div><div class="stat-value">{{ formatBytes(data.repoSize) }}</div><div class="stat-label">Git 仓库占用</div></div>
        </div>
      </div>

      <div class="dashboard-grid">
        <div class="stack">
          <section class="card">
            <div class="card-header">
              <div><h2 class="card-title">最近更新文件</h2><div class="card-sub">按项目最近提交时间排序</div></div>
              <button class="btn btn-sm btn-ghost" @click="router.push('/projects')">全部项目 <ArrowUpRight :size="14" /></button>
            </div>
            <div class="card-body" style="padding: 0 8px 8px">
              <div v-if="!data.recentDocuments?.length" class="empty-state">
                <div class="empty-icon"><FileText /></div>
                <h3>还没有文件</h3>
                <p>创建一个项目并上传第一份文件，开始建立团队资料库。</p>
                <button class="btn btn-primary" @click="router.push({ path: '/projects', query: { new: '1' } })"><Plus />创建项目</button>
              </div>
              <div v-else class="table-wrap">
                <table class="data-table">
                  <thead><tr><th>文件</th><th>所属项目</th><th>大小</th><th>更新</th><th>操作人</th></tr></thead>
                  <tbody>
                    <tr v-for="doc in data.recentDocuments" :key="doc.id" style="cursor: pointer" @click="openDoc(doc)">
                      <td>
                        <div class="file-name-cell">
                          <span class="file-tile" :style="{ background: fileMeta(doc.extension).bg, color: fileMeta(doc.extension).color }">{{ fileMeta(doc.extension).label }}</span>
                          <div style="min-width: 0"><div class="name">{{ doc.name }}</div><div class="path">{{ doc.path || doc.fileName }}</div></div>
                        </div>
                      </td>
                      <td><span class="badge">{{ doc.projectName }}</span></td>
                      <td>{{ formatBytes(doc.sizeBytes) }}</td>
                      <td>{{ formatDate(doc.updateDate) }}</td>
                      <td>{{ doc.updaterName || '—' }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </div>
          </section>

          <section class="card">
            <div class="card-header">
              <div><h2 class="card-title">最近 Git 提交</h2><div class="card-sub">所有页面操作都会自动进入对应项目仓库</div></div>
            </div>
            <div class="card-body">
              <div v-if="!data.recentCommits?.length" class="empty-state" style="padding: 24px">暂无提交记录</div>
              <div v-for="commit in data.recentCommits" :key="commit.sha" class="commit-mini">
                <span class="commit-dot" />
                <div style="flex: 1; min-width: 0">
                  <div class="msg">{{ commit.message }}</div>
                  <div class="meta">{{ commit.projectName }} · <span class="mono" style="color: var(--green)">{{ commit.sha?.slice(0, 8) }}</span> · {{ formatDate(commit.date) }}</div>
                </div>
                <button class="btn btn-sm btn-ghost" @click="router.push(`/projects/${commit.projectId}/commits`)">查看</button>
              </div>
            </div>
          </section>
        </div>

        <div class="stack">
          <section class="card">
            <div class="card-header">
              <div><h2 class="card-title">文件类型分布</h2><div class="card-sub">按当前有效文件统计</div></div>
            </div>
            <div class="card-body">
              <div v-if="!data.typeDistribution?.length" class="empty-state" style="padding: 20px">暂无文件</div>
              <div v-for="item in data.typeDistribution" :key="item.extension" class="type-row">
                <span class="file-tile" :style="{ width: '32px', height: '32px', background: fileMeta(item.extension).bg, color: fileMeta(item.extension).color }">{{ fileMeta(item.extension).label }}</span>
                <div>
                  <div class="type-bar"><span :style="{ width: `${Math.max(8, Number(item.count) / maxTypeCount * 100)}%` }" /></div>
                  <div style="font-size: 10.5px; color: var(--muted); margin-top: 4px">{{ formatBytes(item.sizeBytes) }}</div>
                </div>
                <strong style="text-align: right">{{ item.count }}</strong>
              </div>
            </div>
          </section>

          <section class="card">
            <div class="card-header">
              <div><h2 class="card-title">最近项目</h2><div class="card-sub">快速回到项目仓库</div></div>
            </div>
            <div class="card-body" style="display: grid; gap: 8px">
              <button v-for="project in data.recentProjects" :key="project.id" class="folder-item" style="padding: 10px" @click="router.push(`/projects/${project.id}/library`)">
                <span class="brand-mark" style="width: 32px; height: 32px; border-radius: 9px; background: var(--green-soft); color: var(--green); box-shadow: none"><FolderKanban :size="15" /></span>
                <span style="min-width: 0; flex: 1; text-align: left">
                  <span style="display: block; white-space: nowrap; overflow: hidden; text-overflow: ellipsis">{{ project.name }}</span>
                  <span style="display: block; color: var(--muted); font-size: 10.5px; font-weight: 500">{{ project.fileCount }} 个文件 · {{ project.currentRoleName }}</span>
                </span>
                <ArrowUpRight :size="14" />
              </button>
            </div>
          </section>
        </div>
      </div>
    </template>
  </div>
</template>
