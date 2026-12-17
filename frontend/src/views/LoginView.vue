<script setup>
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { FileText, ArrowRight } from 'lucide-vue-next'
import { api } from '../api'
import { session } from '../session'

const route = useRoute()
const router = useRouter()
const loginName = ref('')
const password = ref('')
const loading = ref(false)
const error = ref('')

async function submit() {
  error.value = ''
  if (!loginName.value.trim() || !password.value) {
    error.value = '请输入登录名和密码'
    return
  }
  loading.value = true
  try {
    const data = await api('/auth/login', {
      method: 'POST',
      body: { loginName: loginName.value.trim(), password: password.value },
    })
    session.setUser(data.user)
    router.replace(route.query.redirect || '/dashboard')
  } catch (err) {
    error.value = err.message
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="auth-page">
    <section class="auth-visual">
      <div class="auth-orbit" />
      <div class="brand">
        <span class="brand-mark"><FileText :size="20" /></span>
        <span class="brand-title">LiteDoc</span>
      </div>
      <div class="auth-hero">
        <h1>团队资料，<br /><em>清晰有序。</em></h1>
        <p>集中管理项目资料与历史版本。</p>
      </div>
      <div class="auth-foot">LiteDoc v1.0</div>
    </section>

    <section class="auth-panel">
      <div class="auth-card">
        <h2>登录 LiteDoc</h2>
        <p>进入你的项目文件空间</p>
        <form class="auth-form" @submit.prevent="submit">
          <div class="field">
            <label>登录名</label>
            <input v-model="loginName" class="input" placeholder="请输入登录名" autocomplete="username" />
          </div>
          <div class="field">
            <label>密码</label>
            <input v-model="password" class="input" type="password" placeholder="请输入密码" autocomplete="current-password" />
          </div>
          <div v-if="error" class="notice" style="background: var(--danger-soft); color: var(--danger); border-color: #f1cecb">{{ error }}</div>
          <button class="btn btn-primary" style="height: 45px; width: 100%" :disabled="loading">
            <span v-if="loading" class="spinner" style="width: 17px; height: 17px; border-color: rgba(255,255,255,.3); border-top-color: #fff" />
            {{ loading ? '正在登录…' : '登录系统' }}
            <ArrowRight v-if="!loading" :size="17" />
          </button>
        </form>
      </div>
    </section>
  </div>
</template>
