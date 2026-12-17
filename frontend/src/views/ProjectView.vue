<script setup>
import { ref, computed, onMounted, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  FolderKanban, Files, GitBranch, Users, ChevronLeft, GitCommitHorizontal
} from 'lucide-vue-next'
import { api } from '../api'
import { toast } from '../toast'
import ProjectFiles from '../components/ProjectFiles.vue'
import RepoBrowser from '../components/RepoBrowser.vue'
import ProjectMembers from '../components/ProjectMembers.vue'
import CommitHistory from '../components/CommitHistory.vue'

const route = useRoute()
const router = useRouter()
const project = ref(null)
const loading = ref(true)

const projectId = computed(() => String(route.params.id))
const activeTab = computed(() => route.path.includes('/commits') ? 'commits' : (route.params.tab || 'library'))

async function loadProject() {
  loading.value = true
  try {
    project.value = await api(`/projects/${projectId.value}`)
  } catch (error) {
    toast.error(error.message)
    router.replace('/projects')
  } finally {
    loading.value = false
  }
}

async function refreshProject() {
  try {
    project.value = await api(`/projects/${projectId.value}`)
  } catch (_) {}
}

function goTab(tab) {
  router.push(`/projects/${projectId.value}/${tab}`)
}

watch(projectId, loadProject)
onMounted(loadProject)
</script>

<template>
  <div class="project-view">
    <div v-if="loading" class="loading-box"><span class="spinner" /><span>正在打开项目仓库…</span></div>
    <template v-else-if="project">
      <section class="project-toolbar card">
        <div class="project-toolbar-left">
          <button class="icon-btn" title="返回项目列表" @click="router.push('/projects')"><ChevronLeft /></button>
          <span class="project-mini-icon"><FolderKanban :size="17" /></span>
          <div class="project-toolbar-title">
            <h1>{{ project.name }}</h1>
            <span class="badge">{{ project.code }}</span>
            <span class="badge badge-green">{{ project.currentRoleName }}</span>
          </div>
          <span class="project-toolbar-meta">{{ project.memberCount }} 成员 · {{ project.fileCount }} 个文件</span>
        </div>
      </section>

      <div class="tabs-bar">
        <button class="tab-btn" :class="{ active: activeTab === 'library' }" @click="goTab('library')"><Files />文件</button>
        <button class="tab-btn" :class="{ active: activeTab === 'repo' }" @click="goTab('repo')"><GitBranch />Git 仓库</button>
        <button class="tab-btn" :class="{ active: activeTab === 'commits' }" @click="goTab('commits')"><GitCommitHorizontal />提交历史</button>
        <button class="tab-btn" :class="{ active: activeTab === 'members' }" @click="goTab('members')"><Users />成员与角色</button>
      </div>

      <ProjectFiles v-if="activeTab === 'library'" :project="project" @changed="refreshProject" />
      <RepoBrowser v-else-if="activeTab === 'repo'" :project="project" :key="`repo-${projectId}`" />
      <CommitHistory v-else-if="activeTab === 'commits'" :project="project" :key="`commits-${projectId}-${route.params.sha || ''}`" />
      <ProjectMembers v-else-if="activeTab === 'members'" :project="project" @changed="refreshProject" />
    </template>

  </div>
</template>
