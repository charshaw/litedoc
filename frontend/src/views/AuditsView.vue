<script setup>
import { ref, onMounted } from 'vue'
import { Search, ScrollText, RefreshCw } from 'lucide-vue-next'
import { api, query } from '../api'
import { toast } from '../toast'
import { ACTION_LABELS, formatDate, initials } from '../utils'

const items = ref([])
const total = ref(0)
const totalPages = ref(0)
const page = ref(1)
const loading = ref(true)
const keyword = ref('')
const action = ref('')
let timer = null

async function load() {
  loading.value = true
  try {
    const data = await api(`/admin/audits${query({ keyword: keyword.value, action: action.value, page: page.value, size: 30 })}`)
    items.value = data.items || []
    total.value = data.total || 0
    totalPages.value = data.totalPages || 0
  } catch (error) { toast.error(error.message) } finally { loading.value = false }
}

function searchLater() { clearTimeout(timer); timer = setTimeout(() => { page.value = 1; load() }, 250) }

function goPage(next) { page.value = next; load() }

onMounted(load)
</script>

<template>
  <div>
    <div class="page-head">
      <div><h1 class="page-title">操作日志</h1></div>
      <button class="btn" @click="load"><RefreshCw :size="15" />刷新</button>
    </div>
    <div class="filter-row">
      <div class="search-box"><Search /><input v-model="keyword" class="input" placeholder="搜索操作人、项目或操作说明…" @input="searchLater" /></div>
      <select v-model="action" class="select" @change="page = 1; load()">
        <option value="">全部操作类型</option>
        <option v-for="(label, code) in ACTION_LABELS" :key="code" :value="code">{{ label }}</option>
      </select>
      <span class="badge">{{ total }} 条记录</span>
    </div>
    <section class="card">
      <div v-if="loading" class="loading-box"><span class="spinner" /></div>
      <div v-else-if="!items.length" class="empty-state">
        <div class="empty-icon"><ScrollText /></div><h3>没有匹配的操作记录</h3><p>调整筛选条件后再试。</p>
      </div>
      <template v-else>
        <div class="table-wrap">
          <table class="data-table">
            <thead><tr><th>操作人</th><th>操作</th><th>项目</th><th>操作说明</th><th>来源 IP</th><th>时间</th></tr></thead>
            <tbody>
              <tr v-for="item in items" :key="item.id">
                <td><div class="file-name-cell"><span class="commit-avatar">{{ initials(item.loginName) }}</span><div class="cell-main">{{ item.loginName || 'anonymous' }}</div></div></td>
                <td><span class="badge badge-green">{{ ACTION_LABELS[item.action] || item.action }}</span></td>
                <td>{{ item.projectName || '—' }}</td>
                <td style="max-width: 360px">{{ item.detail || '—' }}</td>
                <td class="mono">{{ item.ipAddress || '—' }}</td>
                <td>{{ formatDate(item.createDate) }}</td>
              </tr>
            </tbody>
          </table>
        </div>
        <div v-if="total > 30" class="pager">
          <span>第 {{ page }} / {{ totalPages }} 页 · 共 {{ total }} 条</span>
          <div class="pager-actions">
            <button class="btn btn-sm" :disabled="page <= 1" @click="goPage(page - 1)">上一页</button>
            <button class="btn btn-sm" :disabled="page >= totalPages" @click="goPage(page + 1)">下一页</button>
          </div>
        </div>
      </template>
    </section>
  </div>
</template>
