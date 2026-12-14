import { useState } from 'react'
import { AiSidebar } from './components/AiSidebar'
import { CustomerPanel } from './components/CustomerPanel'
import { MerchantPanel } from './components/MerchantPanel'
import type { Identity, UserRole } from './types/api'

export default function App() {
  const [identity, setIdentity] = useState<Identity>({
    role: 'MERCHANT',
    shopId: '1001',
    userId: '2001',
  })
  const [refreshTick, setRefreshTick] = useState(0)
  const [quickPrompt, setQuickPrompt] = useState<{ text: string; seq: number } | null>(null)

  const switchRole = (role: UserRole) => {
    if (role === 'MERCHANT') {
      setIdentity({ role: 'MERCHANT', shopId: '1001', userId: '2001' })
    } else {
      setIdentity({ role: 'CUSTOMER', shopId: '', userId: '3001' })
    }
  }

  return (
    <div className="min-h-screen bg-slate-100">
      {/* 顶部全局身份切换栏 */}
      <header className="sticky top-0 z-10 border-b border-slate-200 bg-white/95 backdrop-blur">
        <div className="mx-auto flex max-w-7xl flex-wrap items-center justify-between gap-3 px-4 py-3">
          <div className="flex items-center gap-2.5">
            <span className="flex h-8 w-8 items-center justify-center rounded-lg bg-indigo-600 text-sm font-bold text-white">
              CC
            </span>
            <div>
              <h1 className="text-base font-bold text-slate-900">coupon-copilot</h1>
              <p className="text-[11px] text-slate-500">高并发卡券中台 · Agentic AI 副驾驶</p>
            </div>
          </div>

          <div className="flex flex-wrap items-center gap-3">
            <div className="inline-flex rounded-lg bg-slate-100 p-1 text-xs font-medium">
              <button
                type="button"
                onClick={() => switchRole('MERCHANT')}
                className={`rounded-md px-3 py-1.5 transition ${
                  identity.role === 'MERCHANT'
                    ? 'bg-white text-indigo-700 shadow-sm'
                    : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                B 端商家视角
              </button>
              <button
                type="button"
                onClick={() => switchRole('CUSTOMER')}
                className={`rounded-md px-3 py-1.5 transition ${
                  identity.role === 'CUSTOMER'
                    ? 'bg-white text-indigo-700 shadow-sm'
                    : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                C 端买家视角
              </button>
            </div>

            <div className="flex items-center gap-2 text-xs text-slate-600">
              {identity.role === 'MERCHANT' && (
                <label className="flex items-center gap-1">
                  <span>Shop:</span>
                  <input
                    type="text"
                    value={identity.shopId}
                    onChange={(e) => setIdentity({ ...identity, shopId: e.target.value })}
                    className="w-16 rounded border border-slate-300 px-1.5 py-1 font-mono text-xs"
                  />
                </label>
              )}
              <label className="flex items-center gap-1">
                <span>User:</span>
                <input
                  type="text"
                  value={identity.userId}
                  onChange={(e) => setIdentity({ ...identity, userId: e.target.value })}
                  className="w-16 rounded border border-slate-300 px-1.5 py-1 font-mono text-xs"
                />
              </label>
            </div>
          </div>
        </div>
      </header>

      {/* 左业务 + 右 AI 侧边栏 */}
      <main className="mx-auto grid max-w-7xl grid-cols-1 gap-4 p-4 lg:grid-cols-12">
        <section className="lg:col-span-7">
          {identity.role === 'MERCHANT' ? (
            <MerchantPanel
              identity={identity}
              refreshTick={refreshTick}
              onQuickAsk={(text) => setQuickPrompt({ text, seq: Date.now() })}
            />
          ) : (
            <CustomerPanel identity={identity} refreshTick={refreshTick} />
          )}
        </section>

        <section className="lg:col-span-5">
          <AiSidebar
            identity={identity}
            externalPrompt={quickPrompt}
            onActionConfirmed={() => setRefreshTick((t) => t + 1)}
          />
        </section>
      </main>
    </div>
  )
}
