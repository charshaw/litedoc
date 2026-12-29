<script setup>
import { computed, defineAsyncComponent, ref, watch } from 'vue'
import { FileQuestion } from 'lucide-vue-next'
import MarkdownView from './MarkdownView.vue'

const DocxPreview = defineAsyncComponent(() => import('./DocxPreview.vue'))
const PptxPreview = defineAsyncComponent(() => import('./PptxPreview.vue'))

const props = defineProps({
  preview: { type: Object, default: null },
  loading: { type: Boolean, default: false },
})
const docxPreviewFailed = ref(false)
const pptxPreviewFailed = ref(false)

watch(() => props.preview, () => {
  docxPreviewFailed.value = false
  pptxPreviewFailed.value = false
})

const csvRows = computed(() => {
  if (!props.preview || props.preview.kind !== 'csv') return []
  const delimiter = props.preview.delimiter || ','
  const rows = []
  for (const line of String(props.preview.text || '').split(/\r?\n/)) {
    if (!line) continue
    const cells = []
    let cell = ''
    let quoted = false
    for (let i = 0; i < line.length; i++) {
      const char = line[i]
      if (char === '"' && line[i + 1] === '"') {
        cell += '"'
        i++
      } else if (char === '"') quoted = !quoted
      else if (char === delimiter && !quoted) {
        cells.push(cell)
        cell = ''
      } else cell += char
    }
    cells.push(cell)
    rows.push(cells)
    if (rows.length >= 400) break
  }
  return rows
})
</script>

<template>
  <div class="preview-frame">
    <div v-if="loading" class="loading-box">
      <span class="spinner" />
      <span>正在从 Git 仓库读取内容…</span>
    </div>
    <div v-else-if="preview && preview.kind === 'markdown'" class="markdown-wrap">
      <MarkdownView :text="preview.text" />
    </div>
    <pre v-else-if="preview && preview.kind === 'text'" class="preview-text">{{ preview.text || '（文件内容为空）' }}</pre>
    <div v-else-if="preview && preview.kind === 'csv'" class="preview-table-wrap">
      <table class="preview-table">
        <tr v-for="(row, ri) in csvRows" :key="ri">
          <td v-for="(cell, ci) in row" :key="ci">{{ cell }}</td>
        </tr>
      </table>
    </div>
    <img v-else-if="preview && preview.kind === 'image'" class="preview-media" :src="preview.contentUrl" :alt="preview.fileName" />
    <video v-else-if="preview && preview.kind === 'video'" class="preview-media" :src="preview.contentUrl" controls />
    <audio v-else-if="preview && preview.kind === 'audio'" :src="preview.contentUrl" controls style="width: 100%" />
    <iframe v-else-if="preview && preview.kind === 'pdf'" class="preview-pdf" :src="preview.contentUrl" title="PDF 预览" />
    <template v-else-if="preview && preview.kind === 'docx'">
      <DocxPreview
        v-if="preview.documentId && !docxPreviewFailed"
        :document-id="preview.documentId"
        :version-id="preview.versionId || ''"
        @error="docxPreviewFailed = true"
      />
      <template v-else>
        <template v-for="(block, index) in preview.blocks" :key="index">
          <div v-if="block.type === 'paragraph' || block.type === 'heading'" class="docx-block" :class="{ heading: block.type === 'heading' }">{{ block.text }}</div>
          <div v-else-if="block.type === 'table'" class="preview-table-wrap" style="margin-bottom: 14px">
            <table class="preview-table">
              <tr v-for="(row, r) in block.rows" :key="r">
                <td v-for="(cell, c) in row" :key="c">{{ cell }}</td>
              </tr>
            </table>
          </div>
        </template>
      </template>
    </template>
    <template v-else-if="preview && preview.kind === 'xlsx'">
      <div v-for="sheet in preview.sheets" :key="sheet.name" style="margin-bottom: 22px">
        <h4 style="margin: 0 0 8px">{{ sheet.name }}</h4>
        <div class="preview-table-wrap">
          <table class="preview-table">
            <tr v-for="(row, r) in sheet.rows" :key="r">
              <td v-for="(cell, c) in row" :key="c">{{ cell }}</td>
            </tr>
          </table>
        </div>
      </div>
    </template>
    <template v-else-if="preview && preview.kind === 'pptx'">
      <PptxPreview
        v-if="preview.documentId && !pptxPreviewFailed"
        :document-id="preview.documentId"
        :version-id="preview.versionId || ''"
        @error="pptxPreviewFailed = true"
      />
      <template v-else>
        <div v-for="slide in preview.slides" :key="slide.number" class="slide-card">
          <h4>幻灯片 {{ slide.number }}</h4>
          <p v-for="(text, i) in slide.texts" :key="i">{{ text }}</p>
        </div>
      </template>
    </template>
    <div v-else-if="preview" class="empty-state">
      <div class="empty-icon"><FileQuestion /></div>
      <h3>该格式暂不支持在线预览</h3>
      <p>你仍然可以查看版本信息，或将文件下载到本地打开。</p>
    </div>
  </div>
</template>

