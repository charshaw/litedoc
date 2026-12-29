export function formatDate(value, withTime = true) {
  if (value === null || value === undefined || value === '') return '—'
  let date
  if (typeof value === 'number') {
    date = new Date(value < 1e12 ? value * 1000 : value)
  } else {
    const text = String(value)
    date = new Date(text.includes('T') ? text : text.replace(' ', 'T'))
  }
  if (Number.isNaN(date.getTime())) return String(value)
  const now = Date.now()
  const diff = now - date.getTime()
  if (diff >= 0 && diff < 60000) return '刚刚'
  if (diff >= 0 && diff < 3600000) return `${Math.floor(diff / 60000)} 分钟前`
  if (diff >= 0 && diff < 86400000) return `${Math.floor(diff / 3600000)} 小时前`
  const pad = (n) => String(n).padStart(2, '0')
  const base = `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`
  return withTime ? `${base} ${pad(date.getHours())}:${pad(date.getMinutes())}` : base
}

export function formatBytes(bytes) {
  const value = Number(bytes || 0)
  if (value < 1024) return `${value} B`
  if (value < 1024 * 1024) return `${(value / 1024).toFixed(value < 10240 ? 1 : 0)} KB`
  if (value < 1024 * 1024 * 1024) return `${(value / 1024 / 1024).toFixed(1)} MB`
  return `${(value / 1024 / 1024 / 1024).toFixed(2)} GB`
}

const FILE_TYPES = {
  lnk: { label: 'LINK', color: '#4f6b9a', bg: '#e9eef8' },
  md: { label: 'MD', color: '#4f6b9a', bg: '#e9eef8' },
  doc: { label: 'DOC', color: '#3564b5', bg: '#e7eefc' },
  docx: { label: 'DOC', color: '#3564b5', bg: '#e7eefc' },
  xls: { label: 'XLS', color: '#46728f', bg: '#e8f0f6' },
  xlsx: { label: 'XLS', color: '#46728f', bg: '#e8f0f6' },
  csv: { label: 'CSV', color: '#46728f', bg: '#e8f0f6' },
  ppt: { label: 'PPT', color: '#bc5b38', bg: '#faeae3' },
  pptx: { label: 'PPT', color: '#bc5b38', bg: '#faeae3' },
  pdf: { label: 'PDF', color: '#c54845', bg: '#fbe8e7' },
  png: { label: 'IMG', color: '#8760a5', bg: '#f0e8f6' },
  jpg: { label: 'IMG', color: '#8760a5', bg: '#f0e8f6' },
  jpeg: { label: 'IMG', color: '#8760a5', bg: '#f0e8f6' },
  gif: { label: 'IMG', color: '#8760a5', bg: '#f0e8f6' },
  webp: { label: 'IMG', color: '#8760a5', bg: '#f0e8f6' },
  zip: { label: 'ZIP', color: '#9a762f', bg: '#f8efd9' },
  rar: { label: 'ZIP', color: '#9a762f', bg: '#f8efd9' },
  '7z': { label: 'ZIP', color: '#9a762f', bg: '#f8efd9' },
  txt: { label: 'TXT', color: '#64748b', bg: '#eef1f5' },
  json: { label: 'JSON', color: '#a66b1b', bg: '#fbefd9' },
  js: { label: 'JS', color: '#9b7b1b', bg: '#faf2cf' },
  ts: { label: 'TS', color: '#307290', bg: '#e5f2f7' },
  vue: { label: 'VUE', color: '#4f6b9a', bg: '#e9eef8' },
  java: { label: 'JAVA', color: '#b66032', bg: '#f9e9df' },
  mp4: { label: 'VID', color: '#4872aa', bg: '#e7eef9' },
  mp3: { label: 'AUD', color: '#9b5a8c', bg: '#f5e7f2' },
}

export function fileMeta(extension) {
  const ext = String(extension || '').toLowerCase()
  return FILE_TYPES[ext] || { label: ext ? ext.slice(0, 4).toUpperCase() : 'FILE', color: '#64748b', bg: '#eef1f5' }
}

const WORD_EDIT_EXTENSIONS = new Set(['docx'])
const SPREADSHEET_EDIT_EXTENSIONS = new Set(['xlsx'])
const MARKDOWN_EDIT_EXTENSIONS = new Set(['md', 'markdown'])
const TEXT_EDIT_EXTENSIONS = new Set([
  'txt', 'json', 'xml', 'yml', 'yaml', 'csv', 'tsv', 'log', 'ini', 'conf',
  'html', 'htm', 'css', 'scss', 'js', 'mjs', 'cjs', 'ts', 'vue', 'jsx', 'tsx',
  'java', 'kt', 'py', 'go', 'rs', 'c', 'h', 'cpp', 'hpp', 'cs', 'php', 'rb',
  'sql', 'properties', 'toml',
])

export function editorKind(extension) {
  const ext = String(extension || '').toLowerCase()
  if (WORD_EDIT_EXTENSIONS.has(ext)) return 'word'
  if (SPREADSHEET_EDIT_EXTENSIONS.has(ext)) return 'spreadsheet'
  if (MARKDOWN_EDIT_EXTENSIONS.has(ext)) return 'markdown'
  if (TEXT_EDIT_EXTENSIONS.has(ext)) return 'text'
  return ''
}

export function editorTypeLabel(extension) {
  const ext = String(extension || '').toLowerCase()
  const kind = editorKind(ext)
  if (kind === 'word') return 'Word'
  if (kind === 'spreadsheet') return 'Excel'
  if (kind === 'markdown') return 'Markdown'
  if (ext === 'json') return 'JSON'
  if (ext === 'txt') return '纯文本'
  return ext ? ext.toUpperCase() : '文本'
}

export function initials(name) {
  const value = String(name || '?').trim()
  if (!value) return '?'
  return Array.from(value)[0].toUpperCase()
}

export function roleLabel(code) {
  return { PM: 'PM · 项目经理', EDITOR: 'EDITOR · 编辑', READER: 'READER · 只读', ADMIN: '系统管理员' }[code] || code || '未分配'
}

export const ACTION_LABELS = {
  LOGIN: '登录', LOGOUT: '退出', PROJECT_CREATE: '创建项目', PROJECT_UPDATE: '修改项目',
  PROJECT_DELETE: '删除项目', MEMBER_SET: '设置成员', MEMBER_UPDATE: '调整成员',
  MEMBER_REMOVE: '移除成员', FOLDER_CREATE: '新建目录', FOLDER_MOVE: '移动目录',
  FOLDER_DELETE: '删除目录', FOLDER_RESTORE: '恢复目录', FOLDER_PURGE: '清理目录',
  FILE_UPLOAD: '上传文档', FILE_METADATA: '修改文档信息', FILE_MOVE: '移动文档',
  FILE_DELETE: '删除文档', FILE_BATCH_DELETE: '批量删除', FILE_BATCH_MOVE: '批量移动',
  FILE_RESTORE: '恢复文档', FILE_PURGE: '清理文档', VERSION_UPLOAD: '上传新版本',
  VERSION_RESTORE: '恢复版本', SHARE_CREATE: '创建分享', SHARE_REVOKE: '撤销分享',
  ROLE_CREATE: '新增角色', ROLE_UPDATE: '修改角色', ROLE_DELETE: '删除角色',
}

