<script setup>
import { computed, ref } from 'vue'
import { Eye, Pencil } from 'lucide-vue-next'
import { MdEditor } from 'md-editor-v3'
import 'md-editor-v3/lib/style.css'
import MarkdownView from '../MarkdownView.vue'

const props = defineProps({
  modelValue: { type: String, default: '' },
})
const emit = defineEmits(['update:modelValue', 'save-request'])
const paneTab = ref('edit')

const content = computed({
  get: () => props.modelValue,
  set: (value) => emit('update:modelValue', value),
})
</script>

<template>
  <div class="markdown-editor-shell">
    <div class="markdown-pane-tabs" role="tablist" aria-label="Markdown 编辑视图">
      <button class="markdown-pane-tab" :class="{ active: paneTab === 'edit' }" role="tab" :aria-selected="paneTab === 'edit'" @click="paneTab = 'edit'">
        <Pencil :size="13" />编辑
      </button>
      <button class="markdown-pane-tab" :class="{ active: paneTab === 'preview' }" role="tab" :aria-selected="paneTab === 'preview'" @click="paneTab = 'preview'">
        <Eye :size="13" />预览
      </button>
    </div>
    <div v-show="paneTab === 'edit'" class="markdown-editor-host">
      <MdEditor
        v-model="content"
        language="zh-CN"
        theme="light"
        :preview="false"
        :no-highlight="true"
        :no-prettier="true"
        :toolbars-exclude="['preview', 'previewOnly', 'htmlPreview', 'save']"
        :on-save="() => emit('save-request')"
        placeholder="在这里编写 Markdown 文档…"
      />
    </div>
    <div v-if="paneTab === 'preview'" class="markdown-preview-host">
      <div class="markdown-wrap">
        <MarkdownView :text="content" />
      </div>
    </div>
  </div>
</template>
