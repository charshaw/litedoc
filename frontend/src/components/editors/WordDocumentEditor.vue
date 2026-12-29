<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { SuperDocEditor } from '@superdoc/vue'
import '@superdoc/vue/style.css'
import { apiBlob } from '../../api'
import { session } from '../../session'
import { superdocZhCN } from '../../locales/superdoc-zh-cn'

const DOCX_MIME = 'application/vnd.openxmlformats-officedocument.wordprocessingml.document'
const props = defineProps({
  documentId: { type: String, required: true },
  fileName: { type: String, default: '' },
})
const emit = defineEmits(['ready', 'dirty-change', 'error'])
const superdocTranslations = { 'zh-CN': superdocZhCN }
const wordFontOptions = [
  { value: 'Microsoft YaHei', label: '微软雅黑', previewFamily: '"Microsoft YaHei", "Microsoft YaHei UI", sans-serif' },
  { value: 'SimSun', label: '宋体', previewFamily: 'SimSun, "Songti SC", serif' },
  { value: 'SimHei', label: '黑体', previewFamily: 'SimHei, "Heiti SC", sans-serif' },
  { value: 'KaiTi', label: '楷体', previewFamily: 'KaiTi, "Kaiti SC", serif' },
  { value: 'FangSong', label: '仿宋', previewFamily: 'FangSong, "Fangsong SC", serif' },
  { value: 'Arial', label: 'Arial', previewFamily: 'Arial, sans-serif' },
  { value: 'Calibri', label: 'Calibri', previewFamily: 'Calibri, sans-serif' },
  { value: 'Times New Roman', label: 'Times New Roman', previewFamily: '"Times New Roman", serif' },
  { value: 'Courier New', label: 'Courier New', previewFamily: '"Courier New", monospace' },
  { value: 'Segoe UI', label: 'Segoe UI', previewFamily: '"Segoe UI", sans-serif' },
  { value: 'Georgia', label: 'Georgia', previewFamily: 'Georgia, serif' },
  { value: 'Verdana', label: 'Verdana', previewFamily: 'Verdana, sans-serif' },
]
const superdocConfig = {
  rulerContainer: '.word-ruler-dock',
  ui: {
    toolbar: {
      responsiveTo: 'container',
      overflow: 'menu',
      fontOptions: wordFontOptions,
      items: {
        left: [
          'undo',
          'redo',
          'track-changes-accept-selection',
          'track-changes-reject-selection',
          'copy-format',
          'zoom',
          'font-family',
          'font-size',
        ],
        center: [
          'bold',
          'italic',
          'underline',
          'strikethrough',
          'text-color',
          'highlight-color',
          'link',
          'image',
          'table',
          'table-actions',
          'text-align',
          'bullet-list',
          'numbered-list',
          'indent-decrease',
          'indent-increase',
          'line-height',
          'linked-style',
          'ruler',
          'measurement-unit',
          'comments-layout',
          'clear-formatting',
        ],
        right: ['search', 'document-mode'],
      },
    },
  },
}

const hostRef = ref(null)
const editorRef = ref(null)
const rulerDockRef = ref(null)
const documentBlob = ref(null)
const loading = ref(true)
const ready = ref(false)
const error = ref('')
const rulerDockStyle = ref({})
let stopObserving = null
let loadSequence = 0
let rulerResetTimers = []
let rulerResizeObserver = null

const user = computed(() => ({
  name: session.user?.name || 'LiteDoc 用户',
  email: session.user?.email || 'user@litedoc.local',
}))

function stopDirtyObserver() {
  if (stopObserving) {
    stopObserving()
    stopObserving = null
  }
}

function reportError(value, fallback = '无法打开该 Word 文档，请确认文件是有效的 .docx') {
  ready.value = false
  loading.value = false
  error.value = value?.message || fallback
  emit('error', new Error(error.value))
}

async function loadDocument() {
  const sequence = ++loadSequence
  stopDirtyObserver()
  ready.value = false
  loading.value = true
  error.value = ''
  documentBlob.value = null
  try {
    const blob = await apiBlob(`/documents/${props.documentId}/content`)
    if (sequence !== loadSequence) return
    documentBlob.value = new Blob([await blob.arrayBuffer()], { type: DOCX_MIME })
    loading.value = false
  } catch (loadError) {
    if (sequence === loadSequence) reportError(loadError, '读取 Word 文档失败')
  }
}

function handleReady(event) {
  const instance = event?.superdoc || editorRef.value?.getInstance()
  if (!instance) {
    reportError(new Error('Word 编辑器初始化未完成'))
    return
  }
  stopDirtyObserver()
  ready.value = true
  loading.value = false
  error.value = ''
  const documentApi = instance.ui?.document
  if (documentApi?.observe) {
    stopObserving = documentApi.observe((snapshot) => {
      emit('dirty-change', Boolean(snapshot?.dirty))
    })
    emit('dirty-change', Boolean(documentApi.getSnapshot?.().dirty))
  }
  setupRulerDockObserver()
  for (const delay of [0, 120, 360]) setTimeout(syncRulerDock, delay)
  emit('ready')
  resetScrollPosition()
}

async function resetScrollPosition() {
  await nextTick()
  requestAnimationFrame(() => {
    requestAnimationFrame(() => {
      const scroller = hostRef.value?.querySelector('.superdoc__sub-document')
      if (scroller && scroller.scrollTop > 0) scroller.scrollTop = 0
    })
  })
}

function handleContentError(event) {
  const value = event?.error || event
  reportError(value instanceof Error ? value : null, 'Word 文档内容解析失败，文件可能已损坏')
}

function handleException(event) {
  if (!ready.value) reportError(event?.error, 'Word 编辑器发生错误')
}

function syncRulerDock() {
  const host = hostRef.value
  const dock = rulerDockRef.value
  const layers = host?.querySelector('.superdoc__layers')
  if (!host || !dock || !layers) return
  const hostRect = host.getBoundingClientRect()
  const layerRect = layers.getBoundingClientRect()
  if (!layerRect.width || !layerRect.height) return
  rulerDockStyle.value = {
    left: `${Math.round((layerRect.left - hostRect.left) * 100) / 100}px`,
    top: `${Math.round((layerRect.top - hostRect.top) * 100) / 100}px`,
    width: `${Math.round(layerRect.width * 100) / 100}px`,
  }
}

function setupRulerDockObserver() {
  rulerResizeObserver?.disconnect()
  if (typeof ResizeObserver === 'undefined') return
  const host = hostRef.value
  if (!host) return
  rulerResizeObserver = new ResizeObserver(syncRulerDock)
  rulerResizeObserver.observe(host)
  for (const node of [
    host.querySelector('.superdoc'),
    host.querySelector('.superdoc__layers'),
    host.querySelector('.superdoc__sub-document'),
  ]) {
    if (node) rulerResizeObserver.observe(node)
  }
}

function resetEditorHorizontalPosition(force = false) {
  const host = hostRef.value
  if (!host) return
  const scroller = host.querySelector('.superdoc__sub-document')
  if (!scroller) return
  const pageFitsViewport = scroller.scrollWidth <= scroller.clientWidth + 2
  if (!force && !pageFitsViewport) return
  const nodes = [
    host,
    host.querySelector('.superdoc-wrapper'),
    host.querySelector('.superdoc-editor-container'),
    host.querySelector('.superdoc'),
    host.querySelector('.superdoc__layers'),
    host.querySelector('.superdoc__document'),
    scroller,
  ].filter(Boolean)
  for (const node of nodes) {
    if (node.scrollLeft !== 0) node.scrollLeft = 0
  }
  if (window.scrollX !== 0) window.scrollTo(0, window.scrollY)
}

function clearRulerResetTimers() {
  for (const timer of rulerResetTimers) clearTimeout(timer)
  rulerResetTimers = []
}

function scheduleEditorHorizontalReset(force = false) {
  clearRulerResetTimers()
  for (const delay of [0, 60, 180]) {
    rulerResetTimers.push(setTimeout(() => {
      syncRulerDock()
      resetEditorHorizontalPosition(force)
    }, delay))
  }
}

function handleRulerInteraction(event) {
  const target = event.target
  if (!(target instanceof Element)) return
  if (!target.closest('.sd-toolbar-icon__icon--ruler, .v2-ruler-host')) return
  const toggledByToolbar = Boolean(target.closest('.sd-toolbar-icon__icon--ruler'))
  requestAnimationFrame(() => {
    requestAnimationFrame(() => scheduleEditorHorizontalReset(toggledByToolbar))
  })
}

function handleFontPickerClick(event) {
  const target = event.target
  if (!(target instanceof Element)) return
  const input = target.closest('.sd-font-combobox__input')
  if (!input || target.closest('.sd-font-combobox__caret')) return
  if (input.getAttribute('aria-expanded') === 'true') return
  let container = input.parentElement
  while (container && container !== hostRef.value && !container.querySelector('.sd-font-combobox__caret')) {
    container = container.parentElement
  }
  const caret = container?.querySelector('.sd-font-combobox__caret')
  if (!caret) return
  setTimeout(() => {
    if (input.getAttribute('aria-expanded') !== 'true') caret.click()
    input.focus({ preventScroll: true })
  }, 0)
}

async function exportDocument() {
  if (!ready.value) throw new Error('Word 编辑器尚未就绪')
  const instance = editorRef.value?.getInstance()
  if (!instance?.export) throw new Error('Word 编辑器导出接口不可用')
  const marker = instance.ui?.document?.getVersion?.() || null
  const blob = await instance.export({ exportType: ['docx'], triggerDownload: false })
  if (!(blob instanceof Blob)) throw new Error('Word 编辑器没有返回 DOCX 文件')
  return { blob, marker }
}

async function markSaved(marker) {
  const documentApi = editorRef.value?.getInstance()?.ui?.document
  if (marker && documentApi?.markClean) documentApi.markClean(marker)
  const dirty = Boolean(documentApi?.getSnapshot?.().dirty)
  emit('dirty-change', dirty)
  return dirty
}

watch(() => props.documentId, loadDocument)
onMounted(() => {
  loadDocument()
  hostRef.value?.addEventListener('click', handleRulerInteraction)
  hostRef.value?.addEventListener('pointerup', handleRulerInteraction)
  hostRef.value?.addEventListener('click', handleFontPickerClick)
  window.addEventListener('resize', syncRulerDock)
})
onBeforeUnmount(() => {
  stopDirtyObserver()
  clearRulerResetTimers()
  rulerResizeObserver?.disconnect()
  hostRef.value?.removeEventListener('click', handleRulerInteraction)
  hostRef.value?.removeEventListener('pointerup', handleRulerInteraction)
  hostRef.value?.removeEventListener('click', handleFontPickerClick)
  window.removeEventListener('resize', syncRulerDock)
})
defineExpose({ exportDocument, markSaved })
</script>

<template>
  <div ref="hostRef" class="word-editor-host">
    <div ref="rulerDockRef" class="word-ruler-dock" :style="rulerDockStyle" />
    <div v-if="loading" class="loading-box editor-loading">
      <span class="spinner" />
      <span>正在加载 SuperDoc Word 编辑器…</span>
    </div>
    <div v-else-if="error && !documentBlob" class="empty-state editor-error">
      <h3>Word 文档加载失败</h3>
      <p>{{ error }}</p>
      <button class="btn btn-sm" @click="loadDocument">重新加载</button>
    </div>
    <SuperDocEditor
      v-else-if="documentBlob"
      ref="editorRef"
      :document="documentBlob"
      document-mode="editing"
      :user="user"
      :contained="true"
      :config="superdocConfig"
      locale="zh-CN"
      :translations="superdocTranslations"
      @ready="handleReady"
      @content-error="handleContentError"
      @exception="handleException"
    >
      <template #loading>正在解析 DOCX 文档…</template>
      <template #error>无法打开该 DOCX 文档</template>
    </SuperDocEditor>
  </div>
</template>
