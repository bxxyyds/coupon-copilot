import type {
  ActionConfirmResp,
  ChatSessionItem,
  ConfirmCardData,
  Identity,
  ToolCallBadge,
} from '../types/api'
import { buildIdentityHeaders, requestJson } from './http'

export interface StreamCallbacks {
  onThinking?: (message: string) => void
  onToolCall?: (badge: ToolCallBadge) => void
  onConfirmRequired?: (card: ConfirmCardData) => void
  onDelta?: (content: string) => void
  onDone?: (meta: {
    sessionId?: string
    traceId?: string
    model?: string
    firstTokenMs?: number
    totalMs?: number
  }) => void
  onError?: (message: string) => void
}

/**
 * 基于 Fetch + ReadableStream 的 SSE 流式对话客户端（支持 POST 与自定义身份请求头）。
 */
export async function streamAiChat(
  identity: Identity,
  sessionId: string,
  message: string,
  callbacks: StreamCallbacks,
  signal: AbortSignal,
): Promise<void> {
  const response = await fetch('/api/ai/chat/stream', {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      ...buildIdentityHeaders(identity),
    },
    body: JSON.stringify({ sessionId, message }),
    signal,
  })

  if (!response.ok) {
    throw new Error(`AI 服务响应异常 (HTTP ${response.status})`)
  }

  const contentType = response.headers.get('content-type') || ''
  if (contentType.includes('application/json')) {
    const errBody = (await response.json()) as { code?: string; message?: string }
    callbacks.onError?.(`[${errBody.code || 'ERROR'}] ${errBody.message || '请求失败'}`)
    return
  }

  if (!response.body) {
    callbacks.onError?.('浏览器不支持流式读取响应体')
    return
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  let currentEvent = 'message'
  let dataLines: string[] = []

  const flushEvent = () => {
    if (dataLines.length === 0) {
      currentEvent = 'message'
      return
    }
    const rawData = dataLines.join('\n')
    const eventName = currentEvent
    currentEvent = 'message'
    dataLines = []

    try {
      const payload = JSON.parse(rawData) as Record<string, unknown>
      if (eventName === 'thinking') {
        callbacks.onThinking?.(String(payload.message || '正在思考...'))
      } else if (eventName === 'tool_call') {
        callbacks.onToolCall?.({
          toolName: String(payload.toolName || ''),
          status: (payload.status as ToolCallBadge['status']) || 'running',
          durationMs: typeof payload.durationMs === 'number' ? payload.durationMs : undefined,
          arguments: typeof payload.arguments === 'string' ? payload.arguments : undefined,
        })
      } else if (eventName === 'confirm_required') {
        callbacks.onConfirmRequired?.({
          actionId: String(payload.actionId || ''),
          toolName: String(payload.toolName || ''),
          arguments: (payload.arguments as Record<string, unknown>) || {},
          summaryText: String(payload.summaryText || ''),
          status: (payload.status as ConfirmCardData['status']) || 'PENDING',
          expireTime: typeof payload.expireTime === 'string' ? payload.expireTime : undefined,
        })
      } else if (eventName === 'delta') {
        if (typeof payload.content === 'string') {
          callbacks.onDelta?.(payload.content)
        }
      } else if (eventName === 'done') {
        callbacks.onDone?.({
          sessionId: typeof payload.sessionId === 'string' ? payload.sessionId : undefined,
          traceId: typeof payload.traceId === 'string' ? payload.traceId : undefined,
          model: typeof payload.model === 'string' ? payload.model : undefined,
          firstTokenMs: typeof payload.firstTokenMs === 'number' ? payload.firstTokenMs : undefined,
          totalMs: typeof payload.totalMs === 'number' ? payload.totalMs : undefined,
        })
      } else if (eventName === 'error') {
        callbacks.onError?.(`[${String(payload.code || 'ERROR')}] ${String(payload.message || '对话失败')}`)
      }
    } catch {
      // 忽略非 JSON 心跳或片段
    }
  }

  while (true) {
    const { done, value } = await reader.read()
    if (done) {
      break
    }
    buffer += decoder.decode(value, { stream: true })
    const lines = buffer.split(/\r?\n/)
    buffer = lines.pop() ?? ''

    for (const line of lines) {
      if (line === '') {
        flushEvent()
      } else if (line.startsWith('event:')) {
        currentEvent = line.slice(6).trim()
      } else if (line.startsWith('data:')) {
        dataLines.push(line.slice(5).trim())
      }
    }
  }
  flushEvent()
}

export function confirmAiAction(identity: Identity, actionId: string) {
  return requestJson<ActionConfirmResp>(`/api/ai/action/${actionId}/confirm`, identity, {
    method: 'POST',
  })
}

export function rejectAiAction(identity: Identity, actionId: string) {
  return requestJson<ActionConfirmResp>(`/api/ai/action/${actionId}/reject`, identity, {
    method: 'POST',
  })
}

export function listAiSessions(identity: Identity) {
  return requestJson<ChatSessionItem[]>('/api/ai/sessions', identity)
}

export function listAiSessionMessages(identity: Identity, sessionId: string) {
  return requestJson<Array<{ id: string; role: 'user' | 'assistant'; content: string }>>(
    `/api/ai/sessions/${sessionId}/messages`,
    identity,
  )
}
