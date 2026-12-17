<script setup>
import { ref, watch, onMounted, nextTick } from 'vue'
import { useRouter } from 'vue-router'
import { Search, X } from 'lucide-vue-next'
import { api, query } from '../api'
import { fileMeta, formatBytes, formatDate } from '../utils'

const emit = defineEmits(['close'])
const router = useRouter()
const input = ref(null)
const keyword = ref('')
const results = ref([])
const loading = ref(false)
let timer = null

async function runSearch() {
  const q = keyword.value.trim()
  if (!q) {
    results.value = []
    return
  }
  loading.value = true
  try {
    const data = await api(`/search${query({ q, size: 20 })}`)
    results.value = data.items || []
  } catch (_) {
    results.value = []
  } finally {
    loading.value = false
  }
}

watch(keyword, () => {
  clearTimeout(timer)
  timer = setTimeout(runSearch, 240)
})

function open(item) {
  emit('close')
  router.push({ path: `/projects/${item.projectId}/library`, query: { doc: item.id } })
}

function onKey(event) {
  if (event.key === 'Escape') emit('close')
}

onMounted(() => {
  nextTick(() => input.value?.focus())
  window.addEventListener('keydown', onKey, { once: true })
})
</script>

<template>
  <Teleport to="body">
    <div class="modal-mask" @mousedown.self="emit('close')">
      <section class="search-modal">
        <div class="search-modal-head">
          <Search />
          <input ref="input" v-model="keyword" placeholder="搜索文件名称、标签、说明和正文…" />
          <button class="icon-btn" @click="emit('close')"><X /></button>
        </div>
        <div class="search-results">
          <div v-if="loading" class="search-empty"><span class="spinner" /></div>
          <div v-else-if="!keyword.trim()" class="search-empty">
            输入关键词，搜索你有权限访问的全部项目文件
          </div>
          <div v-else-if="!results.length" class="search-empty">
            没有找到匹配的文件，试试更短的关键词
          </div>
          <button v-for="item in results" :key="item.id" class="search-result" style="width: 100%; border: 0; background: transparent; text-align: left" @click="open(item)">
            <span class="file-tile" :style="{ background: fileMeta(item.extension).bg, color: fileMeta(item.extension).color }">
              {{ fileMeta(item.extension).label }}
            </span>
            <span class="main">
              <span class="name" style="display: block">{{ item.name }}</span>
              <span class="path" style="display: block">{{ item.projectName }} / {{ item.path || item.fileName }} · {{ formatBytes(item.sizeBytes) }} · {{ formatDate(item.updateDate) }}</span>
              <span v-if="item.snippet" class="snippet" style="display: block">{{ item.snippet }}</span>
            </span>
          </button>
        </div>
      </section>
    </div>
  </Teleport>
</template>

