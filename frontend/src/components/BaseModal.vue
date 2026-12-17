<script setup>
import { X } from 'lucide-vue-next'

defineProps({
  title: { type: String, default: '' },
  size: { type: String, default: 'md' },
})
const emit = defineEmits(['close'])
</script>

<template>
  <Teleport to="body">
    <div class="modal-mask" @mousedown.self="emit('close')">
      <section class="modal" :class="{ 'modal-lg': size === 'lg', 'modal-xl': size === 'xl' }">
        <header class="modal-head">
          <slot name="header">
            <h3>{{ title }}</h3>
          </slot>
          <button class="icon-btn" aria-label="关闭" @click="emit('close')"><X /></button>
        </header>
        <div class="modal-body">
          <slot />
        </div>
        <footer v-if="$slots.footer" class="modal-foot">
          <slot name="footer" />
        </footer>
      </section>
    </div>
  </Teleport>
</template>

