export async function api(path, options = {}) {
  const method = options.method || 'GET'
  const headers = { ...(options.headers || {}) }
  let body = options.body
  if (body != null && !(body instanceof FormData) && typeof body !== 'string') {
    headers['Content-Type'] = 'application/json'
    body = JSON.stringify(body)
  }
  let response
  try {
    response = await fetch(`/sd/api${path}`, {
      method,
      headers,
      body,
      credentials: 'same-origin',
    })
  } catch (error) {
    throw new Error('无法连接服务器，请确认服务已启动')
  }
  const contentType = response.headers.get('content-type') || ''
  const payload = contentType.includes('application/json') ? await response.json() : await response.text()
  if (!response.ok || (payload && payload.success === false)) {
    if (response.status === 401 && !path.startsWith('/public/')) {
      window.dispatchEvent(new CustomEvent('litedoc:unauthorized'))
    }
    throw new Error((payload && payload.message) || `请求失败 (${response.status})`)
  }
  return payload && Object.prototype.hasOwnProperty.call(payload, 'data') ? payload.data : payload
}

export async function apiBlob(path, options = {}) {
  const method = options.method || 'GET'
  const headers = { ...(options.headers || {}) }
  let response
  try {
    response = await fetch(`/sd/api${path}`, {
      method,
      headers,
      body: options.body,
      credentials: 'same-origin',
      cache: 'no-store',
    })
  } catch (error) {
    throw new Error('无法连接服务器，请确认服务已启动')
  }
  if (!response.ok) {
    if (response.status === 401 && !path.startsWith('/public/')) {
      window.dispatchEvent(new CustomEvent('litedoc:unauthorized'))
    }
    const contentType = response.headers.get('content-type') || ''
    let payload = null
    try {
      payload = contentType.includes('application/json') ? await response.json() : null
    } catch (_) {
      payload = null
    }
    throw new Error((payload && payload.message) || `请求失败 (${response.status})`)
  }
  return response.blob()
}

export function query(params) {
  const search = new URLSearchParams()
  Object.entries(params || {}).forEach(([key, value]) => {
    if (value !== undefined && value !== null && value !== '') search.set(key, value)
  })
  const text = search.toString()
  return text ? `?${text}` : ''
}

export async function copyText(text) {
  if (navigator.clipboard && window.isSecureContext) {
    await navigator.clipboard.writeText(text)
    return
  }
  const input = document.createElement('textarea')
  input.value = text
  input.style.position = 'fixed'
  input.style.opacity = '0'
  document.body.appendChild(input)
  input.select()
  document.execCommand('copy')
  document.body.removeChild(input)
}

