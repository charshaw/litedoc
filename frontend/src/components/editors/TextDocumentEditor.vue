<script setup>
import { computed, defineAsyncComponent, onMounted, ref, watch } from 'vue'
import { Braces, FileText } from 'lucide-vue-next'
import { apiBlob } from '../../api'

const MarkdownEditorPane = defineAsyncComponent(() => import('./MarkdownEditorPane.vue'))
const CodeEditorPane = defineAsyncComponent(() => import('./CodeEditorPane.vue'))

const MAX_TEXT_EDIT_BYTES = 5 * 1024 * 1024
const props = defineProps({
  documentId: { type: String, required: true },
  fileName: { type: String, default: '' },
  extension: { type: String, default: '' },
  kind: { type: String, default: 'text' },
})
const emit = defineEmits(['ready', 'dirty-change', 'save-request', 'error'])

const content = ref('')
const original = ref('')
const loading = ref(true)
const ready = ref(false)
const error = ref('')
let loadSequence = 0

const ext = computed(() => String(props.extension || '').toLowerCase())
const isMarkdown = computed(() => props.kind === 'markdown')
const isJson = computed(() => ext.value === 'json')
const lineCount = computed(() => content.value ? content.value.split(/\r\n|\r|\n/).length : 1)
const languageLabel = computed(() => isJson.value ? 'JSON' : '纯文本')

function decodeText(buffer) {
  try {
    return new TextDecoder('utf-8', { fatal: true }).decode(buffer).replace(/^\uFEFF/, '')
  } catch (_) {
    try {
      return new TextDecoder('gb18030').decode(buffer).replace(/^\uFEFF/, '')
    } catch (_) {
      return new TextDecoder('utf-8').decode(buffer).replace(/^\uFEFF/, '')
    }
  }
}

async function loadDocument() {
  const sequence = ++loadSequence
  ready.value = false
  loading.value = true
  error.value = ''
  try {
    const blob = await apiBlob(`/documents/${props.documentId}/content`)
    if (blob.size > MAX_TEXT_EDIT_BYTES) {
      throw new Error('该文本文件超过 5MB，为避免浏览器卡顿，请下载后使用本地编辑器修改')
    }
    const text = decodeText(await blob.arrayBuffer())
    if (sequence !== loadSequence) return
    content.value = text
    original.value = text
    loading.value = false
    ready.value = true
    emit('dirty-change', false)
    emit('ready')
  } catch (loadError) {
    if (sequence !== loadSequence) return
    loading.value = false
    ready.value = false
    error.value = loadError?.message || '读取文档内容失败'
    emit('error', new Error(error.value))
  }
}

async function exportDocument() {
  if (!ready.value) throw new Error('文本编辑器尚未就绪')
  const mime = isMarkdown.value ? 'text/markdown' : (isJson.value ? 'application/json' : 'text/plain')
  return {
    blob: new Blob([content.value], { type: `${mime};charset=utf-8` }),
    marker: content.value,
  }
}

async function markSaved(marker) {
  original.value = marker
  const dirty = content.value !== original.value
  emit('dirty-change', dirty)
  return dirty
}

watch(content, () => {
  if (loading.value) return
  emit('dirty-change', content.value !== original.value)
})

watch(() => props.documentId, loadDocument)
onMounted(loadDocument)
defineExpose({ exportDocument, markSaved })
</script>

<template>
  <div class="text-doc-editor">
    <div v-if="loading" class="loading-box editor-loading">
      <span class="spinner" />
      <span>正在读取原始文件内容…</span>
    </div>
    <div v-else-if="error" class="empty-state editor-error">
      <h3>文档加载失败</h3>
      <p>{{ error }}</p>
      <button class="btn btn-sm" @click="loadDocument">重新加载</button>
    </div>
    <template v-else>
      <template v-if="isMarkdown">
        <component
          :is="MarkdownEditorPane"
          v-model="content"
          @save-request="emit('save-request')"
        />
      </template>
      <template v-else>
        <div class="code-editor-meta">
          <span class="code-language">
            <Braces v-if="isJson" :size="13" />
            <FileText v-else :size="13" />
            {{ languageLabel }}
          </span>
          <span class="code-stats">{{ lineCount }} 行 · {{ content.length }} 字符 · UTF-8</span>
        </div>
        <component
          :is="CodeEditorPane"
          v-model="content"
          :is-json="isJson"
        />
      </template>
    </template>
  </div>
</template>
