import type { ApiResult, Identity } from '../types/api'

export function buildIdentityHeaders(identity: Identity): Record<string, string> {
  const headers: Record<string, string> = {
    'X-Role': identity.role,
  }
  if (identity.userId.trim()) {
    headers['X-User-Id'] = identity.userId.trim()
  }
  if (identity.role === 'MERCHANT' && identity.shopId.trim()) {
    headers['X-Shop-Id'] = identity.shopId.trim()
  }
  return headers
}

export async function requestJson<T>(
  url: string,
  identity: Identity,
  options: RequestInit = {},
): Promise<T> {
  const res = await fetch(url, {
    ...options,
    headers: {
      'Content-Type': 'application/json',
      ...buildIdentityHeaders(identity),
      ...(options.headers || {}),
    },
  })

  if (!res.ok) {
    throw new Error(`HTTP ${res.status} 请求失败`)
  }

  const body = (await res.json()) as ApiResult<T>
  if (body.code !== '0') {
    throw new Error(`[${body.code}] ${body.message || '请求失败'}`)
  }
  return body.data
}
