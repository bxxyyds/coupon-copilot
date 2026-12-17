CREATE DATABASE IF NOT EXISTS coupon_copilot
    DEFAULT CHARACTER SET utf8mb4
    COLLATE utf8mb4_unicode_ci;

USE coupon_copilot;

-- 1. 优惠券模板表（未来按 shop_id 分片）
CREATE TABLE IF NOT EXISTS t_coupon_template (
    id               BIGINT       NOT NULL COMMENT '雪花算法主键ID',
    shop_id          BIGINT       NOT NULL COMMENT '店铺ID（分片键，平台券固定0）',
    name             VARCHAR(128) NOT NULL COMMENT '优惠券名称',
    source           TINYINT      NOT NULL DEFAULT 0 COMMENT '来源：0店铺券 1平台券',
    target           TINYINT      NOT NULL DEFAULT 1 COMMENT '适用对象：0指定商品 1全店通用',
    goods_code       VARCHAR(64)  NULL     COMMENT '商品编码（全店通用为空）',
    type             TINYINT      NOT NULL COMMENT '类型：0立减 1满减 2折扣',
    valid_start_time DATETIME     NOT NULL COMMENT '生效开始时间',
    valid_end_time   DATETIME     NOT NULL COMMENT '生效结束时间',
    stock            INT          NOT NULL COMMENT '剩余发行库存',
    receive_rule     JSON         NOT NULL COMMENT '领取规则JSON，如 {"limitPerPerson":2}',
    consume_rule     JSON         NOT NULL COMMENT '使用规则JSON，如 {"termsOfUse":200,"maximumDiscountAmount":30,"discountRate":0.85}',
    status           TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0生效中 1已结束',
    del_flag         TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常 1删除',
    create_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_shop_status (shop_id, status, valid_end_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='优惠券模板表';

-- 2. 用户领券表（未来按 user_id 分片）
CREATE TABLE IF NOT EXISTS t_user_coupon (
    id                 BIGINT   NOT NULL COMMENT '雪花算法主键ID',
    user_id            BIGINT   NOT NULL COMMENT '用户ID（分片键）',
    shop_id            BIGINT   NOT NULL COMMENT '店铺ID',
    coupon_template_id BIGINT   NOT NULL COMMENT '优惠券模板ID',
    receive_count      INT      NOT NULL COMMENT '用户领取该模板的第N张',
    receive_time       DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '领取时间',
    valid_start_time   DATETIME NOT NULL COMMENT '有效期开始时间',
    valid_end_time     DATETIME NOT NULL COMMENT '有效期结束时间',
    use_time           DATETIME NULL     COMMENT '核销时间',
    source             TINYINT  NOT NULL DEFAULT 0 COMMENT '来源：0主动领券 1批量发券',
    status             TINYINT  NOT NULL DEFAULT 0 COMMENT '状态：0未使用 1锁定中 2已使用 3已过期 4已撤回',
    create_time        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time        DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_user_tpl_cnt (user_id, coupon_template_id, receive_count),
    KEY idx_user_status (user_id, status, valid_end_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='用户领券表';

-- 3. 优惠券锁定与核销结算单表
CREATE TABLE IF NOT EXISTS t_coupon_settlement (
    id                 BIGINT        NOT NULL COMMENT '雪花算法主键ID',
    order_id           VARCHAR(64)   NOT NULL COMMENT '业务订单号（防重唯一键）',
    user_id            BIGINT        NOT NULL COMMENT '用户ID',
    user_coupon_id     BIGINT        NOT NULL COMMENT '用户优惠券ID',
    coupon_template_id BIGINT        NOT NULL COMMENT '优惠券模板ID',
    original_amount    DECIMAL(10,2) NOT NULL COMMENT '订单原价',
    discount_amount    DECIMAL(10,2) NOT NULL COMMENT '优惠金额',
    pay_amount         DECIMAL(10,2) NOT NULL COMMENT '实付金额',
    status             TINYINT       NOT NULL DEFAULT 0 COMMENT '状态：0锁定中 1已核销 2已退款',
    create_time        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time        DATETIME      NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_order_id (order_id),
    KEY idx_user_coupon (user_id, user_coupon_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='优惠券结算单表';

-- 4. AI 高危写操作人工确认状态机表（Step 16 引入）
CREATE TABLE IF NOT EXISTS t_ai_action_confirm (
    id             BIGINT       NOT NULL COMMENT '雪花算法主键ID',
    session_id     VARCHAR(64)  NOT NULL COMMENT '会话ID',
    user_id        BIGINT       NOT NULL COMMENT '发起用户ID',
    shop_id        BIGINT       NULL     COMMENT '店铺ID（商家操作必填，买家操作为空）',
    role_type      VARCHAR(16)  NOT NULL COMMENT '角色：MERCHANT / CUSTOMER',
    tool_name      VARCHAR(64)  NOT NULL COMMENT '目标写工具名',
    arguments_json JSON         NOT NULL COMMENT '落库待执行工具参数JSON（防参数漂移）',
    summary_text   VARCHAR(512) NOT NULL COMMENT '展示给用户核对的中文摘要',
    idempotent_key VARCHAR(64)  NOT NULL COMMENT '下游透传幂等键',
    status         VARCHAR(16)  NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING/EXECUTING/EXECUTED/FAILED/REJECTED/EXPIRED',
    result_json    JSON         NULL     COMMENT '执行结果JSON',
    expire_time    DATETIME     NOT NULL COMMENT '确认卡片过期时间',
    create_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_idempotent_key (idempotent_key),
    KEY idx_user_session (user_id, session_id, status),
    KEY idx_status_expire (status, expire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI高危写操作人工确认表';

-- 5. AI 对话会话表（Step 17 引入，rolling_summary / summary_msg_id 预留给 Step 43）
CREATE TABLE IF NOT EXISTS t_chat_session (
    id              VARCHAR(64)  NOT NULL COMMENT '会话ID',
    user_id         BIGINT       NOT NULL COMMENT '用户ID',
    role_type       VARCHAR(16)  NOT NULL COMMENT '角色：MERCHANT / CUSTOMER',
    title           VARCHAR(128) NOT NULL DEFAULT '新对话' COMMENT '会话标题',
    rolling_summary TEXT         NULL     COMMENT '滚动摘要（Step 43 启用）',
    summary_msg_id  BIGINT       NULL     COMMENT '摘要覆盖到的最大消息ID',
    create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_user_role_update (user_id, role_type, update_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI对话会话表';

-- 6. AI 对话历史消息表（Step 17 引入，citations_json 预留给 Step 22）
CREATE TABLE IF NOT EXISTS t_chat_message (
    id              BIGINT      NOT NULL COMMENT '雪花算法主键ID',
    session_id      VARCHAR(64) NOT NULL COMMENT '所属会话ID',
    role            VARCHAR(16) NOT NULL COMMENT '消息角色：user / assistant / tool',
    content         TEXT        NOT NULL COMMENT '消息正文',
    citations_json  JSON        NULL     COMMENT '知识库引用JSON（Step 22 启用）',
    tool_calls_json JSON        NULL     COMMENT '工具调用记录JSON',
    create_time     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    KEY idx_session_id (session_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI对话历史消息表';

-- 7. 知识库文档管理与 SHA-256 增量去重表（Step 21 引入）
CREATE TABLE IF NOT EXISTS t_kb_document (
    id           BIGINT       NOT NULL COMMENT '雪花算法主键ID',
    doc_name     VARCHAR(128) NOT NULL COMMENT '文档名称',
    doc_type     VARCHAR(32)  NOT NULL DEFAULT 'markdown' COMMENT '文档类型：markdown / text',
    chunk_count  INT          NOT NULL DEFAULT 0 COMMENT '分块数量',
    content_hash VARCHAR(64)  NOT NULL COMMENT '文件内容SHA-256摘要（防重复入库）',
    status       TINYINT      NOT NULL DEFAULT 0 COMMENT '状态：0处理中 1就绪 2失败',
    create_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    update_time  DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_content_hash (content_hash),
    KEY idx_status_create (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='知识库文档表';

-- 8. AI 全链路执行观测表（Step 24 引入）
CREATE TABLE IF NOT EXISTS t_ai_trace_log (
    trace_id          VARCHAR(64)  NOT NULL COMMENT '全链路TraceId主键',
    session_id        VARCHAR(64)  NULL     COMMENT '所属会话ID',
    user_id           BIGINT       NULL     COMMENT '用户ID',
    raw_query         TEXT         NULL     COMMENT '用户原始提问',
    rewrite_query     TEXT         NULL     COMMENT '多轮改写后的检索问题',
    intent            VARCHAR(16)  NULL     COMMENT '命中意图：CHAT / QA / ACTION',
    rag_hits_json     JSON         NULL     COMMENT '知识库召回片段与分数JSON',
    mcp_calls_json    JSON         NULL     COMMENT '工具调用记录JSON',
    model_name        VARCHAR(64)  NULL     COMMENT '实际执行的模型名称',
    first_token_ms    INT          NULL     COMMENT '首包耗时（毫秒）',
    total_ms          INT          NULL     COMMENT '总耗时（毫秒）',
    prompt_tokens     INT          NOT NULL DEFAULT 0 COMMENT '输入Token数',
    completion_tokens INT          NOT NULL DEFAULT 0 COMMENT '输出Token数',
    status            VARCHAR(16)  NOT NULL DEFAULT 'SUCCESS' COMMENT '执行状态：SUCCESS / ERROR / CANCELLED',
    error_msg         VARCHAR(512) NULL     COMMENT '错误信息',
    create_time       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (trace_id),
    KEY idx_session_create (session_id, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI全链路执行观测表';

-- Step 36 定时消息投递。每个模板或用户券只登记一次，扫描不跨业务分片。
CREATE TABLE IF NOT EXISTS t_coupon_delay_task (
    tag             VARCHAR(24) NOT NULL,
    business_id     BIGINT NOT NULL COMMENT '模板或用户券 ID',
    shard_id        BIGINT NOT NULL COMMENT '店铺或用户 ID',
    valid_end_time  DATETIME NOT NULL,
    state           VARCHAR(12) NOT NULL DEFAULT 'PENDING' COMMENT 'PENDING / SENDING / SENT',
    claim_token     VARCHAR(36) DEFAULT NULL,
    next_attempt_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tag, business_id),
    KEY idx_delay_window (state, valid_end_time),
    KEY idx_delay_retry (state, next_attempt_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
