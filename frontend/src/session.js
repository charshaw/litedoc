import { reactive } from 'vue'

export const session = reactive({
  user: null,
  loaded: false,
  async ensure(force = false) {
    if (this.loaded && !force) return this.user
    try {
      const response = await fetch('/sd/api/auth/me', { credentials: 'same-origin' })
      if (!response.ok) {
        this.user = null
      } else {
        const payload = await response.json()
        this.user = payload.success ? payload.data : null
      }
    } catch (_) {
      this.user = null
    }
    this.loaded = true
    return this.user
  },
  setUser(user) {
    this.user = user
    this.loaded = true
  },
  clear() {
    this.user = null
    this.loaded = true
  },
})

