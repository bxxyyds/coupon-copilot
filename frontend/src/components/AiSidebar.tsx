import { useEffect, useRef, useState } from 'react'
import ReactMarkdown from 'react-markdown'
import remarkGfm from 'remark-gfm'
import {
  confirmAiAction,
  listAiSessionMessages,
  listAiSessions,
  rejectAiAction,
  streamAiChat,
} from '../api/aiApi'
import type {
  ChatMessageItem,
  ChatSessionItem,
  ConfirmCardData,
  Identity,
  ToolCallBadge,
} from '../types/api'

interface AiSidebarProps {
  identity: Identity
  externalPrompt?: { text: string; seq: number } | null
  onActionConfirmed: () => void
}

function generateSessionId(): string {
  return 'web-' + Math.random().toString(36).slice(2, 10)
}

const MERCHANT_PROMPTS = [
  '我有哪些券快没库存了？',
  '帮我查下当前店铺所有生效中的优惠券',
]

const CUSTOMER_PROMPTS = [
  '帮我查下我的卡包里有哪些未使用的券',
  '买 2 件 150 元的 SKU-001，用哪张券最省钱？',
]

export function AiSidebar({ identity, externalPrompt, onActionConfirmed }: AiSidebarProps) {
  const [sessionId, setSessionId] = useState<string>(generateSessionId)
  const [sessions, setSessions] = useState<ChatSessionItem[]>([])
  const [messages, setMessages] = useState<ChatMessageItem[]>([])
  const [input, setInput] = useState('')
  const [streaming, setStreaming] = useState(false)
  const [actionBusyId, setActionBusyId] = useState<string | null>(null)

  const abortRef = useRef<AbortController | null>(null)
  const listContainerRef = useRef<HTMLDivElement | null>(null)

  const refreshSessions = async () => {
    try {
      const list = await listAiSessions(identity)
      setSessions(list || [])
    } catch {
      // AI 服务未启动时静默忽略历史列表加载
    }
  }

  // 切换身份时中断当前流并重置会话上下文，防止跨角色串会话
  useEffect(() => {
    abortRef.current?.abort()
    abortRef.current = null
    setStreaming(false)
    setMessages([])
    setSessionId(generateSessionId())
    void refreshSessions()
  }, [identity.role, identity.userId, identity.shopId])

  useEffect(() => {
    if (externalPrompt?.text) {
      setInput(externalPrompt.text)
    }
  }, [externalPrompt?.seq])

  useEffect(() => {
    // 仅滚动右侧消息容器内部，避免 scrollIntoView 连带触发整个浏览器页面向下滑动
    const container = listContainerRef.current
    if (container) {
      container.scrollTop = container.scrollHeight
    }
  }, [messages])

  const startNewSession = () => {
    abortRef.current?.abort()
    setStreaming(false)
    setMessages([])
    setSessionId(generateSessionId())
  }

  const handleSelectSession = async (targetSessionId: string) => {
    if (!targetSessionId) {
      startNewSession()
      return
    }
    abortRef.current?.abort()
    setStreaming(false)
    setSessionId(targetSessionId)
    try {
      const rows = await listAiSessionMessages(identity, targetSessionId)
      setMessages(
        rows.map((r) => ({
          id: r.id,
          role: r.role,
          content: r.content,
        })),
      )
    } catch {
      setMessages([])
    }
  }

  const updateAssistantMessage = (
    assistantId: string,
    updater: (prev: ChatMessageItem) => ChatMessageItem,
  ) => {
    setMessages((prev) => prev.map((m) => (m.id === assistantId ? updater(m) : m)))
  }

  const handleSend = async (overrideText?: string) => {
    const text = (overrideText ?? input).trim()
    if (!text || streaming) {
      return
    }
    setInput('')

    const userMsgId = 'u-' + Date.now()
    const assistantMsgId = 'a-' + Date.now()
    setMessages((prev) => [
      ...prev,
      { id: userMsgId, role: 'user', content: text },
      { id: assistantMsgId, role: 'assistant', content: '', toolCalls: [], confirmCards: [] },
    ])

    const controller = new AbortController()
    abortRef.current = controller
    setStreaming(true)

    try {
      await streamAiChat(
        identity,
        sessionId,
        text,
        {
          onThinking: (msg) => {
            updateAssistantMessage(assistantMsgId, (m) => ({ ...m, thinking: msg }))
          },
          onToolCall: (badge: ToolCallBadge) => {
            updateAssistantMessage(assistantMsgId, (m) => {
              const existing = m.toolCalls || []
              const idx = existing.findIndex(
                (t) => t.toolName === badge.toolName && t.status === 'running',
              )
              if (idx >= 0 && badge.status !== 'running') {
                const updated = [...existing]
                updated[idx] = { ...updated[idx], ...badge }
                return { ...m, toolCalls: updated }
              }
              return { ...m, toolCalls: [...existing, badge] }
            })
          },
          onConfirmRequired: (card: ConfirmCardData) => {
            updateAssistantMessage(assistantMsgId, (m) => ({
              ...m,
              confirmCards: [...(m.confirmCards || []), card],
            }))
          },
          onDelta: (chunk) => {
            updateAssistantMessage(assistantMsgId, (m) => ({
              ...m,
              thinking: undefined,
              content: m.content + chunk,
            }))
          },
          onDone: (meta) => {
            updateAssistantMessage(assistantMsgId, (m) => ({
              ...m,
              thinking: undefined,
              meta,
            }))
            void refreshSessions()
          },
          onError: (errMsg) => {
            updateAssistantMessage(assistantMsgId, (m) => ({
              ...m,
              thinking: undefined,
              error: errMsg,
            }))
          },
        },
        controller.signal,
      )
    } catch (err) {
      if ((err as Error).name !== 'AbortError') {
        updateAssistantMessage(assistantMsgId, (m) => ({
          ...m,
          thinking: undefined,
          error: err instanceof Error ? err.message : '流式对话请求失败',
        }))
      }
    } finally {
      setStreaming(false)
      abortRef.current = null
    }
  }

  const updateConfirmCard = (
    actionId: string,
    patch: Partial<ConfirmCardData>,
  ) => {
    setMessages((prev) =>
      prev.map((m) => {
        if (!m.confirmCards || m.confirmCards.length === 0) {
          return m
        }
        return {
          ...m,
          confirmCards: m.confirmCards.map((c) =>
            c.actionId === actionId ? { ...c, ...patch } : c,
          ),
        }
      }),
    )
  }

  const handleConfirm = async (card: ConfirmCardData) => {
    setActionBusyId(card.actionId)
    try {
      const resp = await confirmAiAction(identity, card.actionId)
      const resultMsg =
        resp.status === 'EXECUTED'
          ? resp.duplicate
            ? '已执行成功（重复点击已幂等保护）'
            : '执行成功，已自动刷新左侧业务数据'
          : `执行失败：${resp.result?.message || '请检查业务规则'}`
      updateConfirmCard(card.actionId, { status: resp.status, resultMessage: resultMsg })
      if (resp.status === 'EXECUTED') {
        onActionConfirmed()
      }
    } catch (err) {
      const msg = err instanceof Error ? err.message : '确认失败'
      const isExpired = msg.includes('B000404')
      updateConfirmCard(card.actionId, {
        status: isExpired ? 'EXPIRED' : card.status,
        resultMessage: msg,
      })
    } finally {
      setActionBusyId(null)
    }
  }

  const handleReject = async (card: ConfirmCardData) => {
    setActionBusyId(card.actionId)
    try {
      const resp = await rejectAiAction(identity, card.actionId)
      updateConfirmCard(card.actionId, {
        status: resp.status,
        resultMessage: '已取消该高危操作',
      })
    } catch (err) {
      updateConfirmCard(card.actionId, {
        resultMessage: err instanceof Error ? err.message : '取消失败',
      })
    } finally {
      setActionBusyId(null)
    }
  }

  const quickPrompts = identity.role === 'MERCHANT' ? MERCHANT_PROMPTS : CUSTOMER_PROMPTS

  return (
    <aside className="flex h-[calc(100vh-5.5rem)] flex-col rounded-xl border border-slate-200 bg-white shadow-sm">
      {/* 头部 */}
      <div className="flex items-center justify-between gap-2 border-b border-slate-200 px-4 py-3">
        <div>
          <div className="text-sm font-semibold text-slate-900">AI 营销副驾驶</div>
          <div className="text-[11px] text-slate-400">
            {identity.role === 'MERCHANT' ? 'B 端运营模式' : 'C 端导购模式'} · 会话 {sessionId}
          </div>
        </div>
        <div className="flex items-center gap-1.5">
          {sessions.length > 0 && (
            <select
              aria-label="切换历史会话"
              value={sessions.some((s) => s.sessionId === sessionId) ? sessionId : ''}
              onChange={(e) => void handleSelectSession(e.target.value)}
              className="max-w-[120px] truncate rounded-md border border-slate-200 px-2 py-1 text-xs text-slate-700"
            >
              <option value="">当前新会话</option>
              {sessions.map((s) => (
                <option key={s.sessionId} value={s.sessionId}>
                  {s.title}
                </option>
              ))}
            </select>
          )}
          <button
            type="button"
            onClick={startNewSession}
            className="rounded-md border border-slate-200 px-2 py-1 text-xs text-slate-600 hover:bg-slate-50"
          >
            新会话
          </button>
        </div>
      </div>

      {/* 快捷提问胶囊 */}
      <div className="flex flex-wrap gap-1.5 border-b border-slate-100 bg-slate-50/60 px-3 py-2">
        {quickPrompts.map((p) => (
          <button
            key={p}
            type="button"
            disabled={streaming}
            onClick={() => void handleSend(p)}
            className="rounded-full border border-indigo-200 bg-white px-2.5 py-1 text-xs text-indigo-700 hover:bg-indigo-50 disabled:opacity-50"
          >
            {p}
          </button>
        ))}
      </div>

      {/* 消息列表 */}
      <div ref={listContainerRef} className="flex-1 space-y-3 overflow-y-auto p-4">
        {messages.length === 0 && (
          <div className="mt-10 text-center text-xs text-slate-400">
            输入自然语言即可查券、试算，高危写操作会自动弹出人工确认卡片
          </div>
        )}

        {messages.map((msg) => (
          <div
            key={msg.id}
            className={`flex flex-col ${msg.role === 'user' ? 'items-end' : 'items-start'}`}
          >
            <div
              className={`max-w-[92%] rounded-2xl px-3.5 py-2.5 text-sm leading-relaxed ${
                msg.role === 'user'
                  ? 'bg-indigo-600 text-white'
                  : 'border border-slate-200 bg-slate-50 text-slate-800'
              }`}
            >
              {msg.thinking && (
                <div className="mb-1 text-xs italic text-slate-400">{msg.thinking}</div>
              )}

              {/* 工具调用状态徽章 */}
              {msg.toolCalls && msg.toolCalls.length > 0 && (
                <div className="mb-2 flex flex-wrap gap-1.5">
                  {msg.toolCalls.map((tc, idx) => (
                    <span
                      key={`${tc.toolName}-${idx}`}
                      className={`inline-flex items-center gap-1 rounded-md px-2 py-0.5 text-[11px] font-medium ${
                        tc.status === 'rejected'
                          ? 'bg-red-100 text-red-700'
                          : tc.status === 'pending_confirm'
                            ? 'bg-amber-100 text-amber-800'
                            : 'bg-indigo-100 text-indigo-700'
                      }`}
                    >
                      ⚙ {tc.toolName}
                      {tc.status === 'running' && ' · 执行中'}
                      {tc.status === 'completed' && ` · ${tc.durationMs ?? 0}ms`}
                      {tc.status === 'pending_confirm' && ' · 待人工确认'}
                      {tc.status === 'rejected' && ' · 已拦截'}
                    </span>
                  ))}
                </div>
              )}

              {/* 正文：用户消息纯文本，AI 回复支持 Markdown 标题/加粗/列表/表格渲染 */}
              {msg.content &&
                (msg.role === 'user' ? (
                  <div className="whitespace-pre-wrap break-words">{msg.content}</div>
                ) : (
                  <div className="space-y-2 break-words text-sm leading-relaxed">
                    <ReactMarkdown
                      remarkPlugins={[remarkGfm]}
                      components={{
                        h1: ({ children }) => <h1 className="text-base font-bold text-slate-900">{children}</h1>,
                        h2: ({ children }) => <h2 className="text-sm font-bold text-slate-900">{children}</h2>,
                        h3: ({ children }) => <h3 className="text-sm font-semibold text-slate-900">{children}</h3>,
                        p: ({ children }) => <p className="whitespace-pre-wrap">{children}</p>,
                        ul: ({ children }) => <ul className="list-disc space-y-1 pl-4">{children}</ul>,
                        ol: ({ children }) => <ol className="list-decimal space-y-1 pl-4">{children}</ol>,
                        code: ({ children }) => (
                          <code className="rounded bg-slate-200/70 px-1 py-0.5 font-mono text-xs text-slate-800">
                            {children}
                          </code>
                        ),
                        table: ({ children }) => (
                          <div className="my-2 overflow-x-auto rounded-lg border border-slate-200 bg-white">
                            <table className="min-w-full border-collapse text-left text-xs">{children}</table>
                          </div>
                        ),
                        thead: ({ children }) => <thead className="bg-slate-100 text-slate-700">{children}</thead>,
                        th: ({ children }) => (
                          <th className="whitespace-nowrap border-b border-slate-200 px-2.5 py-1.5 font-semibold">
                            {children}
                          </th>
                        ),
                        td: ({ children }) => (
                          <td className="border-b border-slate-100 px-2.5 py-1.5 text-slate-700">{children}</td>
                        ),
                      }}
                    >
                      {msg.content}
                    </ReactMarkdown>
                  </div>
                ))}

              {/* 错误提示 */}
              {msg.error && (
                <div className="mt-2 rounded-lg border border-red-200 bg-red-50 px-2.5 py-1.5 text-xs text-red-700">
                  {msg.error}
                </div>
              )}

              {/* HITL 人工确认卡片 */}
              {msg.confirmCards &&
                msg.confirmCards.map((card) => (
                  <div
                    key={card.actionId}
                    data-testid={`confirm-card-${card.actionId}`}
                    className="mt-2.5 rounded-xl border border-amber-300 bg-amber-50/90 p-3 text-xs text-slate-800"
                  >
                    <div className="flex items-center justify-between">
                      <span className="font-semibold text-amber-900">高危写操作 · 人工确认</span>
                      <span className="rounded bg-white px-1.5 py-0.5 font-mono text-[10px] text-amber-800">
                        {card.status}
                      </span>
                    </div>
                    <p className="mt-1.5 text-sm font-medium text-slate-900">{card.summaryText}</p>
                    <pre className="mt-1.5 overflow-x-auto rounded bg-white/80 p-2 font-mono text-[11px] text-slate-600">
                      {JSON.stringify(card.arguments, null, 2)}
                    </pre>

                    {card.status === 'PENDING' ? (
                      <div className="mt-2.5 flex gap-2">
                        <button
                          type="button"
                          disabled={actionBusyId === card.actionId}
                          onClick={() => void handleConfirm(card)}
                          className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-500 disabled:opacity-50"
                        >
                          {actionBusyId === card.actionId ? '执行中...' : '确认执行'}
                        </button>
                        <button
                          type="button"
                          disabled={actionBusyId === card.actionId}
                          onClick={() => void handleReject(card)}
                          className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-xs font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50"
                        >
                          取消
                        </button>
                      </div>
                    ) : (
                      card.resultMessage && (
                        <div className="mt-2 font-medium text-slate-700">{card.resultMessage}</div>
                      )
                    )}
                  </div>
                ))}

              {/* 耗时元数据 */}
              {msg.meta && (
                <div className="mt-1.5 text-[10px] text-slate-400">
                  {msg.meta.model} · 首包 {msg.meta.firstTokenMs}ms · 总耗时 {msg.meta.totalMs}ms
                </div>
              )}
            </div>
          </div>
        ))}
      </div>

      {/* 输入区 */}
      <form
        onSubmit={(e) => {
          e.preventDefault()
          void handleSend()
        }}
        className="border-t border-slate-200 p-3"
      >
        <div className="flex gap-2">
          <input
            type="text"
            value={input}
            onChange={(e) => setInput(e.target.value)}
            placeholder="输入问题或指令，例如：给某券补 50 库存..."
            className="flex-1 rounded-lg border border-slate-300 px-3 py-2 text-sm focus:border-indigo-500 focus:outline-none"
          />
          {streaming ? (
            <button
              type="button"
              onClick={() => abortRef.current?.abort()}
              className="rounded-lg bg-red-500 px-4 py-2 text-sm font-medium text-white hover:bg-red-600"
            >
              停止
            </button>
          ) : (
            <button
              type="submit"
              disabled={!input.trim()}
              className="rounded-lg bg-indigo-600 px-4 py-2 text-sm font-medium text-white hover:bg-indigo-500 disabled:bg-slate-300"
            >
              发送
            </button>
          )}
        </div>
      </form>
    </aside>
  )
}
