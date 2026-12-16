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
普通领券仍然同步落库。SEND_OK 表示 Broker 确认发送，消费状态及断电持久性需要分别验证。
