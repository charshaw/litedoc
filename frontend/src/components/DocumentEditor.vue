<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref } from 'vue'
import { Save, CheckCircle2, AlertCircle, LoaderCircle, FilePenLine } from 'lucide-vue-next'
import { api } from '../api'
import { editorKind, editorTypeLabel } from '../utils'
import { toast } from '../toast'

const props = defineProps({
  documentId: { type: String, required: true },
  doc: { type: Object, required: true },
  fullscreen: { type: Boolean, default: false },
})
const emit = defineEmits(['saved', 'dirty-change'])

const WordDocumentEditor = defineAsyncComponent(() => import('./editors/WordDocumentEditor.vue'))
const SpreadsheetEditor = defineAsyncComponent(() => import('./editors/SpreadsheetEditor.vue'))
const TextDocumentEditor = defineAsyncComponent(() => import('./editors/TextDocumentEditor.vue'))

const editorRef = ref(null)
const note = ref('')
const ready = ref(false)
const saving = ref(false)
const dirty = ref(false)
const error = ref('')

const kind = computed(() => editorKind(props.doc.extension))
const editorComponent = computed(() => {
  if (kind.value === 'word') return WordDocumentEditor
  if (kind.value === 'spreadsheet') return SpreadsheetEditor
  return kind.value ? TextDocumentEditor : null
})
const typeLabel = computed(() => editorTypeLabel(props.doc.extension))
const nextVersion = computed(() => Number(props.doc.currentVersionNo || 0) + 1)
const statusText = computed(() => {
  if (saving.value) return '正在保存并生成 Git 提交…'
  if (!ready.value) return '正在加载编辑内容…'
  if (dirty.value) return '有未保存的修改'
  return '编辑内容已就绪'
})

function setDirty(value) {
  dirty.value = Boolean(value)
  emit('dirty-change', dirty.value)
}

function onReady() {
  error.value = ''
  ready.value = true
}

function onEditorError(value) {
  ready.value = false
  error.value = value?.message || String(value || '编辑器加载失败')
}

async function save() {
  if (props.fullscreen || !ready.value || saving.value || !editorRef.value?.exportDocument) return
  saving.value = true
  error.value = ''
  try {
    const exported = await editorRef.value.exportDocument()
    if (!exported || !(exported.blob instanceof Blob)) {
      throw new Error('编辑器没有返回可保存的文件内容')
    }
    const form = new FormData()
    form.append('file', exported.blob, props.doc.fileName)
    form.append('note', note.value.trim())
    const updated = await api(`/documents/${props.documentId}/versions`, { method: 'POST', body: form })
    if (editorRef.value.markSaved) {
      const stillDirty = await editorRef.value.markSaved(exported.marker)
      setDirty(Boolean(stillDirty))
    } else {
      setDirty(false)
    }
    note.value = ''
    const shortSha = updated.gitCommitShort || String(updated.gitCommit || '').slice(0, 8)
    toast.success(`已保存为 v${updated.currentVersionNo}，并生成 Git 提交${shortSha ? ` ${shortSha}` : ''}`)
    emit('saved', updated)
  } catch (saveError) {
    error.value = saveError?.message || '保存失败，请重试'
    toast.error(error.value)
  } finally {
    saving.value = false
  }
}

function handleKeydown(event) {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
    event.preventDefault()
    if (!props.fullscreen && ready.value && !saving.value) save()
  }
}

function handleBeforeUnload(event) {
  if (!dirty.value) return
  event.preventDefault()
  event.returnValue = ''
}

onMounted(() => {
  window.addEventListener('keydown', handleKeydown, true)
  window.addEventListener('beforeunload', handleBeforeUnload)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleKeydown, true)
  window.removeEventListener('beforeunload', handleBeforeUnload)
})
</script>

<template>
  <div class="doc-editor">
    <div class="doc-editor-bar">
      <div class="doc-editor-state">
        <span class="doc-editor-kind"><FilePenLine :size="14" />{{ typeLabel }}</span>
        <span class="doc-editor-status" :class="{ dirty, error: Boolean(error) && !saving }">
          <LoaderCircle v-if="!ready && !error" :size="13" class="spin" />
          <AlertCircle v-else-if="error && !saving" :size="13" />
          <CheckCircle2 v-else-if="ready && !dirty" :size="13" />
          <span v-else class="status-dot" />
          {{ saving ? statusText : (error || statusText) }}
        </span>
      </div>
      <div class="doc-editor-actions">
        <input
          v-model="note"
          class="input doc-editor-note"
          maxlength="240"
          placeholder="提交说明（可选）"
          @keydown.enter="save"
        />
        <button class="btn btn-primary btn-sm" :disabled="!ready || saving" @click="save">
          <Save :size="14" />
          {{ saving ? '提交中…' : `保存并提交 v${nextVersion}` }}
        </button>
      </div>
    </div>
    <div class="doc-editor-surface">
      <component
        :is="editorComponent"
        v-if="editorComponent"
        ref="editorRef"
        :document-id="documentId"
        :file-name="doc.fileName"
        :extension="doc.extension"
        :kind="kind"
        @ready="onReady"
        @dirty-change="setDirty"
        @save-request="save"
        @error="onEditorError"
      />
      <div v-else class="empty-state">
        <div class="empty-icon"><FilePenLine /></div>
        <h3>该格式暂不支持编辑</h3>
        <p>可以在版本页上传新文件，或下载到本地编辑后再上传。</p>
      </div>
    </div>
  </div>
</template>
