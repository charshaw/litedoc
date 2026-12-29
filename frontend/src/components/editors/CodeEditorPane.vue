<script setup>
import { computed } from 'vue'
import { Codemirror } from 'vue-codemirror'
import { EditorView } from 'codemirror'
import { json } from '@codemirror/lang-json'

const props = defineProps({
  modelValue: { type: String, default: '' },
  isJson: { type: Boolean, default: false },
})
const emit = defineEmits(['update:modelValue'])

const content = computed({
  get: () => props.modelValue,
  set: (value) => emit('update:modelValue', value),
})
const extensions = computed(() => {
  const items = [EditorView.lineWrapping]
  if (props.isJson) items.push(json())
  return items
})
</script>

<template>
  <div class="code-editor-host">
    <Codemirror
      v-model="content"
      :extensions="extensions"
      :indent-with-tab="true"
      :tab-size="2"
      :style="{ height: '100%' }"
      placeholder="在这里编辑文本内容…"
    />
  </div>
</template>
