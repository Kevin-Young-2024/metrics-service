# metrics-service

一期试验田服务：接收发布与缺陷事件，算出五个基线里的四个，出一个看板页。

为什么要有这个服务：种子期需要一个**有真实变更、有真实部署记录**的服务来跑通链路。自建的好处是埋点从第一天就在，不出现"取数时全是 C 档、再补两周埋点"的返工。

## 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/deployments` | 写入一次部署（service / sha / committedAt / deployedAt / failed） |
| POST | `/api/defects` | 写入一个缺陷（defectId / service / stage=pre\|post / foundAt） |
| GET | `/api/metrics?days=84&service=` | 指标；不传 service 时混算全部，并在响应里给出 `serviceCount` |
| GET | `/api/services?days=84` | 服务清单与各自部署数，看板下拉用 |
| GET | `/api/deployments?limit=20` | 最近的部署记录（含 requirementAt，可为 null） |
| GET | `/api/export/failures.csv?days=84` | 导出 `promotion_id,service,failed`，列名与 baseline-kit 一致 |
| GET | `/api/export/defects.csv?days=84` | 导出 `defect_id,service,found_stage,first_seen` |
| GET | `/api/ping` | 健康检查 |

看板页：`GET /`

导出的两个文件可以直接喂给 `baseline-kit`，不需要手工改列名：

```bash
curl -s "http://127.0.0.1:18080/api/export/failures.csv?days=84" -o failures.csv
curl -s "http://127.0.0.1:18080/api/export/defects.csv?days=84"  -o defects.csv
python ../baseline-kit/baseline_kit.py run -c config.yaml      # 读这两个文件
```

## 口径

与 `baseline-kit` 完全一致，两边算同一批数据必须得出同一个数：

- **部署前置时间**（leadTime）= deployedAt − committedAt，衡量流水线效率
- 所有指标都支持 `?service=` 过滤；不传时把窗口内所有服务混算，`serviceCount` 会告诉你是几个服务混在一起
- **需求交付时间**（deliveryTime）= deployedAt − requirementAt，衡量交付能力；只有传了 `requirementAt` 的事件才计入，样本数单独返回（`deliverySamples`）
- **发布频率** = 部署数 ÷（天数 ÷ 7）
- **变更失败率** = failed 的部署数 ÷ 总部署数
- **缺陷逃逸率** = post ÷（pre + post），按 defectId 去重

没有数据的指标返回 `null`，不返回 0。0 是"测了，结果是零"，null 是"没有数据"，两者混在一起会让人误判。

两个时间**不合并**：部署前置时间从 commit 起算，需求交付时间从需求提出起算。前者衡量流水线，后者衡量交付能力；混成一个数会让"代码早就写好了只是没发版"和"需求拖了三周才动手"看起来一样。

## 本地运行

要求：JDK 17、Maven 3.6+。

```bash
# 注意：Maven 默认可能指向 JDK 8，要先切
export JAVA_HOME="/c/Program Files/Java/jdk-17"

mvn -B verify                 # 跑测试
mvn -B -DskipTests package
java -jar target/metrics-service-0.1.0.jar
```

打开 http://127.0.0.1:8080/ 。

Docker 方式默认映射到 **18080**（8080 在本机常被占用），需要改端口就用 `METRICS_PORT=18081 ./scripts/deploy-local.sh`。

## 部署（本机 Docker）

```bash
./scripts/deploy-local.sh          # 构建 + 重启容器 + 写一条部署事件
./scripts/deploy-local.sh --failed # 标记这次部署失败，用来验证失败率
```

脚本做四件事：切 JDK 17、打包、`docker compose up -d --build`、把本次部署写进服务（sha 与 commit 时间取自 git，deployedAt 取当前时刻）。

数据落在 `./data`，容器重建不丢。

**拉不到基础镜像时**：本机访问 Docker Hub 会被代理拦（`registry-1.docker.io` 返回 502），表现为 `failed size validation`。用镜像源绕开：

```bash
docker pull docker.m.daocloud.io/library/eclipse-temurin:17-jre
docker tag docker.m.daocloud.io/library/eclipse-temurin:17-jre eclipse-temurin:17-jre
```

之后 `Dockerfile` 里的 `FROM eclipse-temurin:17-jre` 会直接命中本地镜像，不再联网。

**重置数据**：`docker compose down && rm -rf data && docker compose up -d`

## 接入别的仓库

服务只当接收端，任何仓库都能往里报数。完整示例见 `docs/integrate-other-repos.md`：

```bash
curl -sf -X POST http://127.0.0.1:18080/api/deployments \
  -H 'Content-Type: application/json' \
  -d '{"service":"order-svc","sha":"abc123","promotionId":"gh-1001",
       "committedAt":"2026-12-03T09:00:00Z","deployedAt":"2026-12-03T09:05:00Z",
       "failed":false,"requirementAt":null}'
```

本机部署时用脚本，服务名可换：

```bash
SERVICE=order-svc ./scripts/deploy-local.sh
```

注意：服务监听本机时，GitHub 托管 runner 打不到 127.0.0.1，需要 self-hosted runner 或内网地址。

## 埋点是怎么产生的

两条独立的时间线，正好用来交叉验证：

| 来源 | 时间点 | 谁写 |
|---|---|---|
| 服务内 `deployment` 表 | 容器真正起来的时刻 | `deploy-local.sh` 调 `/api/deployments` |
| GitHub Deployment 记录 | workflow 构建完成的时刻 | `deploy.yml` 里的 `environment: production` |

两者差多少，就是"构建完到真跑起来"的间隔。`baseline-kit` 的 `compare.py` 可以拿这两份数做差异检查。

## 测试

```bash
mvn -B test
```

五个用例锁住口径：lead time 分位数与 Python 参考一致（7.5h / 11.9h）、失败率分母是部署数、缺陷按 id 去重、空窗口返回 null 而非 0、时间倒挂被拒。

## 已知限制

- H2 文件库，单机单进程，不支持多实例
- 没有鉴权，只监听本机或内网，不要暴露公网
- "部署"目前是本机容器重启，没有真实流量入口
- 缺陷数据要手工 POST 或用 Issues 导出后灌入，还没接自动化
