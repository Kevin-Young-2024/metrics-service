# 运行手册

服务不大，但出事时不该翻代码。这里只写四件事：怎么起、怎么停、怎么回滚、怎么录数据。

## 起停

```bash
./scripts/deploy-local.sh          # 构建 + 重建容器 + 写部署事件
docker compose up -d               # 只起容器，不重新构建
docker compose down                # 停掉，数据留在 ./data
docker compose logs -f --tail=100  # 看日志
```

端口默认 18080（8080 在本机常被占）。要换：`METRICS_PORT=18081 ./scripts/deploy-local.sh`。

## 回滚

镜像按 commit 打标签，回滚就是换标签再起：

```bash
git log --oneline -5                       # 找到要回到的 sha
git checkout <sha> && ./scripts/deploy-local.sh
```

容器起来后看板立刻反映旧版本的行为，但**数据库不动**：已写入的事件不会被回滚撤销。
这是有意的，事件是事实，不该因为代码回退而消失。

## 录数据

部署事件由 `deploy-local.sh` 自动写。缺陷要手工录：

```bash
./scripts/seed-defect.sh D-1001 order-svc pre   # 上线前发现
./scripts/seed-defect.sh D-1002 order-svc post  # 上线后发现
```

第三个参数只认 `pre` / `post`。写错了接口返回 400，不会静默入库。

## 数据重置

```bash
docker compose down && rm -rf data && docker compose up -d
```

`./data/metrics.mv.db` 是全部历史，删了就没了。演示数据一般化之后建议重置一次，避免人为标记的失败记录影响真实失败率。

## 想在宿主机上直接看数据

容器在跑时，**不能**在宿主机再起一个实例读同一个 `./data/metrics`。原因是 H2 的
`AUTO_SERVER` 会把容器内网地址（如 `172.18.0.2:41551`）写进锁文件，宿主机连不到；
而且容器内路径 `/app/data/metrics` 与宿主机路径对不上，库名也不同，连上了也不是同一个库。

可行做法是复制一份数据再读：

```bash
docker compose stop            # 必须停，运行中复制可能拿到半写状态
cp -r data data-verify
docker compose start
java -jar target/metrics-service-0.1.0.jar \
  --server.port=18081 \
  --spring.datasource.url=jdbc:h2:file:./data-verify/metrics
```

读完后把 `data-verify/` 删掉（已在 .gitignore 里）。这只是只读分析，不要往副本里写东西，
否则两份数据会分叉。

## 什么时候该换库

H2 文件库只适合单实例。出现下面任一情况就该换 PostgreSQL：

- 要同时跑两个以上实例
- 要对接 BI / 报表工具直接查库
- 事件量上万，文件库开始变慢

换库的改动集中在三处：`application.yml` 的 `datasource`、`schema.sql` 的方言（
`MERGE INTO ... KEY()` 要改成 `ON CONFLICT`）、`pom.xml` 去掉 H2 加驱动。
业务代码用的是 `JdbcTemplate`，不用动。

## 出问题先看这三处

| 现象 | 先查 |
|---|---|
| 容器起来又立刻退出 | `docker compose logs` 里的 `Caused by`，多半是 H2 文件被占用或端口冲突 |
| 报 `Connect timed out: 172.18.x.x` | 有第二个进程在抢同一个库文件，见上节"想在宿主机上直接看数据" |
| 看板打不开但 `/api/ping` 正常 | 浏览器缓存，或 `index.html` 没随镜像更新（`docker compose build --no-cache`） |
| 指标全是 N/A | 窗口内没有事件。先看 `/api/deployments` 有没有数据，再看 `days` 参数 |

## 这套东西不做什么

- 不做鉴权，只监听本机
- 不做多实例，H2 文件库单进程
- 不做数据修正接口，写错了只能重置

前两条在推广前必须解决，第三条是故意的：事件一经写入就不该被改，错的就再写一条正确的。
