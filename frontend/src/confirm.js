import { ref } from 'vue'

export function useConfirm() {
  const confirmState = ref(null)
  const confirming = ref(false)

  function ask(options) {
    confirmState.value = options
  }

  function cancel() {
    if (!confirming.value) confirmState.value = null
  }

  async function confirm() {
    if (!confirmState.value || confirming.value) return
    const action = confirmState.value.action
    confirming.value = true
    try {
      if (action) await action()
    } finally {
      confirming.value = false
      confirmState.value = null
    }
  }

  return { confirmState, confirming, ask, confirm, cancel }
}

