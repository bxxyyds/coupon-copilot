import { useEffect, useRef, useState } from 'react'
import {
  calculateBestCoupon,
  fetchMyCoupons,
  redeemCoupon,
  searchCustomerCoupons,
} from '../api/couponApi'
import type {
  CartItemInput,
  CouponCalculateResp,
  CouponTemplate,
  Identity,
  UserCoupon,
} from '../types/api'

interface CustomerPanelProps {
  identity: Identity
  refreshTick: number
}

const DEFAULT_CART: CartItemInput[] = [
  { goodsCode: 'SKU-001', name: '无线降噪耳机', unitPrice: 150, quantity: 1, selected: true },
  { goodsCode: 'SKU-002', name: '机械键盘', unitPrice: 120, quantity: 1, selected: true },
  { goodsCode: 'SKU-003', name: '手机快充头', unitPrice: 59, quantity: 1, selected: false },
]

const USER_COUPON_STATUS: Record<number, string> = {
  0: '未使用',
  1: '锁定中',
  2: '已使用',
  3: '已过期',
  4: '已撤回',
}

export function CustomerPanel({ identity, refreshTick }: CustomerPanelProps) {
  const submitting = useRef(new Set<string>())
  const [keyword, setKeyword] = useState('')
  const [coupons, setCoupons] = useState<CouponTemplate[]>([])
  const [wallet, setWallet] = useState<UserCoupon[]>([])
  const [cart, setCart] = useState<CartItemInput[]>(DEFAULT_CART)
  const [calcResp, setCalcResp] = useState<CouponCalculateResp | null>(null)
  const [loading, setLoading] = useState(false)
  const [notice, setNotice] = useState<string | null>(null)
  const [error, setError] = useState<string | null>(null)

  const loadAll = async () => {
    setLoading(true)
    setError(null)
    try {
      const [searchPage, walletPage] = await Promise.all([
        searchCustomerCoupons(identity, keyword),
        fetchMyCoupons(identity),
      ])
      setCoupons(searchPage.records || [])
      setWallet(walletPage.records || [])
    } catch (err) {
      setError(err instanceof Error ? err.message : '加载买家数据失败')
    } finally {
      setLoading(false)
    }
  }

  useEffect(() => {
    void loadAll()
  }, [identity.role, identity.userId, refreshTick])

  const handleRedeem = async (tpl: CouponTemplate) => {
    const operation = ['coupon-redeem', identity.userId, tpl.shopId, tpl.id].join(':')
    if (submitting.current.has(operation)) return
    submitting.current.add(operation)
    setNotice(null)
    setError(null)
    try {
      // 响应丢失或刷新页面后仍能重试同一次领取。收到成功响应后才结束本次操作。
      const key = sessionStorage.getItem(operation) ?? crypto.randomUUID()
      sessionStorage.setItem(operation, key)
      const receipt = await redeemCoupon(identity, tpl.shopId, tpl.id, key)
      if (receipt.status === 'UNKNOWN') {
        setNotice(`「${tpl.name}」领取结果待核对，请先查看卡包，勿重复提交。申请号 ${receipt.msgId}`)
      } else {
        sessionStorage.removeItem(operation)
        setNotice(`「${tpl.name}」领取请求已受理，请稍后刷新卡包查看。`)
      }
      await loadAll()
    } catch (err) {
      setError(err instanceof Error ? err.message : '领券失败')
    } finally {
      submitting.current.delete(operation)
    }
  }

  const handleCalculate = async () => {
    setError(null)
    const selected = cart
      .filter((item) => item.selected)
      .map(({ goodsCode, unitPrice, quantity }) => ({ goodsCode, unitPrice, quantity }))
    if (selected.length === 0) {
      setError('请至少勾选 1 件商品再试算')
      return
    }
    try {
      const resp = await calculateBestCoupon(identity, selected)
      setCalcResp(resp)
    } catch (err) {
      setError(err instanceof Error ? err.message : '试算失败')
    }
  }

  return (
    <div className="space-y-4">
      {notice && (
        <div className="rounded-xl border border-emerald-200 bg-emerald-50 p-3 text-sm text-emerald-800">
          {notice}
        </div>
      )}
      {error && (
        <div className="rounded-xl border border-red-200 bg-red-50 p-3 text-sm text-red-700">
          {error}
        </div>
      )}

      {/* 搜券与领券 */}
      <section className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
        <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
          <h2 className="text-base font-semibold text-slate-900">领券中心（生效中）</h2>
          <div className="flex gap-2">
            <input
              type="text"
              value={keyword}
              onChange={(e) => setKeyword(e.target.value)}
              placeholder="按券名称搜索..."
              className="rounded-lg border border-slate-300 px-3 py-1.5 text-sm focus:border-indigo-500 focus:outline-none"
            />
            <button
              type="button"
              onClick={() => void loadAll()}
              disabled={loading}
              className="rounded-lg bg-slate-900 px-3 py-1.5 text-sm font-medium text-white hover:bg-slate-800 disabled:opacity-50"
            >
              搜索
            </button>
          </div>
        </div>

        <div className="grid gap-3 sm:grid-cols-2">
          {coupons.length === 0 ? (
            <div className="col-span-2 py-6 text-center text-sm text-slate-500">暂无可领优惠券</div>
          ) : (
            coupons.map((tpl) => (
              <div
                key={tpl.id}
                className="flex items-center justify-between rounded-lg border border-slate-200 p-3"
              >
                <div className="min-w-0 pr-2">
                  <div className="truncate font-medium text-slate-900">{tpl.name}</div>
                  <div className="text-xs text-slate-500">
                    店铺 {tpl.shopId} · 剩余 {tpl.stock} 张
                  </div>
                </div>
                <button
                  type="button"
                  onClick={() => void handleRedeem(tpl)}
                  disabled={tpl.stock <= 0}
                  className="shrink-0 rounded-lg bg-indigo-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-indigo-500 disabled:bg-slate-300"
                >
                  立即领券
                </button>
              </div>
            ))
          )}
        </div>
      </section>

      {/* 我的卡包 */}
      <section className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
        <div className="mb-2 flex items-center justify-between">
          <h2 className="text-base font-semibold text-slate-900">
            我的卡包（用户 {identity.userId}，共 {wallet.length} 张）
          </h2>
        </div>
        {wallet.length === 0 ? (
          <div className="py-4 text-center text-sm text-slate-500">卡包为空，请先领取优惠券</div>
        ) : (
          <div className="divide-y divide-slate-100">
            {wallet.map((item) => (
              <div key={item.id} className="flex items-center justify-between py-2.5 text-sm">
                <div>
                  <span className="font-medium text-slate-900">
                    {item.couponName || `模板 ${item.couponTemplateId}`}
                  </span>
                  <span className="ml-2 text-xs text-slate-500">
                    店铺 {item.shopId} · 到期 {item.validEndTime}
                  </span>
                </div>
                <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-xs font-medium text-slate-700">
                  {USER_COUPON_STATUS[item.status] ?? `状态${item.status}`}
                </span>
              </div>
            ))}
          </div>
        )}
      </section>

      {/* 模拟购物车试算 */}
      <section className="rounded-xl border border-slate-200 bg-white p-4 shadow-sm">
        <div className="mb-3 flex items-center justify-between">
          <h2 className="text-base font-semibold text-slate-900">模拟购物车最优优惠试算</h2>
          <button
            type="button"
            onClick={() => void handleCalculate()}
            className="rounded-lg bg-emerald-600 px-3 py-1.5 text-xs font-medium text-white hover:bg-emerald-500"
          >
            计算最优券
          </button>
        </div>

        <div className="space-y-2">
          {cart.map((item, idx) => (
            <label
              key={item.goodsCode}
              className="flex cursor-pointer items-center justify-between rounded-lg border border-slate-100 px-3 py-2 text-sm hover:bg-slate-50"
            >
              <span className="flex items-center gap-2">
                <input
                  type="checkbox"
                  checked={item.selected}
                  onChange={(e) => {
                    const next = [...cart]
                    next[idx] = { ...item, selected: e.target.checked }
                    setCart(next)
                  }}
                />
                <span>{item.name}</span>
                <code className="text-xs text-slate-400">{item.goodsCode}</code>
              </span>
              <span className="font-medium text-slate-700">
                ¥{item.unitPrice} × {item.quantity}
              </span>
            </label>
          ))}
        </div>

        {calcResp && (
          <div className="mt-3 rounded-lg bg-slate-50 p-3 text-xs text-slate-700">
            <div className="font-semibold text-slate-900">
              订单总额：¥{calcResp.orderTotalAmount}
              {calcResp.bestCoupon ? (
                <span className="ml-2 text-emerald-700">
                  最优推荐：{calcResp.bestCoupon.couponName}（省 ¥{calcResp.bestCoupon.discountAmount}，实付 ¥
                  {calcResp.bestCoupon.payAmount}）
                </span>
              ) : (
                <span className="ml-2 text-amber-700">当前无可用优惠券</span>
              )}
            </div>
            {calcResp.unavailable.length > 0 && (
              <div className="mt-1.5 text-slate-500">
                不可用券：
                {calcResp.unavailable
                  .map((u) => `${u.couponName}(${u.unavailableReason})`)
                  .join('；')}
              </div>
            )}
          </div>
        )}
      </section>
    </div>
  )
}
