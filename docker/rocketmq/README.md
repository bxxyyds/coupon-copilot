# Step 32 本地 RocketMQ 验真

在仓库根目录用 PowerShell 执行。镜像 5.3.0，Java 客户端 5.3.2，使用 Remoting。
NameServer 保存路由，Broker 存消息。端口只绑定本机，Broker 通告 127.0.0.1，适用于宿主机运行 Java。
独立的 mq-store-init 只调整数据卷根目录属主，完成后退出属于正常现象。

```powershell
$env:JAVA_HOME = 'D:\jdk17'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$mvn = 'D:\idea\IntelliJ IDEA 2025.2.2\plugins\maven\lib\maven3\bin\mvn.cmd' # 按本机位置调整
$compose = @('compose','--env-file','.env','-f','docker/docker-compose.yml','--profile','mq')
$admin = @('exec','-e','JAVA_OPT_EXT=-Xms32m -Xmx64m -Xmn16m','coupon-copilot-rmq-broker','sh','mqadmin')
docker @compose up -d --wait broker
docker @admin clusterList -n namesrv:9876
```

健康检查只检查端口。等 clusterList 出现 coupon-broker 且 ACTIVATED 为 true，再执行下一段。
若只有表头，稍后重查。关闭了自动建 Topic，首次手动创建隔离测试主题。

```powershell
docker @admin updateTopic -n namesrv:9876 -b 127.0.0.1:10911 -t cc-mq-test-topic -r 1 -w 1
$it = @('-pl','coupon-core','-am','test','-Dtest=RocketMqIT','-Dsurefire.failIfNoSpecifiedTests=false')
& $mvn @it
```

从 MqSendResult 复制 key 和 offsetMsgId，按键和物理 ID 核对同一条消息。
queryMsgById 输出 Message Body Path，可在 Broker 容器内用 cat 读取中文 JSON。
没有消费者，出现 WARN: No Consumer 符合本步预期。

```powershell
docker @admin queryMsgByKey -n namesrv:9876 -t cc-mq-test-topic -k '<key>'
docker @admin queryMsgById -n namesrv:9876 -t cc-mq-test-topic -i '<offsetMsgId>'
docker exec coupon-copilot-rmq-broker cat '<Message Body Path>'
```

仅在本机独占测试环境停 Broker。测试预期抛出 RemoteException，恢复后再次检查路由并执行正常发送。

```powershell
docker @compose stop broker
try {
    & $mvn @it '-Dmq.expectUnavailable=true'
} finally {
    docker @compose start broker
}
docker @admin clusterList -n namesrv:9876
```

默认 mvn test 不跑 RocketMqIT。独立启动 core 时 ROCKETMQ_ENABLED 默认 false。
设为 true 时 Spring 启停共享生产者。生产者启动成功并不能证明 Broker 可写。
Step 32 的测试仅使用独立测试主题。SEND_OK 表示 Broker 确认发送，消费状态及断电持久性需要分别验证。

## Step 33 领券消息

复用上方 PowerShell 的 $compose、$admin 变量。首次启动先检查 Broker 注册成功，再创建普通业务主题。

```powershell
docker @compose up -d --wait broker
docker @admin clusterList -n namesrv:9876
docker @admin updateTopic -n namesrv:9876 -b 127.0.0.1:10911 -t cc-coupon-redeem-topic -r 4 -w 4
docker @admin topicRoute -n namesrv:9876 -t cc-coupon-redeem-topic
```

本地 .env 设置 ROCKETMQ_ENABLED=true，再启动 core。缺省关闭时领券在预扣前拒绝。
ROCKETMQ_CONSUMER_ENABLED 默认为 true。关闭该项可单独启动生产者，恢复后沿用原消费组。
新组从最早保留的消息开始消费，已有组按消费进度继续。

- POST /api/coupon/redeem 返回 data.msgId（字符串）和 data.status。ACCEPTED 表示已受理，卡包稍后可见。
- UNKNOWN 表示投递结果无法确认。保留原幂等键、库存预扣和计数，人工按消息键及用户券 ID 核对。不要换新键重领。
- 明确无路由时返回 C000001。可在本机单独启动生产者，临时把 ROCKETMQ_REDEEM_TOPIC 指向未创建的测试主题，检查预扣是否回补。测试后恢复配置。
- 预扣成功后下线不撤销此前受理的请求。消费者按预分配 ID 插券并扣数据库库存，异常回滚并请求重投。
- cc:redeem:pending:{templateId} 的字段记录消息与用户的对应关系及每位用户在途数量，处理完成后移除。模板缓存丢失且仍有在途记录时暂停回填，避免使用滞后的数据库库存。标记到模板结束时过期。若 Redis 整库丢失或在途标记也被淘汰，需暂停领取并核对 MQ、MySQL、Redis。本步没有自动对账任务。

```powershell
docker @admin consumerProgress -n namesrv:9876 -g cc-redeem-save-group
docker @admin queryMsgByKey -n namesrv:9876 -t cc-coupon-redeem-topic -k 'redeem:<msgId>'
```

## Step 34 消费幂等验真

生产者使用业务键 `redeem:{msgId}`。同一事件重投时要复用原来的业务键和消息体。
监听器校验消息后调用 Spring 管理的 CouponRedeemMessageHandler，切面只包围单条消息的业务处理。

| Redis 键 | 用途 |
|---|---|
| `cc:idem:mq:redeem:{msgId}` | 0 表示消费中，1 表示消费完成，完成时重新计时 600 秒 |
| `cc:idem:mq-owner:redeem:{msgId}` | 保存本次尝试的随机令牌，600 秒过期，正常完成或异常释放时删除 |

处理中再次收到同一消息时，监听器请求稍后重试。已完成则直接确认。业务异常只允许当前令牌释放占位。
Redis 不可用时不绕过检查。若数据库已经提交而完成标记写入失败，消息重投仍依靠用户券主键与唯一约束兜底。
超过 10 分钟或键被淘汰后，消息可以再次进入业务方法，因此仍需保留数据库保护。

### 本机集成测试

仅使用本地测试库和独立测试主题。复用 Step 32 的 PowerShell 环境变量、`$admin` 和 `$mvn`。
确保 MySQL、Redis 和 MQ 已启动。此测试会真实建券并保留数据，故障场景只调整测试新建的模板库存。

```powershell
docker @admin updateTopic -n namesrv:9876 -b 127.0.0.1:10911 -t cc-redeem-idem-test-topic -r 1 -w 1
& $mvn -pl coupon-core -am test '-Dtest=MqConsumeIdempotencyIT' '-Dsurefire.failIfNoSpecifiedTests=false'
```

1. 首次领券成功后重发同一事件三次，检查三次都命中完成状态，落库方法只执行一次。再移除完成键模拟过期，核对重投后仍只发一张券。
2. 临时将新模板的数据库库存设为零，验证插券回滚、两键释放。恢复库存后等待 RocketMQ 自动重试。首次消费出现一次扣库存失败日志符合预期。
3. 模拟旧占位过期，核对旧令牌无法完成或删除新的占位。正常 mvn test 默认不运行这组外部环境测试。

## Step 35 领券短事务与联合唯一索引

复用上方 PowerShell 的 JDK 17 和 `$mvn`。仅在本地测试库执行，先按 Step 34 启动 MySQL、Redis、RocketMQ 并准备独立测试主题。测试会保留新建的模板与用户券。

```powershell
& $mvn -pl coupon-core -am test '-Dtest=CouponRedeemTransactionIT,MqConsumeIdempotencyIT' '-Dsurefire.failIfNoSpecifiedTests=false'
```

- CouponRedeemTransactionIT 使用店铺 9350001、用户 93500001，直接调用落库服务，绕过前置 Redis 去重。每次测试单独建模板。8 个不同消息 ID 共用同一领取序号，预期 1 个提交、7 个命中 uk_user_tpl_cnt，库存从 8 降至 7。另测零库存时插券回滚、同一消息重放及外层事务拒绝。
- 测试专用 MyBatis 拦截器记录 SQL 准备时的 Spring 事务状态与 JDBC 自动提交开关。正常写入应看到 INSERT:true:false、UPDATE:true:false。重投冲突回滚后，核查记录的查询应为 SELECT:false:true。
- MqConsumeIdempotencyIT 在消费者线程检查占位、清除预扣标记、确认完成三个时点，事务状态均应为 false。已有外层事务时拒绝消费，检查 Redis 状态键和持有者键均未创建。

当事务提交结果未知时，不能推断数据库已经回滚。保留库存预扣，交由消息重试。只有消息 ID、用户、店铺、模板与领取序号匹配已有记录时，才将重复写入视为已成功。不同 ID 争抢同一领取序号会保留异常，需按业务键核查。

## Step 36 模板关闭、用户券过期与定时补投

新建库使用最新的 docker/init.sql。已有库只需在目标库执行文件末尾 Step 36 的 CREATE TABLE 语句。不要重建数据卷。新表 t_coupon_delay_task 从本步启用后开始记录新建模板和新领取的券。历史记录需要单独按店铺或用户分批登记，扫描任务不会遍历业务分片。

复用上方 PowerShell 中的 $admin 和 $mvn。Broker 时间轮需开启，本机 timerMaxDelaySec 为 259200 秒，精度为 1 秒。先启动 MySQL、Redis 和 MQ，等 Broker 已注册，再创建定时主题。

```powershell
docker @admin updateTopic -n namesrv:9876 -b 127.0.0.1:10911 -t cc-coupon-delay-topic -r 4 -w 4 -a '+message.type=DELAY'
docker @admin topicRoute -n namesrv:9876 -t cc-coupon-delay-topic
```

- ROCKETMQ_ENABLED=true 时启用投递。ROCKETMQ_DELAY_WINDOW_SECONDS 默认 259200，须符合 Broker 配置，应用会留 5 秒余量。业务日期按 Asia/Shanghai 转为毫秒时间戳。
- 建券和领券各在原数据库写入事务中登记任务。Step 35 所述的领券 SQL 序列从本步起多一条任务 INSERT，仍在同一短事务内。Redis、MQ 都在事务外访问。
- PENDING 表示等待进入窗口。通过条件更新抢占后变为 SENDING，令牌有效期 60 秒。获 Broker 确认后标记 SENT。SENT 只说明投递已确认，实际状态以数据库为准。已过期的待投任务直接调用幂等处理器，成功后也标记 SENT。
- 每天上海时间 02:00 扫描进入窗口的任务。每 30 秒检查即将到期的待投任务和占位超时的任务。每批 100 条，单轮最多 10 批，积压延续至下一轮。ROCKETMQ_DELAY_SCAN_ENABLED=false 可以停用扫描。按天调整任务时间可设置 ROCKETMQ_DELAY_SCAN_CRON。
- 若发送超时或发送后写回失败，恢复扫描可能重复投递。消费端按 tpl_close:{templateId} 或 user_expire:{userCouponId} 幂等，SQL 再检查分片键、状态和数据库到期时间。已使用、锁定中、已撤回的券不被覆盖。模板缓存已到期时不会重建。消费者持续失败时需检查重试和死信队列。

### 本地验真

仅在独立本地库运行。使用独立的领券和定时主题，测试会真实建券和领券，手动调用扫描器，保留数据以便复核。不要与其他使用同一任务表的应用实例同时运行。

```powershell
docker @admin updateTopic -n namesrv:9876 -b 127.0.0.1:10911 -t cc-delay-it-redeem-topic -r 1 -w 1
docker @admin updateTopic -n namesrv:9876 -b 127.0.0.1:10911 -t cc-delay-it-timer-topic -r 1 -w 1 -a '+message.type=DELAY'
& $mvn -pl coupon-core -am test '-Dtest=CouponDelayIT' '-Dsurefire.failIfNoSpecifiedTests=false'
```

CouponDelayIT 将应用窗口缩为 20 秒，先验证两类任务均处于 PENDING。进入窗口后只对测试模板首次发送注入超时，提前结束该任务的抢占租期，调用恢复扫描。随后检查真实关闭、过期、Redis 完成标记和重复投递拦截。测试中首次出现 simulated timeout 日志符合预期。
