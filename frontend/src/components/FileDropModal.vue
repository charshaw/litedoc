<script setup>
import { ref, computed } from 'vue'
import { UploadCloud, X } from 'lucide-vue-next'
import BaseModal from './BaseModal.vue'
import { fileMeta, formatBytes } from '../utils'

const props = defineProps({
  title: { type: String, required: true },
  hint: { type: String, default: '' },
  accept: { type: String, default: '' },
  multiple: { type: Boolean, default: true },
  files: { type: Array, default: () => [] },
  submitting: { type: Boolean, default: false },
  submittingText: { type: String, default: '处理中…' },
  confirmText: { type: String, default: '确认' },
})
const emit = defineEmits(['update:files', 'confirm', 'cancel', 'invalid'])

const dragActive = ref(false)
const picker = ref(null)
const extensions = computed(() => props.accept
  .split(',')
  .map((item) => item.trim().toLowerCase())
  .filter((item) => item.startsWith('.')))

function fileKey(file) {
  return `${file.name}:${file.size}:${file.lastModified}`
}

function addFiles(fileList) {
  let incoming = Array.from(fileList || [])
  if (!incoming.length) return
  if (!props.multiple) {
    if (incoming.length > 1) emit('invalid', '一次只能选择 1 个文件，已保留第一个')
    incoming = incoming.slice(0, 1)
  }
  const valid = []
  let invalidCount = 0
  for (const file of incoming) {
    const lower = String(file.name || '').toLowerCase()
    if (extensions.value.length && !extensions.value.some((ext) => lower.endsWith(ext))) {
      invalidCount++
    } else {
      valid.push(file)
    }
  }
  if (invalidCount) emit('invalid', `有 ${invalidCount} 个文件格式不支持，已忽略`)
  if (!props.multiple) {
    if (valid.length) emit('update:files', [valid[0]])
    return
  }
  const existing = new Set(props.files.map(fileKey))
  const next = [...props.files]
  for (const file of valid) {
    const key = fileKey(file)
    if (!existing.has(key)) {
      existing.add(key)
      next.push(file)
    }
  }
  emit('update:files', next)
}

function onPick(event) {
  addFiles(event.target.files)
  event.target.value = ''
}

function onDrop(event) {
  dragActive.value = false
  addFiles(event.dataTransfer?.files)
}

function removeAt(index) {
  const next = [...props.files]
  next.splice(index, 1)
  emit('update:files', next)
}

function extensionOf(file) {
  const parts = String(file.name || '').split('.')
  return parts.length > 1 ? parts.pop().toLowerCase() : ''
}
</script>

<template>
  <BaseModal :title="title" size="lg" @close="!submitting && emit('cancel')">
    <div class="file-drop-zone" :class="{ active: dragActive, disabled: submitting }"
         role="button" tabindex="0" @click="!submitting && picker.click()"
         @keydown.enter.prevent="!submitting && picker.click()"
         @dragover.prevent="!submitting && (dragActive = true)"
         @dragleave.prevent="dragActive = false"
         @drop.prevent="!submitting && onDrop($event)">
      <span class="file-drop-icon"><UploadCloud :size="24" /></span>
      <strong>拖拽文件到这里，或点击选择文件</strong>
      <span>{{ accept ? `仅支持 ${accept}${multiple ? '，支持多选' : '，每次选择 1 个'}` : (multiple ? '支持多选' : '每次选择 1 个') }}</span>
      <input ref="picker" type="file" :accept="accept || undefined" :multiple="multiple" style="display: none" @change="onPick" />
    </div>

    <div v-if="hint" class="file-drop-hint">{{ hint }}</div>

    <div v-if="files.length" class="pending-files">
      <div v-for="(file, index) in files" :key="`${file.name}-${file.size}-${file.lastModified}`" class="pending-file">
        <span class="file-tile" :style="{ background: fileMeta(extensionOf(file)).bg, color: fileMeta(extensionOf(file)).color }">
          {{ fileMeta(extensionOf(file)).label }}
        </span>
        <div class="pending-file-info">
          <strong>{{ file.name }}</strong>
          <span>{{ formatBytes(file.size) }}</span>
        </div>
        <button type="button" class="icon-btn danger" title="移除" :disabled="submitting" @click="removeAt(index)">
          <X :size="15" />
        </button>
      </div>
    </div>

    <template #footer>
      <button class="btn" :disabled="submitting" @click="emit('cancel')">取消</button>
      <button class="btn btn-primary" :disabled="submitting || !files.length" @click="emit('confirm')">
        {{ submitting ? submittingText : `${confirmText}${files.length ? `（${files.length}）` : ''}` }}
      </button>
    </template>
  </BaseModal>
</template>
