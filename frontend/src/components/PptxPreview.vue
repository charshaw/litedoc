<script setup>
import { onBeforeUnmount, ref, watch } from 'vue'
import { PptxViewer, RECOMMENDED_ZIP_LIMITS } from '@aiden0z/pptx-renderer/browser'
import { apiBlob, query } from '../api'

const props = defineProps({
  documentId: { type: String, required: true },
  versionId: { type: String, default: '' },
})
const emit = defineEmits(['ready', 'error'])

const containerRef = ref(null)
const loading = ref(true)
let viewer = null
let controller = null
let loadSequence = 0

function destroyViewer() {
  if (controller) {
    controller.abort()
    controller = null
  }
  if (viewer) {
    viewer.destroy()
    viewer = null
  }
}

async function loadPresentation() {
  const sequence = ++loadSequence
  destroyViewer()
  loading.value = true
  const currentController = new AbortController()
  controller = currentController
  try {
    const blob = await apiBlob(`/documents/${props.documentId}/content${query({ versionId: props.versionId })}`)
    const buffer = await blob.arrayBuffer()
    if (sequence !== loadSequence) return
    const nextViewer = await PptxViewer.open(buffer, containerRef.value, {
      signal: currentController.signal,
      zipLimits: RECOMMENDED_ZIP_LIMITS,
      pdfjs: false,
      listOptions: { windowed: true, initialSlides: 4, batchSize: 4 },
    })
    if (sequence !== loadSequence) {
      nextViewer.destroy()
      return
    }
    viewer = nextViewer
    loading.value = false
    emit('ready')
  } catch (error) {
    if (currentController.signal.aborted || sequence !== loadSequence) return
    emit('error', error)
  }
}

watch(() => [props.documentId, props.versionId], loadPresentation)
loadPresentation()
onBeforeUnmount(() => {
  loadSequence += 1
  destroyViewer()
})
</script>

<template>
  <div class="pptx-preview-root">
    <div v-if="loading" class="loading-box pptx-preview-loading">
      <span class="spinner" />
      <span>正在渲染 PowerPoint 幻灯片…</span>
    </div>
    <div ref="containerRef" class="pptx-preview-host" />
  </div>
</template>
