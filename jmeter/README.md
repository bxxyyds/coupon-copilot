# Step 26 · 在本机复跑 JMeter 基线

三个计划固定请求 127.0.0.1，使用 JMeter 5.6.3 自带组件。请使用本地测试库。每次运行写场景都会真实建券和发券，数据保留供复核。结果见 [基线报告](../docs/benchmark.md)。

## 1. 准备环境

从仓库根目录打开 PowerShell 5.1，确保项目 .env 指向本地 MySQL。启动 Docker Desktop，按项目配置启动 MySQL 和 Redis。Step 33 起，领券前按 [MQ 指南](../docker/rocketmq/README.md) 创建业务主题并启用 MQ，再启动 coupon-core。无需 AI 服务。先在运行 Maven 和 JMeter 的终端设置 JDK。

```powershell
$env:JAVA_HOME = 'D:\jdk17'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$jm = 'D:\apache-jmeter-5.6.3\apache-jmeter-5.6.3\bin\jmeter.bat'
$api = 'http://127.0.0.1:8081/api/coupon'
Invoke-RestMethod "$api/health" | Select-Object -ExpandProperty data
New-Item -ItemType Directory -Force jmeter/results | Out-Null
```

确认服务和数据库均为 UP。默认测试店铺 9260001，顾客 92600001 至 92601000。先确认该区间专供测试。多用户和查询计划使用 92600000 加线程号，同人场景固定 92600001。请求头均为 CUSTOMER。

## 2. 建券与运行

以下函数只在当前终端生效。每次写测试单独建券，查询四档共用一张未领过的券。模板 ID 保留十进制字符串。所有脚本支持 -Jport、-JshopId、-JtemplateId、-Jthreads，查询还支持 -Jseconds。集合点最多等 30 秒，检查实际样本量及发起时间跨度，避免把线程未到齐当成同时发起。

```powershell
function New-BenchmarkCoupon {
    $headers = @{'X-Role'='MERCHANT'; 'X-Shop-Id'='9260001'; 'X-User-Id'='92600001'}
    $body = @{
        name = 'bench26-' + (Get-Date -Format yyyyMMddHHmmssfff)
        source = 0; target = 1; type = 1; stock = 100
        validStartTime = (Get-Date).AddDays(-1).ToString('yyyy-MM-dd HH:mm:ss')
        validEndTime = (Get-Date).AddDays(7).ToString('yyyy-MM-dd HH:mm:ss')
        receiveRule = '{"limitPerPerson":1}'
        consumeRule = '{"termsOfUse":200,"maximumDiscountAmount":30}'
    } | ConvertTo-Json -Compress
    $r = Invoke-RestMethod "$api/admin/template/create" -Headers $headers -Method Post -ContentType 'application/json' -Body ([Text.Encoding]::UTF8.GetBytes($body))
    if ($r.code -ne '0' -or !$r.data.id) { throw $r.message }
    return [string]$r.data.id
}

function Invoke-CouponBenchmark($plan, $threads, $template) {
    $out = "jmeter/results/$plan-$threads-$template-$(Get-Date -Format HHmmssfff)"
    Write-Host $out
    & $jm -n -t "jmeter/$plan.jmx" "-Jthreads=$threads" "-JtemplateId=$template" -l "$out.jtl" -j "$out.log"
    if ($LASTEXITCODE -ne 0) { throw "Read $out.log" }
}

# 先检查小批量的 JTL，再分别执行正式测试
Invoke-CouponBenchmark redeem-baseline 10 (New-BenchmarkCoupon)
Invoke-CouponBenchmark redeem-baseline 100 (New-BenchmarkCoupon)
1..3 | ForEach-Object { Invoke-CouponBenchmark redeem-baseline 1000 (New-BenchmarkCoupon) }
1..3 | ForEach-Object { Invoke-CouponBenchmark redeem-same-user 100 (New-BenchmarkCoupon) }
$queryId = New-BenchmarkCoupon
50,100,200,500 | ForEach-Object { Invoke-CouponBenchmark query-baseline $_ $queryId }
```

单独验证重复领取时，可再建一张券，用同一用户连续调用两次 [回归用例的领券请求](../coupon-core/http/v0.1-regression.http)。应分别得到 0、B000202，库存 99，用户券 1 张。

## 3. 读懂 JTL

默认 CSV 的 responseMessage 列由断言分类。ok 为成功，sold_out 为 B000201，limit 为普通 B000202，duplicate 为提示含“过于频繁”的 B000202（当前代码捕获唯一键冲突的分支）。后者依赖提示语，修改文案后应同步核对。预期拒绝保留 success=true，只有 ok 计入业务成功。非 200、异常业务码、解析失败记为错误。精确原因看 responseCode、failureMessage 和日志。进程退出码 0 只说明执行结束。

以下可选 Python 3 标准库片段在仓库根目录运行，按报告口径汇总单个 JTL。将文件路径替换为本次输出。逐行读取，避免在 PowerShell 一次载入几十万行对象。

```python
import csv, math
from collections import Counter
from pathlib import Path

path = Path("jmeter/results/替换为实际文件名.jtl")
with path.open(encoding="utf-8") as f:
    start = min(int(r["timeStamp"]) for r in csv.DictReader(f))
counts, times, end = Counter(), [], start
with path.open(encoding="utf-8") as f:
    for r in csv.DictReader(f):
        t, ms = int(r["timeStamp"]), int(r["elapsed"])
        query = r["label"] == "query-baseline"
        if query and not 10000 <= t-start < 40000:
            continue
        counts[r["responseMessage"] if r["success"] == "true" else "error"] += 1
        times.append(ms)
        end = max(end, t+ms)
times.sort()
n = len(times)
seconds = 30 if query else (end-start)/1000
print(counts, "QPS", n/seconds, "mean", sum(times)/n,
      "P95/P99", [times[math.ceil(n*p)-1] for p in (.95, .99)])
```

## 4. MySQL 验真

在同一个 MySQL 会话里设置本轮模板 ID。每轮前后取全局指标差值，压测过程中另开会话重复采集最后一条查询。其他写流量会污染全局计数。带中文的 SQL 文件用 docker cp 后在容器内按 UTF-8 执行，避免 PowerShell 5.1 默认管道转码。

```sql
SET @tpl = 0; -- 改为本轮模板 ID
SELECT stock FROM t_coupon_template WHERE shop_id=9260001 AND id=@tpl;
SELECT COUNT(*) AS issued, COUNT(DISTINCT user_id) AS users
FROM t_user_coupon WHERE user_id BETWEEN 92600001 AND 92601000
AND coupon_template_id=@tpl;
SHOW GLOBAL STATUS WHERE Variable_name IN
('Innodb_row_lock_waits','Innodb_row_lock_time','Threads_connected');
SELECT l.object_name,l.index_name,l.lock_mode,l.lock_data,
       COUNT(DISTINCT w.requesting_engine_transaction_id) AS waiters
FROM performance_schema.data_lock_waits w
JOIN performance_schema.data_locks l
  ON w.requesting_engine_lock_id=l.engine_lock_id AND w.engine=l.engine
GROUP BY l.object_name,l.index_name,l.lock_mode,l.lock_data;
```

本步限领 1 张。核对 issued = users = ok 且 stock + issued = 100。查询场景不发券，核对 stock = 100、issued = 0。还需单独报告连接错误，避免仅凭库存正确就认定服务可用。

## Step 29 · 100 个线程同步查询一张失效的券

使用本地独占测试环境，按前文准备函数。给 coupon-core 增加启动参数 `--logging.level.com.couponcopilot.core.dao.mapper=DEBUG`。使用新建的有效测试券，建券动作会初始化当前店铺的过滤器。先确认详情可查。每轮仅删除本次测试券的详情键，保留布隆过滤器和其他缓存。

```powershell
$id = New-BenchmarkCoupon
$detailKey = "cc:tpl:info:$id"
$lockKey = "cc:lock:tpl:query:$id"
Write-Host "Template $id"
# 每轮前后分别记录 SQL 计数，以下代码块单独运行三次
if ((docker exec coupon-copilot-redis redis-cli DEL $detailKey) -ne '1') { throw 'Expected a warm cache' }
Invoke-CouponBenchmark query-breakdown 100 $id
docker exec coupon-copilot-redis redis-cli EXISTS $detailKey
docker exec coupon-copilot-redis redis-cli EXISTS $lockKey
```

检查每轮 JTL 有 100 条成功样本、线程峰值为 100，断言核对返回码、店铺和模板 ID。预期详情键存在、锁键不存在。以本轮 MyBatis 日志为准，统计带 shop_id 和 id 等值条件的详情 SELECT，排除建券和历史 ID 分页。若应用重启过，先单独删键回源一次完成店铺初始化。

可在本地 MySQL 临时开启下列逐条采样。记录原开关，完成测试后恢复。历史表容量有限，测试期间避免其他请求。把 0 改为本次模板 ID，在 JMeter 开始前和结束后各查一次，预期差值 1。

```sql
SELECT enabled FROM performance_schema.setup_consumers WHERE name='events_statements_history_long';
UPDATE performance_schema.setup_consumers SET enabled='YES' WHERE name='events_statements_history_long';
SET @tpl = 0;
SELECT COUNT(*) FROM performance_schema.events_statements_history_long
WHERE sql_text LIKE CONCAT('SELECT%receive_rule%FROM t_coupon_template%shop_id%', @tpl, '%')
  AND sql_text NOT LIKE '%performance_schema%';
-- 仅当原值为 NO 且全部采样已完成时执行下一行
-- UPDATE performance_schema.setup_consumers SET enabled='NO' WHERE name='events_statements_history_long';
```

## Step 30 · Redis 预扣与同步落库

按第 2 节创建独立新券。保留原始 redeem-baseline 和 redeem-same-user 两份计划，先跑原始场景。限领 3 张时只将建券函数中 limitPerPerson 改为 3，使用新模板。测试结束后按第 4 节核对数据库，并对照 Redis。

```powershell
# $id 是本轮新建模板 ID，92600001 为同人场景的用户
docker exec coupon-copilot-redis redis-cli HMGET "cc:tpl:info:$id" stock status
docker exec coupon-copilot-redis redis-cli GET "cc:user:limit:92600001:$id"
docker exec coupon-copilot-redis redis-cli EXPIRETIME "cc:tpl:info:$id"
docker exec coupon-copilot-redis redis-cli EXPIRETIME "cc:user:limit:92600001:$id"
```

```sql
-- @tpl 为本次模板 ID。多用户场景检查每人领取数量，同人场景核对领取序号。
SELECT user_id, COUNT(*) AS issued, GROUP_CONCAT(receive_count ORDER BY receive_count) AS sequences
FROM t_user_coupon WHERE user_id BETWEEN 92600001 AND 92601000
AND coupon_template_id=@tpl GROUP BY user_id;
```

多用户初始库存 100，检查成功 100、库存均为 0、每人至多一张。同人限领 1 或 3 时，对照库存 99 或 97，序号为 1 或 1,2,3。记录 JTL 中 transport 的数量。通过 MyBatis DEBUG 日志在单轮窗口统计 decrementStock 的 UPDATE 及 maxReceiveCount 的 SELECT，分别表示尝试落库和用户计数冷启动查询。

### 可选对照：先建连接，再同步抢券

在 JMeter 中打开原始 redeem-baseline.jmx，另存为 results/warm30.jmx。线程数明确设为 1000，Ramp-up 设为 5 秒。在线程组中、领券请求之前添加一个名为 warmup 的 HTTP GET 请求，地址为 http://127.0.0.1:8081/api/coupon/health，打开 KeepAlive。集合点及业务断言仍只挂在领券请求上。非 GUI 运行时使用原有的 shopId 和新 templateId，单独指定输出路径。统计时筛选 label 等于 redeem-baseline 的 1000 条请求，另核对 warmup 成功 1000 条。不要把健康检查算入领券吞吐量。这组对照改变了连接建立方式，不能替代 Step 26 的突发建连基线。

## Step 31 · 同一操作的并发防重与结果重放

适用于建券、增发、下线、领券、锁定、核销、退款 7 个接口。用请求头 `X-Idempotent-Key` 表示一次业务操作，取 1–128 个英文字母、数字或 `._:-`。同一次操作的重试复用原值，新操作换新值。角色、用户、商家店铺和接口各自隔离。请求体按绑定后的 DTO 计算摘要。

- 同 Key 不同参数返回 A000104，非法 Key 返回 A000103。已有操作在执行且等待 2 秒仍无结果时返回 B000002，稍后使用原 Key 重试。
- 成功时缓存业务数据 24 小时，重放时使用当前请求的 TraceId。B000003 表示写入可能已完成但未能可靠保存结果，先核对业务数据，避免盲目重试。Redis 重启、键被淘汰或超出 TTL 后不能依赖该结果。
- 不带 Key 只对同一身份、接口和参数的同时提交做非阻塞互斥，先后到达仍可执行。redeem-same-user.jmx 将 B000002 单列为 in_progress，表示同一操作正在执行，计入预期拒绝。测试不同业务操作时应每次生成独立 Key。

### 本地复现

复用第 1、2 节的环境和函数。将 New-BenchmarkCoupon 内的 limitPerPerson 临时改为 10，避免单人限领 1 张掩盖重复执行。保持初始库存 100、店铺 9260001、顾客 92600001。新模板使用新 Key。

```powershell
$id = New-BenchmarkCoupon
$key = [guid]::NewGuid().ToString('N')
$out = "jmeter/results/submit-$key"
& $jm -n -t jmeter/submit-idempotent.jmx "-JtemplateId=$id" "-JidemKey=$key" -l "$out.jtl" -j "$out.log"
$rows = Import-Csv "$out.jtl"
$rows | Group-Object responseMessage | Select-Object Count,Name
$headers = @{'X-Role'='CUSTOMER';'X-User-Id'='92600001';'X-Idempotent-Key'=$key}
$body = @{shopId=9260001;templateId=$id} | ConvertTo-Json -Compress
$r = Invoke-RestMethod "$api/redeem" -Method Post -Headers $headers -ContentType 'application/json' -Body $body
if ($rows.Count -ne 100 -or @($rows | Where-Object { $_.success -ne 'true' -or $_.responseMessage -ne "accepted_$($r.data.msgId)" }).Count) { throw 'Unexpected replay result' }
docker exec coupon-copilot-redis redis-cli HMGET "cc:tpl:info:$id" stock status
docker exec coupon-copilot-redis redis-cli GET "cc:user:limit:92600001:$id"
```

Step 33 起先按 [MQ 指南](../docker/rocketmq/README.md) 启动消息服务和消费端。预期 100 个受理响应只有一种 accepted_业务消息ID，顺序重试复用该 ID。等待消费完成后再按第 4 节 SQL 核实 issued = users = 1，Redis 与 MySQL 库存均为 99，用户计数为 1。100 个成功响应不代表发出了 100 张券。

本次本地实测（店铺 9310001）三轮独立模板均达到上述预期。另通过本地 AI 确认单 2133191347715956737 增发 17 张，重复确认和携带落库幂等键直接重试后，库存始终为 117。执行中的锁键为 `cc:idem:submit:{digest}`，结果键为 `cc:idem:result:{digest}`，digest 使用 IdempotentKeyResolver 生成。

## Step 37 · v0.4 同口径复测

1. 使用 JDK 17，启用 Redis、MySQL 和 RocketMQ，确认生产端、消费端均已启动。沿用第 2 节的身份和库存，写入每轮换新模板。先做 10、100 线程预跑，再做千人抢券和同人无 Key 百并发各三轮，最后用同一有效模板跑四档查询。保留连接失败样本。
2. 另按 Step 30 的连接预热方法跑三轮。每轮确认 1000 次健康检查均成功，单独统计领券。Step 33 起 ok 要求 ACCEPTED 且有 msgId，仅表示受理。
3. 同人限领 3 张时，将 redeem-same-user.jmx 另存到 results，在请求头管理器中加入 X-Idempotent-Key，值为 `v37-${__P(templateId,0)}-${__threadNum}`，每个线程独立提交一次。另用 Step 31 的同 Key 计划验证结果重放。
4. 等待 MQ 消费，检查 `docker exec coupon-copilot-redis redis-cli HLEN "cc:redeem:pending:$id"` 归零，同时按第 4 节查库。若超时仍不一致，记录差异并检查消费积压。逐轮核对两端余量、发券人数、每人张数和库存守恒。异步到账时间需要独立测量，见 [复测报告](../docs/benchmark.md)。
