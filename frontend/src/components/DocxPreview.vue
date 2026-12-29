<script setup>
import { nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { SuperDocEditor } from '@superdoc/vue'
import '@superdoc/vue/style.css'
import { apiBlob, query } from '../api'

const DOCX_MIME = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'
const props = defineProps({
  documentId: { type: String, required: true },
  versionId: { type: String, default: '' },
})
const emit = defineEmits(['ready', 'error'])

const hostRef = ref(null)
const editorRef = ref(null)
const documentBlob = ref(null)
const loading = ref(true)
let loadSequence = 0

async function resetScrollPosition() {
  await nextTick()
  requestAnimationFrame(() => {
    requestAnimationFrame(() => {
      const scroller = hostRef.value?.querySelector('.superdoc__sub-document')
      if (scroller) scroller.scrollTop = 0
    })
  })
}

async function loadDocument() {
  const sequence = ++loadSequence
  loading.value = true
  documentBlob.value = null
  try {
    const blob = await apiBlob(`/documents/${props.documentId}/content${query({ versionId: props.versionId })}`)
    if (sequence !== loadSequence) return
    documentBlob.value = new Blob([await blob.arrayBuffer()], { type: DOCX_MIME })
    loading.value = false
  } catch (error) {
    if (sequence === loadSequence) emit('error', error)
  }
}

function handleReady(event) {
  const instance = event?.superdoc || editorRef.value?.getInstance()
  if (!instance) {
    emit('error', new Error('Word 预览初始化失败'))
    return
  }
  emit('ready')
  resetScrollPosition()
}

function handleError(event) {
  emit('error', event?.error || event || new Error('Word 文档预览失败'))
}

watch(() => [props.documentId, props.versionId], loadDocument)
loadDocument()
onBeforeUnmount(() => {
  loadSequence += 1
})
</script>

<template>
  <div ref="hostRef" class="docx-preview-root">
    <div v-if="loading" class="loading-box docx-preview-loading">
      <span class="spinner" />
      <span>正在加载 Word 高保真预览…</span>
    </div>
    <SuperDocEditor
      v-else-if="documentBlob"
      ref="editorRef"
      :document="documentBlob"
      document-mode="viewing"
      :ui="false"
      :contained="true"
      @ready="handleReady"
      @content-error="handleError"
      @exception="handleError"
    >
      <template #loading>正在解析 DOCX 文档…</template>
      <template #error>无法打开该 DOCX 文档</template>
    </SuperDocEditor>
  </div>
</template>
