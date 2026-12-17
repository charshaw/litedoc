<script setup>
import { onMounted, onBeforeUnmount } from 'vue'
import { Trash2, AlertTriangle } from 'lucide-vue-next'

const props = defineProps({
  title: { type: String, default: '确认操作' },
  message: { type: String, default: '' },
  detail: { type: String, default: '' },
  confirmText: { type: String, default: '确认' },
  cancelText: { type: String, default: '取消' },
  tone: { type: String, default: 'danger' },
  loading: { type: Boolean, default: false },
})
const emit = defineEmits(['confirm', 'cancel'])

function onKey(event) {
  if (event.key === 'Escape' && !props.loading) emit('cancel')
}

onMounted(() => window.addEventListener('keydown', onKey))
onBeforeUnmount(() => window.removeEventListener('keydown', onKey))
</script>

<template>
  <Teleport to="body">
    <div class="confirm-mask" @mousedown.self="!loading && emit('cancel')">
      <section class="confirm-dialog" role="alertdialog" aria-modal="true" :aria-label="title">
        <div class="confirm-icon" :class="tone">
          <Trash2 v-if="tone === 'danger'" :size="20" />
          <AlertTriangle v-else :size="20" />
        </div>
        <div class="confirm-copy">
          <h3>{{ title }}</h3>
          <p>{{ message }}</p>
          <p v-if="detail" class="confirm-detail">{{ detail }}</p>
        </div>
        <div class="confirm-actions">
          <button class="btn" :disabled="loading" @click="emit('cancel')">{{ cancelText }}</button>
          <button class="btn" :class="tone === 'danger' ? 'btn-danger-solid' : 'btn-primary'" :disabled="loading" @click="emit('confirm')">
            {{ loading ? '处理中…' : confirmText }}
          </button>
        </div>
      </section>
    </div>
  </Teleport>
</template>
