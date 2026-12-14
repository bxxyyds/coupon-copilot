import { useEffect, useState } from 'react'
import { fetchMerchantTemplates } from '../api/couponApi'
import type { CouponTemplate, Identity } from '../types/api'

interface MerchantPanelProps {
  identity: Identity
  refreshTick: number
  onQuickAsk: (prompt: string) => void
}

const TYPE_LABELS: Record<number, string> = {
  0: '立减券',
  1: '满减券',
  2: '折扣券',
}

export function MerchantPanel({ identity, refreshTick, onQuickAsk }: MerchantPanelProps) {
  const [templates, setTemplates] = useState<CouponTemplate[]>([])
  const [lowStockOnly, setLowStockOnly] = useState(false)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const [copiedId, setCopiedId] = useState<string | null>(null)

  const loadData = async () => {
    setLoading(true)
    setError(null)
    try {
      const page = await fetchMerchantTemplates(identity, { lowStockOnly })
      setTemplates(page.records || [])
    } catch (err) {
      setError(err instanceof Error ? err.message : '加载模板列表失败')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void loadData()
  }, [identity.role, identity.shopId, identity.userId, lowStockOnly, refreshTick])

  const copyId = async (id: string) => {
    try {
      await navigator.clipboard.writeText(id)
      setCopiedId(id)
      setTimeout(() => setCopiedId(null), 1500)
    } catch {
      // 忽略剪贴板权限拒绝
    }
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
        <div>
          <h2 className="text-base font-semibold text-slate-900">
            商家优惠券模板看板（店铺 {identity.shopId || '-'}）
          </h2>
          <p className="text-xs text-slate-500">
            库存 &lt; 100 自动标红预警；右侧 AI 确认补库存/建券/下线后本列表自动实时刷新
          </p>
        </div>

        <div className="flex items-center gap-3">
          <label className="flex cursor-pointer items-center gap-1.5 text-sm text-slate-700">
            <input
              type="checkbox"
              checked={lowStockOnly}
              onChange={(e) => setLowStockOnly(e.target.checked)}
              className="h-4 w-4 rounded border-slate-300 text-indigo-600 focus:ring-indigo-500"
            />
            仅看低库存 (&lt;100)
          </label>
          <button
            type="button"
            onClick={() => void loadData()}
            disabled={loading}
            className="rounded-lg border border-slate-300 bg-white px-3 py-1.5 text-sm font-medium text-slate-700 hover:bg-slate-50 disabled:opacity-50"
          >
            {loading ? '刷新中...' : '刷新列表'}
          </button>
        </div>
      </div>

      {error && (
        <div className="rounded-xl border border-red-200 bg-red-50 p-3 text-sm text-red-700">
          加载失败：{error}（请确认 coupon-core :8081 已启动）
        </div>
      )}

      <div className="overflow-hidden rounded-xl border border-slate-200 bg-white shadow-sm">
        {templates.length === 0 && !loading ? (
          <div className="p-10 text-center text-sm text-slate-500">
            暂无符合条件的优惠券模板
          </div>
        ) : (
          <div className="divide-y divide-slate-100">
            {templates.map((tpl) => {
              const isLowStock = tpl.status === 0 && tpl.stock < 100
              return (
                <div
                  key={tpl.id}
                  className="flex flex-wrap items-center justify-between gap-4 p-4 hover:bg-slate-50/70"
                >
                  <div className="min-w-0 flex-1 space-y-1">
                    <div className="flex flex-wrap items-center gap-2">
                      <span className="font-semibold text-slate-900">{tpl.name}</span>
                      <span className="rounded-full bg-indigo-50 px-2 py-0.5 text-xs font-medium text-indigo-700">
                        {TYPE_LABELS[tpl.type] ?? `类型${tpl.type}`}
                      </span>
                      <span
                        className={`rounded-full px-2 py-0.5 text-xs font-medium ${
                          tpl.status === 0
                            ? 'bg-emerald-50 text-emerald-700'
                            : 'bg-slate-100 text-slate-500'
                        }`}
                      >
                        {tpl.status === 0 ? '生效中' : '已结束'}
                      </span>
                      {isLowStock && (
                        <span className="rounded-full bg-red-100 px-2 py-0.5 text-xs font-semibold text-red-700">
                          低库存预警
                        </span>
                      )}
                    </div>
                    <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-slate-500">
                      <span>
                        模板ID: <code className="font-mono text-slate-700">{tpl.id}</code>
                        <button
                          type="button"
                          onClick={() => void copyId(tpl.id)}
                          className="ml-1.5 text-indigo-600 hover:underline"
                        >
                          {copiedId === tpl.id ? '已复制' : '复制'}
                        </button>
                      </span>
                      <span>规则: {tpl.consumeRule}</span>
                      <span>
                        有效期: {tpl.validStartTime} ~ {tpl.validEndTime}
                      </span>
                    </div>
                  </div>

                  <div className="flex items-center gap-4">
                    <div className="text-right">
                      <div className="text-xs text-slate-400">剩余库存</div>
                      <div
                        data-testid={`stock-${tpl.id}`}
                        className={`text-xl font-bold tabular-nums ${
                          isLowStock ? 'text-red-600' : 'text-slate-900'
                        }`}
                      >
                        {tpl.stock}
                      </div>
                    </div>
                    {tpl.status === 0 && (
                      <button
                        type="button"
                        onClick={() => onQuickAsk(`帮我给模板 ${tpl.id} 增发 50 张库存`)}
                        className="rounded-lg bg-indigo-50 px-3 py-1.5 text-xs font-medium text-indigo-700 hover:bg-indigo-100"
                      >
                        让 AI 补 50 库存
                      </button>
                    )}
                  </div>
                </div>
              )
            })}
          </div>
        )}
      </div>
    </div>
  )
}
