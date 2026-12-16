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
