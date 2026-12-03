# 让别的仓库往度量服务报数

服务只做接收端，任何仓库都能往里写。两种接法，按你的部署位置选。

## 前置：先确认能连上

```bash
curl -s http://<服务地址>:18080/api/ping
# {"ok":true,"app":"metrics-service"}
```

如果服务只在本机跑，GitHub 托管的 runner **打不到** `127.0.0.1`。这时只有两条路：
用 self-hosted runner，或者把服务放到内网某个固定地址。

## 接法一：CI 里直接 POST（推荐）

把这段加到目标仓库的 `.github/workflows/deploy.yml` 末尾，替换 `<服务地址>` 与 `<服务名>`：

```yaml
      - name: 上报部署事件
        if: success()
        run: |
          curl -sf -X POST "http://<服务地址>:18080/api/deployments" \
            -H 'Content-Type: application/json' \
            -d "{
              \"service\": \"<服务名>\",
              \"sha\": \"${{ github.sha }}\",
              \"promotionId\": \"gh-${{ github.run_id }}\",
              \"committedAt\": \"$(git show -s --format=%cI ${{ github.sha }})\",
              \"deployedAt\": \"$(date -u +%Y-%m-%dT%H:%M:%SZ)\",
              \"failed\": false,
              \"requirementAt\": null
            }"
```

要点：

- `deployedAt` 必须是**真正生效**的时刻，不是流程开始的时刻
- `requirementAt` 有就填（issue 创建时间 / PRD 定稿时间），没有就 `null`，
  不要用 commit 时间冒充，那会把交付时间算成流水线时间
- 部署失败时也可以报一条，`"failed": true`，失败率的分母才是真实的部署数

## 接法二：部署机上跑脚本

如果发布动作发生在一台能连到服务的机器上：

```bash
SERVICE=order-svc REQUIREMENT_AT=2026-12-03T09:00:00Z ./scripts/deploy-local.sh
```

`SERVICE` 不传时默认取当前仓库 origin 的名字。

## 报完之后怎么验

```bash
curl -s "http://<服务地址>:18080/api/deployments?limit=5"   # 看有没有进来
curl -s "http://<服务地址>:18080/api/metrics?days=84"       # 看指标有没有动
```

没进来先查三处：服务是否可达、`deployedAt` 是否在窗口内、`service` 名字是否和预期一致
（不同仓库最好用不同名字，否则会混成一条线）。
