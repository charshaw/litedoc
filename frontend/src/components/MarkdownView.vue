<script setup>
import { computed } from 'vue'
import { marked } from 'marked'
import DOMPurify from 'dompurify'

const props = defineProps({
  text: { type: String, default: '' },
})
const html = computed(() => {
  const raw = marked.parse(props.text || '', { gfm: true, breaks: true })
  return DOMPurify.sanitize(raw, { USE_PROFILES: { html: true }, ADD_ATTR: ['target'] })
})
</script>

<template>
  <div class="markdown-body" v-html="html" />
</template>

