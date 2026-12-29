<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { createUniver, LocaleType, mergeLocales } from '@univerjs/presets'
import { UniverSheetsCorePreset } from '@univerjs/preset-sheets-core'
import UniverPresetSheetsCoreZhCN from '@univerjs/preset-sheets-core/locales/zh-CN'
import { UniverSheetsFilterPreset } from '@univerjs/preset-sheets-filter'
import UniverPresetSheetsFilterZhCN from '@univerjs/preset-sheets-filter/locales/zh-CN'
import '@univerjs/preset-sheets-core/lib/index.css'
import '@univerjs/preset-sheets-filter/lib/index.css'
import { apiBlob } from '../../api'
import { workbookToXlsx, xlsxToWorkbook } from './xlsxAdapter'

const props = defineProps({
  documentId: { type: String, required: true },
  fileName: { type: String, default: 'workbook.xlsx' },
})
const emit = defineEmits(['ready', 'dirty-change', 'error'])

const hostRef = ref(null)
const loading = ref(true)
const ready = ref(false)
const error = ref('')
let univer = null
let univerAPI = null
let disposables = []
let cleanupTimer = null
let layoutTimer = null
let userActionSequence = 0
let domListenersAttached = false
let revision = 0
let cleanRevision = 0
let reinitializing = false
let pendingLayoutRefresh = false

function isMutationCommand(id) {
  const command = String(id || '')
  if (!command) return false
  if (/(selection|zoom|scroll|hover|click|focus|menu|sider|dialog|panel|active-sheet|set-active|open|close)/i.test(command)) {
    return false
  }
  return /(set|insert|delete|remove|move|update|add|paste|cut|clear|merge|unmerge|sort|filter|rename|replace|format|paint|undo|redo)/i.test(command)
}

function bumpRevision() {
  revision += 1
  emit('dirty-change', true)
}

function disposeRuntime() {
  if (layoutTimer) {
    clearTimeout(layoutTimer)
    layoutTimer = null
  }
  if (cleanupTimer) {
    clearTimeout(cleanupTimer)
    cleanupTimer = null
  }
  detachDomGuards()
  for (const item of disposables) {
    try {
      item?.dispose?.()
    } catch (_) {
      // Ignore cleanup errors from a partially initialized editor.
    }
  }
  disposables = []
  if (univer) {
    try {
      univer.dispose()
    } catch (_) {
      // Ignore cleanup errors from a partially initialized editor.
    }
  }
  univer = null
  univerAPI = null
}

function onEditorKeydown(event) {
  const key = String(event.key || '').toLowerCase()
  const editingShortcut = (event.ctrlKey || event.metaKey) && ['v', 'x', 'z', 'y'].includes(key)
  if ((!event.ctrlKey && !event.metaKey && !event.altKey && key.length === 1) || editingShortcut) {
    userActionSequence += 1
  }
}

function onEditorPointerdown(event) {
  if (event.target?.closest?.('button, [role="button"], [role="menuitem"], input, textarea')) {
    userActionSequence += 1
  }
}

function onEditorContentAction() {
  userActionSequence += 1
}

function attachDomGuards() {
  if (!hostRef.value || domListenersAttached) return
  hostRef.value.addEventListener('keydown', onEditorKeydown, true)
  hostRef.value.addEventListener('pointerdown', onEditorPointerdown, true)
  hostRef.value.addEventListener('paste', onEditorContentAction, true)
  hostRef.value.addEventListener('cut', onEditorContentAction, true)
  hostRef.value.addEventListener('drop', onEditorContentAction, true)
  domListenersAttached = true
}

function detachDomGuards() {
  if (!hostRef.value || !domListenersAttached) return
  hostRef.value.removeEventListener('keydown', onEditorKeydown, true)
  hostRef.value.removeEventListener('pointerdown', onEditorPointerdown, true)
  hostRef.value.removeEventListener('paste', onEditorContentAction, true)
  hostRef.value.removeEventListener('cut', onEditorContentAction, true)
  hostRef.value.removeEventListener('drop', onEditorContentAction, true)
  domListenersAttached = false
}

function reportError(value, fallback = 'XLSX 编辑器加载失败') {
  reinitializing = false
  ready.value = false
  loading.value = false
  error.value = value?.message || fallback
  emit('error', new Error(error.value))
}

function finishInitialization(runtimeUniver, resetRevision, preservedDirty = false) {
  if (univer !== runtimeUniver || !univerAPI) return
  const commandEvent = univerAPI.Event.CommandExecuted
  if (commandEvent) {
    disposables.push(univerAPI.addEvent(commandEvent, (event) => {
      if (isMutationCommand(event?.id)) bumpRevision()
    }))
  }
  const valueEvent = univerAPI.Event.SheetValueChanged
  if (valueEvent) disposables.push(univerAPI.addEvent(valueEvent, bumpRevision))
  attachDomGuards()
  const targetDirty = !resetRevision && preservedDirty
  const targetRevision = targetDirty ? 1 : 0
  const initialActionSequence = userActionSequence
  cleanupTimer = setTimeout(() => {
    cleanupTimer = null
    if (userActionSequence === initialActionSequence) {
      revision = targetRevision
      cleanRevision = 0
      emit('dirty-change', targetDirty)
    }
  }, resetRevision ? 1200 : 600)
  revision = targetRevision
  cleanRevision = 0
  emit('dirty-change', targetDirty)
  loading.value = false
  ready.value = true
  reinitializing = false
  if (pendingLayoutRefresh) {
    pendingLayoutRefresh = false
    setTimeout(handleFullscreenLayout, 0)
  }
  if (resetRevision) emit('ready')
}

async function mountWorkbook(workbookData, activeSheetId, resetRevision, preservedDirty = false) {
  await nextTick()
  if (!hostRef.value) throw new Error('表格编辑器挂载节点不存在')
  disposeRuntime()
  const runtime = createUniver({
    locale: LocaleType.ZH_CN,
    locales: {
      [LocaleType.ZH_CN]: mergeLocales(
        UniverPresetSheetsCoreZhCN,
        UniverPresetSheetsFilterZhCN,
      ),
    },
    presets: [
      UniverSheetsCorePreset({
        container: hostRef.value,
      }),
      UniverSheetsFilterPreset(),
    ],
  })
  univer = runtime.univer
  univerAPI = runtime.univerAPI
  univerAPI.createWorkbook(workbookData)
  const workbook = univerAPI.getActiveWorkbook()
  if (activeSheetId && workbook?.setActiveSheet) workbook.setActiveSheet(activeSheetId)
  await new Promise((resolve) => setTimeout(resolve, 250))
  const formula = univerAPI.getFormula?.()
  if (formula?.onCalculationResultApplied) {
    await formula.onCalculationResultApplied(5000).catch(() => {})
  }
  if (univer !== runtime.univer) return
  await nextTick()
  finishInitialization(runtime.univer, resetRevision, preservedDirty)
}

function handleFullscreenLayout() {
  if (reinitializing) {
    pendingLayoutRefresh = true
    return
  }
  if (!ready.value || !univerAPI) return
  if (layoutTimer) clearTimeout(layoutTimer)
  layoutTimer = setTimeout(async () => {
    layoutTimer = null
    if (!univerAPI) return
    try {
      const workbook = univerAPI.getActiveWorkbook()
      const snapshot = workbook?.save?.()
      if (!snapshot) return
      const activeSheetId = workbook?.getActiveSheet?.()?.getSheetId?.() || ''
      const preservedDirty = revision !== cleanRevision
      reinitializing = true
      ready.value = false
      loading.value = true
      await mountWorkbook(snapshot, activeSheetId, false, preservedDirty)
    } catch (layoutError) {
      disposeRuntime()
      reportError(layoutError, '切换全屏时刷新表格失败')
    }
  }, 220)
}

async function initialize() {
  loading.value = true
  ready.value = false
  error.value = ''
  revision = 0
  cleanRevision = 0
  try {
    const blob = await apiBlob(`/documents/${props.documentId}/content`)
    const workbookData = await xlsxToWorkbook(await blob.arrayBuffer(), props.fileName)
    reinitializing = false
    await mountWorkbook(workbookData, '', true)
  } catch (loadError) {
    disposeRuntime()
    reportError(loadError)
  }
}

async function exportDocument() {
  for (let i = 0; i < 40 && reinitializing; i++) {
    await new Promise((resolve) => setTimeout(resolve, 50))
  }
  if (!ready.value || !univerAPI) throw new Error('表格编辑器尚未就绪')
  const workbook = univerAPI.getActiveWorkbook()
  if (!workbook) throw new Error('当前没有可保存的工作簿')
  const snapshot = workbook.save()
  const blob = workbookToXlsx(snapshot, props.fileName)
  return { blob, marker: revision }
}

async function markSaved(marker) {
  cleanRevision = Number(marker || 0)
  const dirty = revision !== cleanRevision
  emit('dirty-change', dirty)
  return dirty
}

onMounted(() => {
  initialize()
  window.addEventListener('litedoc:fullscreen-change', handleFullscreenLayout)
})
onBeforeUnmount(() => {
  window.removeEventListener('litedoc:fullscreen-change', handleFullscreenLayout)
  disposeRuntime()
})
defineExpose({ exportDocument, markSaved })
</script>

<template>
  <div class="spreadsheet-editor-root">
    <div v-if="error" class="empty-state editor-error">
      <h3>Excel 文档加载失败</h3>
      <p>{{ error }}</p>
      <button class="btn btn-sm" @click="initialize">重新加载</button>
    </div>
    <div ref="hostRef" class="univer-host" :style="{ visibility: error ? 'hidden' : 'visible' }" />
    <div v-if="loading" class="loading-box spreadsheet-loading">
      <span class="spinner" />
      <span>正在加载 Univer 表格编辑器…</span>
    </div>
  </div>
</template>
