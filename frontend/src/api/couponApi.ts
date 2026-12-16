import type {
  CouponCalculateResp,
  CouponRedeemResp,
  CouponTemplate,
  Identity,
  PageResp,
  UserCoupon,
} from '../types/api'
import { requestJson } from './http'

export function fetchMerchantTemplates(
  identity: Identity,
  params: { lowStockOnly?: boolean; current?: number; size?: number } = {},
) {
  const qs = new URLSearchParams({
    current: String(params.current ?? 1),
    size: String(params.size ?? 20),
  })
  if (params.lowStockOnly) {
    qs.set('maxStock', '100')
    qs.set('status', '0')
  }
  return requestJson<PageResp<CouponTemplate>>(
    `/api/coupon/admin/template/page?${qs.toString()}`,
    identity,
  )
}

export function searchCustomerCoupons(identity: Identity, keyword = '') {
  const qs = new URLSearchParams({ current: '1', size: '20' })
  if (keyword.trim()) {
    qs.set('name', keyword.trim())
  }
  return requestJson<PageResp<CouponTemplate>>(`/api/coupon/search?${qs.toString()}`, identity)
}

export function redeemCoupon(identity: Identity, shopId: string, templateId: string, key: string) {
  // 19 位雪花 ID 严禁转 JS Number()，直接按字符串传给 Jackson 反序列化为 Java Long 防精度丢失
  return requestJson<CouponRedeemResp>('/api/coupon/redeem', identity, {
    method: 'POST',
    headers: { 'X-Idempotent-Key': key },
    body: JSON.stringify({ shopId, templateId }),
  })
}

export function fetchMyCoupons(identity: Identity) {
  return requestJson<PageResp<UserCoupon>>('/api/coupon/user-coupons?current=1&size=20', identity)
}

export function calculateBestCoupon(
  identity: Identity,
  items: Array<{ goodsCode: string; unitPrice: number; quantity: number }>,
) {
  return requestJson<CouponCalculateResp>('/api/coupon/settlement/calculate', identity, {
    method: 'POST',
    body: JSON.stringify({ items }),
  })
}
