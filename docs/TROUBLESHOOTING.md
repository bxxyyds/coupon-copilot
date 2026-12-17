# 问题排查与避坑记录（TROUBLESHOOTING）

> 持续记录 `coupon-copilot` 开发与联调过程中遇到的真实问题、根因分析、解决方案与面试复盘要点。每次遇到新问题均按编号追加。

---

## 记录模板
- **现象**：看到了什么报错或异常行为
- **根因**：底层机制为什么会导致这个问题
- **解决**：具体改了哪里的代码 / 配置
- **面试价值**：一句话提炼工程深度

---

## #01｜`SseEmitter` 异步请求下 `UserContext`（`ThreadLocal`）泄漏隐患
- **阶段**：Step 13（`ai-copilot` SSE 流式对话）
- **现象**：Controller 返回 `SseEmitter` 进入 Spring MVC 异步模式时，原有 `UserContextInterceptor`（实现 `HandlerInterceptor`）在初始 Tomcat 线程退出时不会触发 `afterCompletion()`，导致 `UserContext` 仍残留在 Tomcat 线程池中。
- **根因**：Spring MVC 异步请求在初始线程释放时回调的是 `AsyncHandlerInterceptor.afterConcurrentHandlingStarted()`，而非 `afterCompletion()`。
- **解决**：将 [UserContextInterceptor.java](../coupon-common/src/main/java/com/couponcopilot/common/web/UserContextInterceptor.java) 升级为实现 `AsyncHandlerInterceptor`，覆写 `afterConcurrentHandlingStarted()` 立即调用 `UserContext.clear()`；并在 `AiChatService` 同步捕获上下文、异步工作线程 `finally` 清理。
- **面试价值**：体现对 Servlet 异步线程模型与 `ThreadLocal` 内存/身份串扰边界的实战掌控。

---

## #02｜MockMvc 读取 `text/event-stream` 中文响应体出现 `???` 乱码
- **阶段**：Step 13（`AiChatControllerTest`）
- **现象**：单测中调用 `completed.getResponse().getContentAsString()` 读取 SSE 响应体时，中文内容全部变成 `???`，断言失败。
- **根因**：`text/event-stream` 响应头未显式附带 `;charset=UTF-8` 时，`MockHttpServletResponse` 默认按 `ISO-8859-1` 解码字节流。
- **解决**：测试读取时显式指定 UTF-8：`completed.getResponse().getContentAsString(StandardCharsets.UTF_8)`。
- **面试价值**：排查 HTTP 编码问题时先区分「传输字节是否损坏」与「客户端/测试框架解码字符集不一致」。

---

## #03｜Windows PowerShell 5.1 管道导入 UTF-8 `init.sql` 到 Docker MySQL 报错
- **阶段**：Step 16（新增 `t_ai_action_confirm` 表）
- **现象**：在 Windows PowerShell 5.1 中使用 `Get-Content docker/init.sql | docker exec -i mysql ...` 执行建表脚本时，因中文 `COMMENT` 被错误转码导致 MySQL 报 `ERROR 1064` 语法错。
- **根因**：Windows PowerShell 5.1 的 `Get-Content` 与管道默认按系统 ANSI/GBK 编码读写，破坏了 UTF-8 文件中的中文字符。
- **解决**：使用 `docker cp docker/init.sql <container>:/tmp/init.sql`，再在容器内用 `mysql --default-character-set=utf8mb4 < /tmp/init.sql` 直接执行。
- **面试价值**：跨平台（Windows 宿主机 + Linux 容器）运维脚本要注意宿主终端编码污染，优先在容器内按 UTF-8 原样执行。

---

## #04｜前端 `scrollIntoView()` 在 AI 流式吐字时拖拽整个浏览器页面下滑
- **阶段**：Step 18（`frontend/` 最小前端人工实测）
- **现象**：点击右侧 AI 快捷提问胶囊或模型逐字生成 `delta` 时，不仅右侧消息区滚动，整个外层浏览器页面也会跟着向下跳动。
- **根因**：`Element.scrollIntoView()` 会递归滚动目标元素的**所有**可滚动祖先容器（包含 `window`），且高频 SSE `delta` 持续触发 `behavior: 'smooth'` 造成页面抖动。
- **解决**：在 [AiSidebar.tsx](../frontend/src/components/AiSidebar.tsx) 中给消息列表容器绑定 `listContainerRef`，改为直接设置 `container.scrollTop = container.scrollHeight`，仅滚动局部容器。
- **面试价值**：流式 UI 渲染需隔离滚动作用域，避免 `scrollIntoView` 的全局副作用。

---

## #05｜19 位雪花算法模板 ID `...64641` 在本地 Ollama 工具调用中被截断为 `...64600`
- **阶段**：Step 19（本地 `Qwen3.5 9B` + Ollama 浏览器实测）
- **现象**：用户输入「帮我给模板 `2132405465335664641` 增发 50 张库存」，但 HITL 确认卡片与实际执行参数中的 `templateId` 变成了 `2132405465335664600`，导致下游报错「优惠券模板不存在」。
- **根因**：工具 JSON Schema 将 `templateId` 定义为 `"type": "integer"`，大模型按 JSON 数字输出了 19 位长整数。Ollama（Go 语言）反序列化 `map[string]any` 时把所有 JSON 数字解析为 IEEE 754 `float64`（精确整数上限仅 16 位 `2^53 - 1`），且前端 JS `JSON.parse` 同样存在 `Number.MAX_SAFE_INTEGER` 精度丢失，导致末尾 `41` 被四舍五入为 `00`。
- **解决**：
  1. 将 [IncreaseCouponStockTool.java](../ai-copilot/src/main/java/com/couponcopilot/ai/tool/IncreaseCouponStockTool.java)、[TerminateCouponTemplateTool.java](../ai-copilot/src/main/java/com/couponcopilot/ai/tool/TerminateCouponTemplateTool.java)、[RedeemCouponTool.java](../ai-copilot/src/main/java/com/couponcopilot/ai/tool/RedeemCouponTool.java) 及 [CalculateBestCouponTool.java](../ai-copilot/src/main/java/com/couponcopilot/ai/tool/CalculateBestCouponTool.java) 中所有雪花 ID 字段的 OpenAI Schema 统一改为 `"type": "string"`；
  2. Java 端参数解析同时兼容字符串与整数（`Long.parseLong(node.asText().trim())`），并在 [WriteToolsTest.java](../ai-copilot/src/test/java/com/couponcopilot/ai/tool/WriteToolsTest.java) 补充 19 位雪花 ID 精确防丢精度单测；
  3. 同步修复前端 [couponApi.ts](../frontend/src/api/couponApi.ts) 中 `redeemCoupon` 误用 `Number(templateId)` 导致点击「立即领券」报 `[B000101] 优惠券模板不存在` 的同源精度丢失问题，改为直接按字符串传参交由 Jackson 反序列化为 `Long`。
- **面试价值**：分布式雪花 ID（64 位 `Long`）贯穿前后端与 LLM 工具协议时，必须全链路按 `String` 传输，避免跨语言 JSON 数字（JS `Number` / Go `float64`）精度丢失引发资损或查无此记录。

---

## #06｜Ollama 本地 `qwen3.5:9b` 默认开启思考模式导致耗时 5s+ 且偶发空白回复
- **阶段**：Step 19（本地 Ollama + `qwen3.5:9b` 浏览器实测）
- **现象**：商家输入「查询所有优惠券」，工具 `list_merchant_templates` 仅耗时 `8ms` 即返回成功，但最终前端只显示工具徽章与 `首包 5812ms · 总耗时 5812ms`，气泡正文为空。
- **根因**：Ollama 的 `/v1/chat/completions` 接口对 `qwen3.5:9b` 默认开启思考模式，持续向 `delta.reasoning` 吐思考 token 耗时 5 秒以上；部分轮次模型在思考区结束后直接 `finish_reason: "stop"`，未吐任何 `delta.content`。
- **解决**：
  1. 在 [AiModelProperties.java](../ai-copilot/src/main/java/com/couponcopilot/ai/config/AiModelProperties.java) 与 [OpenAiCompatibleLlmClient.java](../ai-copilot/src/main/java/com/couponcopilot/ai/llm/OpenAiCompatibleLlmClient.java) 增加可选配置 `AI_REASONING_EFFORT`（标准 OpenAI `reasoning_effort` 参数，本地 Ollama 设 `AI_REASONING_EFFORT=none` 后实测耗时从 `5812ms` 降至 `296ms`）；
  2. 在 [AiChatService.java](../ai-copilot/src/main/java/com/couponcopilot/ai/service/AiChatService.java) 增加空正文兜底，当调完工具后模型未吐正文时主动推送兜底提示，避免前端空白气泡。
- **面试价值**：针对推理模型（Qwen3/3.5、DeepSeek-R1 等）做工程适配时，既要协议层可控关闭冗余思考降低 TTFT，也要在编排层对“有工具调用但无正文输出”的边界做容错兜底。

---

## #07｜`list_merchant_templates` 返回全量冗余 JSON 撑爆本地 Ollama 默认 4096 上下文窗口导致输出截断
- **阶段**：Step 19（本地 Ollama + `qwen3.5:9b` 查询 13 张优惠券实测）
- **现象**：商家提问「查看我所有优惠券」，工具调用仅耗时 `8ms`，但回答输出到约 144 字（`Step14低库存测试券`）时突然中断并正常发送 `done`（`总耗时 3590ms`）。
- **根因**：`coupon-core` 的分页接口面向管理后台返回了全量字段（含 `createTime`、`updateTime`、`receiveRule`、`source`、`target` 等），13 条记录的原始 JSON 高达 **5,241 字符**；叠加 System Prompt、7 个工具的 JSON Schema 和会话历史后，输入 token 接近 Ollama 默认的 **4096 上下文上限**，导致留给模型生成的输出空间仅剩约 100~150 token，触达 `finish_reason=length` 提前截断。
- **解决**：
  1. 在 [ListMerchantTemplatesTool.java](../ai-copilot/src/main/java/com/couponcopilot/ai/tool/ListMerchantTemplatesTool.java) 中增加**工具输出字段投影瘦身**（`compactTemplatePageJson`），仅保留 `id`/`shopId`/`name`/`type`/`status`/`stock`/`validEndTime`/`consumeRule` 核心字段，压缩约 55%~60% 的工具返回体积；
  2. 在 [OpenAiCompatibleLlmClient.java](../ai-copilot/src/main/java/com/couponcopilot/ai/llm/OpenAiCompatibleLlmClient.java) 增加 `finish_reason=length` 告警日志，便于第一时间定位上下文截断。
- **面试价值**：Agent 工具层不应把业务微服务面向前端的宽表 DTO 原样喂给大模型，而应做 **Tool Output Projection（字段裁剪与瘦身）**，既省 Token、提速首包，又能防止上下文窗口被噪声字段撑爆。

---

## #08｜Query Rewrite 提示词过于宽松导致隐式指代“这个卡片”未改写、向量检索跑偏
- **阶段**：Step 23（本地 Ollama `qwen3.5:9b` 多轮指代改写实测）
- **现象**：用户先问「高危写操作为什么要经过 HITL 人工确认？」，次轮追问「这个卡片多久会过期？过期了点击会报什么错误码？」，改写器未触发实质改写，直接按原句检索命中了 `B0001xx` 错误码章节，遗漏了真正的 `4.1 HITL 人工二次确认流程`（导致答“未查到”）。
- **根因**：首版改写 System Prompt 末尾包含过于宽松的“如果最新提问本身已经语义完整，直接原样输出”条款，小模型误判“这个卡片多久会过期？”已语法完整而未将“这个卡片”替换为历史实体“HITL 人工确认卡片”。
- **解决**：收紧 [QueryRewriter.java](../ai-copilot/src/main/java/com/couponcopilot/ai/rag/rewrite/QueryRewriter.java) 的 `REWRITE_SYSTEM_PROMPT`，删除宽松原样输出兜底，改为强约束“只要出现‘它/这个/那个/这个卡片’等指代词或省略主语，必须替换为历史对话中的具体业务实体名，严禁保留模糊代词”。复测后成功改写为「HITL 人工确认卡片多久会过期？过期后点击会报什么错误码？」，Top-1 命中 `4.1` 章节（score `0.7101`），准确答出 **5 分钟** 与 **`B000404`**。
- **面试价值**：面向 7B~9B 轻量模型编写 Query Rewrite 提示词时，应优先使用**确定性正向指令（强制替换指代词）**而非含糊的豁免条件，否则模型会倾向偷懒抄原句导致 RAG 召回退化。

---

## #09｜16G 机器本地 Ollama 交替调用 `bge-m3` 与 `qwen3.5:9b` 触发 6s 改写超时降级
- **阶段**：Step 25 后前端人工实测（借助 Step 24 前端 Trace 面板第一时间定位）
- **现象**：多轮追问「这个卡片多久会过期？过期了点击会报什么错误码？」时，前端 Trace 面板显示 `首包 19380ms`，且「检索改写」仍是原句未补全「HITL 人工确认」，导致 RAG 召回跑偏到 `B0001xx` 章节，最终回答“未查到”。
- **根因**：16G 内存开发机同时运行本地 Ollama 的 `bge-m3`（1.2GB）与 `qwen3.5:9b`（6.2GB）时，显存/内存交替换入换出存在数秒延迟；原 `ai.rag.rewrite-timeout-seconds` 仅设为 `6s`，改写请求尚未吐完即触发超时取消并静默降级回退原句。
- **解决**：将 [AiRagProperties.java](../ai-copilot/src/main/java/com/couponcopilot/ai/config/AiRagProperties.java) 与 [application.yml](../ai-copilot/src/main/resources/application.yml) 中的默认 `rewrite-timeout-seconds` 从 `6` 调宽至 `15`（仍支持通过环境变量 `AI_RAG_REWRITE_TIMEOUT_SECONDS` 按需覆盖）。
- **面试价值**：直观体现了全链路 Trace 面板的排障威力——10 秒内定位是“改写超时降级”而非“向量库丢数据”或“大模型胡答”；同时也说明本地小显存部署多模型时需为模型切换预留合理超时阈值。

---

## #10｜千线程抢券遇到连接失败，基线采集在首轮中断
- **阶段**：Step 26 JMeter 基线压测
- **现象**：首轮有 416 个 HttpHostConnectException，100 次成功、484 次库存不足。本地批次采集脚本要求错误数为零，保存首轮数据后提前退出。
- **根因**：脚本把系统可用性目标当成了采样有效条件。连接建立失败的具体原因仍未确定，MySQL 行锁数据无法解释没有 HTTP 响应的请求。
- **解决**：保留首轮原始 JTL，将完整性检查与错误率统计分开。按相同配置继续新模板的第 2、3 轮，分别记录连接错误、预期拒绝、成功和数据库实发数。未变更服务端参数。另在 PowerShell 5.1 调用 Docker 内 MySQL 时，内嵌引号让 `-e` 的多词 SQL 被截断，改用标准输入传入纯 ASCII 查询后验证通过，中文脚本仍按 #03 处理。
- **面试价值**：负载测试中快速失败也贡献尝试 QPS，必须结合有效响应数、错误率与数据一致性判断容量。

---

## #11｜建券预热与删缓存后回源的详情字段不一致
- **阶段**：Step 27 Redis 缓存预热
- **现象**：同一模板刚建好时从 Redis 读详情，删除测试键再从 MySQL 读取，receiveRule、consumeRule、createTime、updateTime 四个字段有差异。
- **根因**：直接用插入前的 Java 对象预热，保留了入参 JSON 文本和应用端时间。MySQL 的 JSON 列会规范化格式，DATETIME 列按秒保存，时间精度转换也可能改变返回值。
- **解决**：建券成功后按 shop_id 和 id 回读一次已落库的模板，用同一套详情转换逻辑预热。回读或写缓存失败时记录日志，保留已创建的模板。实测删除缓存前后 data 全字段一致，命中时详情 SELECT 为 0。
- **面试价值**：缓存验收既要看是否减少 SQL，也要比较缓存命中与未命中的完整业务响应。这里用建券时一次额外读取换取两条读路径的一致性。

---

## #12｜布隆过滤器只丢配置键，真实存在的优惠券被误拦
- **阶段**：Step 28 布隆过滤器与空值缓存
- **现象**：在本地测试 Redis 保留 cc:bf:tpl 位图，单独删除 {cc:bf:tpl}:config 和测试券详情。查询历史模板 2133106106242789377 返回 B000101，MyBatis 日志显示 0 条 SQL。完整重启 Redis 的测试没有触发这一问题。
- **根因**：Redisson 4.0.0 分开保存位图与参数。原代码只检查位图，配置丢失时仍信任 contains 的否定结果。当前 allkeys-lru 策略允许单独淘汰任一键。
- **解决**：在 CouponTemplateBloomFilter 中用 countExists 一次检查两个键。缺键时作废旧的本地店铺就绪记录，重新初始化并按 shop_id 游标分页加载。返回否定结论前再次检查，查询期间丢键则回源。分别删除配置键、位图及重启 Redis 后，实测历史券均正常返回，重建后无效 ID 为 0 条 SQL。升级 Redisson 时复核键名约定。
- **面试价值**：布隆过滤器能可靠排除元素的前提是数据录入完整、参数和位图一致。验证故障恢复要包含部分数据丢失。

---

## #13｜缓存击穿测试中 MyBatis 与 MySQL 摘要计数不一致
- **阶段**：Step 29 百并发单次回源验真
- **现象**：最初两轮对照请求各成功 100 次，MyBatis 详情 SQL 分别记录 100、97 条，而 events_statements_summary_by_digest 的匹配计数增量为 91、90。
- **根因**：原采集用归一化语句摘要做差，无法按实际模板 ID 核对单次执行。具体差值来源未查明。
- **解决**：在隔离的本地测试窗口临时启用 events_statements_history_long，按测试模板 ID 筛选详情语句，前后做差并与日志交叉核验，结束后恢复原开关。新对照轮双方均为 86，改造后三轮均为 1。
- **面试价值**：证明仅一次回源需要独立的测试数据、明确的采样窗口及可核对的明细，注意环形历史表容量限制。

---

## #14｜Redisson 4.0.0 的 Lua 整数返回类型编译失败
- **阶段**：Step 30 原子领券脚本接入
- **现象**：编译 CouponRedeemCache 时提示 RScript.ReturnType.INTEGER 不存在。
- **根因**：本项目 Redisson 4.0.0 的 RScript.ReturnType 枚举用 LONG 对应 Redis 整数回复。
- **解决**：用 JDK 17 的 javap 检查实际依赖，改成 ReturnType.LONG，按 Long 接收并校验正序号和负错误码。已通过真实脚本验证。
- **面试价值**：客户端枚举与 Redis 协议类型的名字可能不同，升级依赖时应检查实际使用的 API。

---

## #15｜区分突发建连失败与 Lua 业务拒绝
- **阶段**：Step 30 JMeter 复测
- **现象**：原始三轮各有 747、444、188 次 HttpHostConnectException，不能用这些样本证明 1000 个请求都经历了 Lua 校验。
- **根因**：连接失败发生在收到 HTTP 响应之前。临时增大 Tomcat accept-count 仍有失败，尚无法确认具体系统瓶颈。复测时临时进程占用了 8081，且本地采集脚本把以 s 开头的轮次名当成同人 100 线程，导致部分试跑条件不符。
- **解决**：核对监听进程及实际命令行，停止本次临时进程并按默认配置重启。逐轮检查 JTL 线程峰值和样本数，排除 100 线程试跑。另设预热对照组，先建立连接再同步领券。连续三轮均收到 1000 个业务响应，100 次成功、900 次售罄。原始场景的连接问题仍保留在基线报告里。
- **面试价值**：从客户端样本、业务返回码、SQL 写次数及最终库存分别验证各层行为，避免把连接失败算成业务拦截。

---

## #16｜RocketMQ 新卷权限、停机和路由就绪
- **阶段**：Step 32 本地 RocketMQ 5.3.0
- **现象**：Broker 首次启动报 store/lock (Permission denied)，控制台末尾只有关闭时的空指针。直接停容器返回 137。重启后端口已通，按键查消息短暂返回 CODE 17。
- **根因**：命名卷根目录属于 root，镜像进程 UID 为 3000。启动脚本没有向 JVM 转发终止信号，默认停机等待也短于本机实测的约 14 秒。监听端口早于路由可查询。
- **解决**：用一次性容器只修改卷根目录属主，Broker 保持普通用户。用 trap 调 mqshutdown 并等待子进程，宽限期设为 30 秒。复测日志出现 Shutdown hook over。等待 clusterList 确认注册后按原键、物理 ID 查回中文 JSON。
- **面试价值**：区分启动根因和清理阶段的次生异常。端口可连、路由就绪和实际可写需要逐层检查。

---

## #17｜RocketMQ 客户端传递引入重复日志桥接
- **阶段**：Step 32 生产者集成
- **现象**：启动 core 时提示 Standard Commons Logging discovery in action with spring-jcl。
- **根因**：dependency:tree 显示 rocketmq-client 经 remoting、common、commons-validator 引入 commons-logging 1.2，和 Spring 的 spring-jcl 重叠。
- **解决**：仅在 core 的 rocketmq-client 依赖排除 commons-logging。重跑全量测试与真实发送，告警消失。
- **面试价值**：先沿依赖树定位来源，再在引入位置精确排除。

---

## #18｜异步领券回执变更导致压测断言失真
- **阶段**：Step 33 异步落库
- **现象**：检查脚本时发现旧的同 Key 计划仍读取 data.id，新回执仅有 msgId 和 status。普通领券计划只检查 data 非空，会将 UNKNOWN 也统计为成功。
- **根因**：原接口同步返回用户券，异步接口返回受理状态，受理与实际到账发生在不同时间。
- **解决**：三份领券 JMeter 计划要求 ACCEPTED 和非空 msgId。同 Key 计划按 msgId 对照重放，消费后再查数据库。三轮 100 并发各仅新增 1 张。验证缓存丢失时也要区分在途预扣与最终库存。
- **面试价值**：异步接口需要分别衡量受理延迟、消费积压与最终业务结果，不能只统计 HTTP 成功率。

---

## #19｜消费幂等验真时区分方法调用与状态确认
- **阶段**：Step 34 MQ 重投与过期测试
- **现象**：检查首版测试时发现，验证 acquire 被调用四次后立即删键模拟过期，存在最后一次重投仍在读 Redis 的竞态。首轮实测通过，但调用次数本身不能证明三次都被拦截。
- **根因**：Mockito 记录调用时，真实 Lua 可能尚未返回。若提前删除完成键，最后一次重投就可能重新进入业务层。
- **解决**：用 CountDownLatch 等待三次真实的 DONE 返回，再核实落库方法调用次数和数据库结果，最后单独测试完成键失效。
- **面试价值**：异步测试应等待可验证的业务状态。只看最终行数也可能是数据库唯一索引拦住了重复写入，不能据此证明切面生效。

---

## #20｜外层事务可能把消费幂等操作也包进数据库事务
- **阶段**：Step 35 领券事务边界检查
- **现象**：代码检查发现，消费幂等切面在进入 consume 方法前已经访问 Redis。原有正常链路没有外层事务，但只在方法体里检查无法保护首次占位。
- **根因**：TransactionTemplate 默认使用 REQUIRED 传播方式，遇到外层事务会加入该事务。此时内部写入方法返回并不代表数据库已经提交，提前清理 Redis 会有一致性风险。
- **解决**：在 Redis 消费幂等脚本调用前和领券落库入口拒绝已有事务。真实外层事务测试确认两种入口均被拦截。正常消费时三次 Redis 操作均无数据库事务，插券与扣库存处于同一个短事务，重复键核查在回滚后执行。
- **面试价值**：确定事务边界时要考虑切面执行顺序和事务传播行为。数据库提交结果未知时不能盲目退还库存。

---

## #21｜跨店验真误用 Python 默认参数导致 B000101
- **阶段**：Step 36 短效券联调
- **现象**：测试脚本建券成功后领券提示模板不存在，建券日志显示店铺 9310001，请求体却传入 9360001。
- **根因**：复用脚本中的 Python 函数在定义时就绑定了默认店铺和用户，之后修改全局变量没有改变请求头。
- **解决**：在定义请求函数前统一测试身份，重新建券并核对店铺、用户和模板 ID。真实领券、锁券、核销和到期后退款均通过。
- **面试价值**：验证带分片键的查询时要核对创建者身份、请求参数与数据库记录。

---

## #22｜合并运行集成测试时消费组互相干扰
- **阶段**：Step 36 真实 MQ 回归
- **现象**：单独运行通过，合并后消息已处理，但幂等测试记录的 Redis 调用列表为空，另一个测试等待 release 超时。隔离后又发现一次统计到了两条不同事件的落库调用。
- **根因**：两个 Spring 测试上下文复用了领券 Topic 和消费组。前一个测试的监听器仍在运行，导致后一个测试观察的对象没有收到调用。消费组重启还可能收到积压重试，按整个服务统计次数会混入其他消息。
- **解决**：为定时测试单独建领券和定时 Topic，单独配置生产、消费组。两个消费测试类结束后通过 @DirtiesContext 关闭上下文。按本次消息键过滤事务采样和落库调用，仍严格断言同一条消息仅落库一次。
- **面试价值**：测试真实消息队列时，要隔离路由、消费进度和客户端生命周期，不能只隔离数据库主键。

---

## #23｜同人并发脚本把正在处理的请求算成系统错误
- **阶段**：Step 37 基线复测
- **现象**：同一用户不带 Key 百并发时，每轮有 99 次 B000002。旧断言会把它们归为未知错误。
- **根因**：Step 31 增加并发防重后，相同操作仍在执行时，后到的请求会在检查限领之前返回。
- **解决**：仅在 redeem-same-user.jmx 中单列 in_progress，保留原始请求和独立错误统计。三轮各受理 1 次，最终各发 1 张。另用不同 Key 检查限领。
- **面试价值**：区分正在处理、超过限领和系统失败。仅靠同人无 Key 并发无法证明限领逻辑有效。
