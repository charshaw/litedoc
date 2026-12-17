import { reactive } from 'vue'

export const toastState = reactive({ items: [] })
let nextId = 1

export function notify(message, type = 'success') {
  const id = nextId++
  toastState.items.push({ id, message, type })
  window.setTimeout(() => dismissToast(id), 3200)
}

export function dismissToast(id) {
  const index = toastState.items.findIndex((item) => item.id === id)
  if (index >= 0) toastState.items.splice(index, 1)
}

export const toast = {
  success: (message) => notify(message, 'success'),
  error: (message) => notify(message, 'error'),
  info: (message) => notify(message, 'info'),
}

