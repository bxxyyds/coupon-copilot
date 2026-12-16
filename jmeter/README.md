# Step 26 · 在本机复跑 JMeter 基线

三个计划固定请求 127.0.0.1，使用 JMeter 5.6.3 自带组件。请使用本地测试库。每次运行写场景都会真实建券和发券，数据保留供复核。结果见 [基线报告](../docs/benchmark.md)。

## 1. 准备环境

从仓库根目录打开 PowerShell 5.1，确保项目 .env 指向本地 MySQL。启动 Docker Desktop，按项目配置启动 MySQL 和 coupon-core。无需 AI 服务。先在运行 Maven 和 JMeter 的终端设置 JDK。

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
