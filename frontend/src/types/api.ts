export type UserRole = 'MERCHANT' | 'CUSTOMER'

export interface Identity {
  role: UserRole
  userId: string
  shopId: string
}

export interface ApiResult<T> {
  code: string
  message: string
  data: T
  traceId?: string
}

export interface PageResp<T> {
  current: number
  size: number
  total: number
  records: T[]
}

export interface CouponTemplate {
  id: string
  shopId: string
  name: string
  source: number
  target: number
  goodsCode?: string | null
  type: number
  validStartTime: string
  validEndTime: string
  stock: number
  receiveRule: string
  consumeRule: string
  status: number
}

export interface UserCoupon {
  id: string
  userId: string
  shopId: string
  couponTemplateId: string
  couponName?: string
  type?: number
  consumeRule?: string
  receiveCount: number
  validStartTime: string
  validEndTime: string
  status: number
}

export interface CartItemInput {
  goodsCode: string
  name: string
  unitPrice: number
  quantity: number
  selected: boolean
}

export interface CouponCalcOption {
  userCouponId: string
  couponTemplateId: string
  couponName: string
  discountAmount?: number
  payAmount?: number
  unavailableReason?: string
  shortfallAmount?: number
}

export interface CouponCalculateResp {
  orderTotalAmount: number
  bestCoupon?: CouponCalcOption | null
  available: CouponCalcOption[]
  unavailable: CouponCalcOption[]
}

export interface ConfirmCardData {
  actionId: string
  toolName: string
  arguments: Record<string, unknown>
  summaryText: string
  status: 'PENDING' | 'EXECUTING' | 'EXECUTED' | 'FAILED' | 'REJECTED' | 'EXPIRED'
  expireTime?: string
  resultMessage?: string
}

export interface ToolCallBadge {
  toolName: string
  status: 'running' | 'completed' | 'rejected' | 'pending_confirm'
  durationMs?: number
  arguments?: string
}

export interface ChatSessionItem {
  sessionId: string
  roleType: string
  title: string
  createTime?: string
  updateTime?: string
}

export interface ChatMessageItem {
  id: string
  role: 'user' | 'assistant'
  content: string
  toolCalls?: ToolCallBadge[]
  confirmCards?: ConfirmCardData[]
  thinking?: string
  error?: string
  meta?: {
    model?: string
    firstTokenMs?: number
    totalMs?: number
    traceId?: string
  }
}

export interface ActionConfirmResp {
  actionId: string
  toolName: string
  status: ConfirmCardData['status']
  summaryText: string
  duplicate: boolean
  result?: {
    code?: string
    message?: string
    data?: unknown
  }
}
