<script setup>
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  LayoutDashboard, FolderKanban, Trash2, Users, ShieldCheck, ScrollText,
  KeyRound, LogOut, Search, Menu, FileText, CheckCircle2, AlertCircle, Info, X, UserCog, PanelLeftClose, PanelLeftOpen
} from 'lucide-vue-next'
import { session } from './session'
import { api } from './api'
import { toastState, dismissToast, toast } from './toast'
import { initials, roleLabel } from './utils'
import GlobalSearch from './components/GlobalSearch.vue'
import BaseModal from './components/BaseModal.vue'

const route = useRoute()
const router = useRouter()
const searchOpen = ref(false)
const sidebarOpen = ref(false)
const sidebarCollapsed = ref(readSidebarCollapsed())
const profileOpen = ref(false)
const profile = ref({ name: '', email: '', phone: '', oldPassword: '', newPassword: '' })
const saving = ref(false)

const isPublic = computed(() => Boolean(route.meta.public))
const isAdmin = computed(() => session.user?.systemRole === 'ADMIN')
const pageTitle = computed(() => route.meta.title || '文件管理')

function readSidebarCollapsed() {
  try {
    return window.localStorage.getItem('litedoc.sidebar.collapsed') === '1'
  } catch (_) {
    return false
  }
}

function toggleSidebarCollapsed() {
  sidebarCollapsed.value = !sidebarCollapsed.value
  sidebarOpen.value = false
  try {
    window.localStorage.setItem('litedoc.sidebar.collapsed', sidebarCollapsed.value ? '1' : '0')
  } catch (_) {}
}

function openProfile() {
  profile.value = {
    name: session.user?.name || '',
    email: session.user?.email || '',
    phone: session.user?.phone || '',
    oldPassword: '',
    newPassword: '',
  }
  profileOpen.value = true
}

async function saveProfile() {
  saving.value = true
  try {
    const updated = await api('/auth/profile', {
      method: 'PUT',
      body: { name: profile.value.name, email: profile.value.email, phone: profile.value.phone },
    })
    session.setUser(updated)
    if (profile.value.oldPassword || profile.value.newPassword) {
      await api('/auth/password', {
        method: 'PUT',
        body: { oldPassword: profile.value.oldPassword, newPassword: profile.value.newPassword },
      })
    }
    profileOpen.value = false
    toast.success('个人资料已保存')
  } catch (error) {
    toast.error(error.message)
  } finally {
    saving.value = false
  }
}

async function logout() {
  try { await api('/auth/logout', { method: 'POST' }) } catch (_) {}
  session.clear()
  router.replace('/login')
}

function onKey(event) {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k' && !isPublic.value) {
    event.preventDefault()
    searchOpen.value = true
  }
}

function onUnauthorized() {
  if (!isPublic.value) {
    session.clear()
    router.replace('/login')
  }
}

onMounted(() => {
  session.ensure()
  window.addEventListener('keydown', onKey)
  window.addEventListener('litedoc:unauthorized', onUnauthorized)
})
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey)
  window.removeEventListener('litedoc:unauthorized', onUnauthorized)
})
</script>

<template>
  <RouterView v-if="isPublic" />

  <div v-else class="app-shell" :class="{ 'sidebar-collapsed': sidebarCollapsed }">
    <div v-if="sidebarOpen" class="sidebar-backdrop" @click="sidebarOpen = false" />
    <aside class="sidebar" :class="{ open: sidebarOpen, collapsed: sidebarCollapsed }">
      <RouterLink class="brand" to="/dashboard" @click="sidebarOpen = false">
        <span class="brand-mark"><FileText :size="20" /></span>
        <span class="brand-title">LiteDoc</span>
      </RouterLink>

      <div class="nav-section-label">工作空间</div>
      <nav class="nav-list">
        <RouterLink class="nav-item" to="/dashboard" title="工作台" @click="sidebarOpen = false"><LayoutDashboard /><span class="nav-label">工作台</span></RouterLink>
        <RouterLink class="nav-item" to="/projects" title="项目仓库" @click="sidebarOpen = false"><FolderKanban /><span class="nav-label">项目仓库</span></RouterLink>
        <RouterLink class="nav-item" to="/trash" title="回收站" @click="sidebarOpen = false"><Trash2 /><span class="nav-label">回收站</span></RouterLink>
      </nav>

      <template v-if="isAdmin">
        <div class="nav-section-label">个人与开发</div>
        <nav class="nav-list">
          <RouterLink class="nav-item" to="/settings/tokens" title="Git 访问令牌" @click="sidebarOpen = false"><KeyRound /><span class="nav-label">Git 访问令牌</span></RouterLink>
        </nav>
      </template>

      <template v-if="isAdmin">
        <div class="nav-section-label">系统管理</div>
        <nav class="nav-list">
          <RouterLink class="nav-item" to="/admin/users" title="用户管理" @click="sidebarOpen = false"><Users /><span class="nav-label">用户管理</span></RouterLink>
          <RouterLink class="nav-item" to="/admin/roles" title="角色权限" @click="sidebarOpen = false"><ShieldCheck /><span class="nav-label">角色权限</span></RouterLink>
          <RouterLink class="nav-item" to="/admin/audits" title="操作日志" @click="sidebarOpen = false"><ScrollText /><span class="nav-label">操作日志</span></RouterLink>
        </nav>
      </template>

      <div class="sidebar-spacer" />
      <div v-if="session.user" class="sidebar-user">
        <button class="avatar" :style="{ background: session.user.avatarColor || '#6B7FA3', border: 0 }" title="编辑个人资料" @click="openProfile">
          {{ initials(session.user.name) }}
        </button>
        <button class="meta" style="border: 0; background: transparent; padding: 0; text-align: left" @click="openProfile">
          <div class="name">{{ session.user.name }}</div>
        </button>
        <button title="退出登录" @click="logout"><LogOut :size="16" /></button>
      </div>
    </aside>

    <div class="main-shell">
      <header class="topbar">
        <button class="mobile-menu" aria-label="打开导航" @click="sidebarOpen = true"><Menu :size="21" /></button>
        <button class="sidebar-toggle desktop-sidebar-toggle"
                :title="sidebarCollapsed ? '展开侧边栏' : '收起侧边栏'"
                :aria-label="sidebarCollapsed ? '展开侧边栏' : '收起侧边栏'"
                @click="toggleSidebarCollapsed">
          <PanelLeftOpen v-if="sidebarCollapsed" :size="19" /><PanelLeftClose v-else :size="19" />
        </button>
        <span class="topbar-title">{{ pageTitle }}</span>
        <div class="topbar-spacer" />
        <button class="global-search-btn" @click="searchOpen = true">
          <Search :size="16" />
          <span>搜索项目、文件与正文…</span>
          <kbd>Ctrl K</kbd>
        </button>
      </header>
      <main class="page-content">
        <RouterView v-slot="{ Component }">
          <Transition name="page" mode="out-in">
            <component :is="Component" :key="route.fullPath.split('?')[0]" />
          </Transition>
        </RouterView>
      </main>
    </div>
  </div>

  <GlobalSearch v-if="searchOpen" @close="searchOpen = false" />

  <BaseModal v-if="profileOpen" title="个人资料与密码" @close="profileOpen = false">
    <div class="form-grid">
      <div class="field">
        <label>登录名</label>
        <input class="input" :value="session.user?.loginName" disabled />
      </div>
      <div class="field">
        <label>姓名</label>
        <input v-model="profile.name" class="input" />
      </div>
      <div class="field">
        <label>邮箱</label>
        <input v-model="profile.email" class="input" type="email" />
      </div>
      <div class="field">
        <label>电话</label>
        <input v-model="profile.phone" class="input" />
      </div>
      <div class="full" style="border-top: 1px solid var(--line); padding-top: 14px; margin-top: 2px">
        <div class="field-label" style="margin-bottom: 10px">修改密码（可选）</div>
        <div class="form-grid">
          <div class="field"><label>原密码</label><input v-model="profile.oldPassword" class="input" type="password" autocomplete="current-password" /></div>
          <div class="field"><label>新密码</label><input v-model="profile.newPassword" class="input" type="password" autocomplete="new-password" /></div>
        </div>
      </div>
    </div>
    <template #footer>
      <button class="btn" @click="profileOpen = false">取消</button>
      <button class="btn btn-primary" :disabled="saving" @click="saveProfile">保存资料</button>
    </template>
  </BaseModal>

  <Teleport to="body">
    <div class="toast-stack">
      <div v-for="item in toastState.items" :key="item.id" class="toast-item" :class="item.type">
        <CheckCircle2 v-if="item.type === 'success'" />
        <AlertCircle v-else-if="item.type === 'error'" />
        <Info v-else />
        <span>{{ item.message }}</span>
        <button @click="dismissToast(item.id)"><X :size="14" /></button>
      </div>
    </div>
  </Teleport>
</template>
