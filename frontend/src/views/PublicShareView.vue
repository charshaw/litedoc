<script setup>
import { ref, computed, onMounted } from 'vue'
import { useRoute } from 'vue-router'
import { FileText, LockKeyhole, Download, AlertTriangle, Clock3, Eye, ShieldCheck } from 'lucide-vue-next'
import { api } from '../api'
import { fileMeta, formatBytes, formatDate } from '../utils'
import FilePreview from '../components/FilePreview.vue'

const route = useRoute()
const token = computed(() => String(route.params.token))
const info = ref(null)
const access = ref('')
const preview = ref(null)
const password = ref('')
const loading = ref(true)
const unlocking = ref(false)
const error = ref('')
const passwordError = ref('')

async function load() {
  loading.value = true
  error.value = ''
  try {
    info.value = await api(`/public/shares/${token.value}`)
    if (!info.value.needPassword) {
      await unlock()
    }
  } catch (err) {
    error.value = err.message
  } finally {
    loading.value = false
  }
}

async function unlock() {
  passwordError.value = ''
  unlocking.value = true
  try {
    const data = await api(`/public/shares/${token.value}/unlock`, {
      method: 'POST', body: { password: password.value },
    })
    access.value = data.accessToken
    info.value = data.share
    preview.value = data.preview
  } catch (err) {
    passwordError.value = err.message
  } finally {
    unlocking.value = false
  }
}

const downloadUrl = computed(() => access.value
  ? `/sd/api/public/shares/${token.value}/content?access=${encodeURIComponent(access.value)}&download=true`
  : '')

function download() {
  const link = document.createElement('a')
  link.href = downloadUrl.value
  document.body.appendChild(link)
  link.click()
  link.remove()
}

onMounted(load)
</script>

<template>
  <div class="public-shell">
    <header class="public-top">
      <div class="brand">
        <span class="brand-mark"><FileText :size="19" /></span>
        <span class="brand-title">LiteDoc</span>
      </div>
      <span class="badge badge-green"><ShieldCheck :size="12" />只读分享</span>
    </header>
    <main class="public-main">
      <div v-if="loading" class="card loading-box" style="padding: 80px"><span class="spinner" /><span>正在验证分享链接…</span></div>
      <div v-else-if="error" class="card public-gate">
        <div class="lock-icon" style="background: var(--danger-soft); color: var(--danger)"><AlertTriangle /></div>
        <h1 style="margin: 0 0 8px; font-size: 21px">分享链接不可用</h1>
        <p style="margin: 0; color: var(--muted)">{{ error }}</p>
      </div>
      <section v-else-if="info" class="card public-card">
        <div class="public-head">
          <span class="file-tile" style="width: 48px; height: 48px; font-size: 11px" :style="{ background: fileMeta(info.extension).bg, color: fileMeta(info.extension).color }">{{ fileMeta(info.extension).label }}</span>
          <div style="flex: 1; min-width: 0">
            <h1>{{ info.fileName }}</h1>
            <p>{{ info.projectName }} · {{ formatBytes(info.sizeBytes) }} · 更新于 {{ formatDate(info.updateDate) }}</p>
          </div>
          <button v-if="preview && info.allowDownload" class="btn btn-primary" @click="download"><Download :size="15" />下载文件</button>
        </div>

        <div v-if="!preview" class="public-gate">
          <div class="lock-icon"><LockKeyhole :size="25" /></div>
          <h2 style="margin: 0 0 7px; font-size: 19px">此分享受密码保护</h2>
          <p style="margin: 0; color: var(--muted)">请输入分享者提供的访问密码</p>
          <form @submit.prevent="unlock">
            <input v-model="password" class="input" type="password" placeholder="访问密码" autofocus />
            <button class="btn btn-primary" :disabled="unlocking">{{ unlocking ? '验证中…' : '验证并查看' }}</button>
          </form>
          <div v-if="passwordError" class="notice" style="max-width: 320px; margin: 12px auto 0; background: var(--danger-soft); color: var(--danger); border-color: #f1cecb">{{ passwordError }}</div>
        </div>

        <div v-else class="public-body">
          <FilePreview :preview="preview" />
          <div v-if="!info.allowDownload" class="notice" style="margin-top: 16px">分享者关闭了文件下载，当前仅支持在线预览。</div>
        </div>
      </section>

      <div class="public-footer">
        <span v-if="info"><Eye :size="12" style="vertical-align: -1px" /> {{ info.visitCount }} 次访问</span>
        <span v-if="info?.expireDate"> · <Clock3 :size="12" style="vertical-align: -1px" /> 有效期至 {{ formatDate(info.expireDate, false) }}</span>
        <div style="margin-top: 7px">LiteDoc</div>
      </div>
    </main>
  </div>
</template>
