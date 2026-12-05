# 企业客服、内部服务台与移动 H5

员工使用芋道租户账号进入「AI 创作 → 企业助手」，或在手机浏览器打开同域 `/m/agent`。两端使用同一组件、同一员工身份和聊天 API。发布脚本内置 `support`（客服）与可选的 `helpdesk`（内部服务台）两种只读模板。部署者提供本企业核准的简短 FAQ，模板没有预装客户数据。聊天会话和上下文保存在 Yuxi。

## 开通

1. 部署本集成版本的芋道网关、ai-platform-server、System、Vue 前端与 Yuxi API/worker。每家租户准备独立的 Yuxi APP 与绑定该 APP 的 agents Key。
2. 以该 Key 所属维护者的 Yuxi 管理 Token 发布受限共享的 Agent。以下命令使用本机文件，Token 留在部署者环境中。不同版本使用不同前缀。

```sh
python3 ai-business/enterprise-assistants/publish.py \
  --url "$YUXI_URL" --token-file "$OWNER_TOKEN_FILE" --model "$YUXI_MODEL_ID" \
  --prefix team-a-v1 --faq company-faq.txt --internal-faq it-faq.txt
```

3. 将返回的 slug 登记在 Java 服务端的租户配置中。例如：

```yaml
yudao:
  ai-workshop:
    base-url: ${YUXI_BASE_URL}
    tenants:
      101:
        app-id: ${TEAM_A_APP_ID}
        app-key: ${TEAM_A_APP_KEY}
        assistants:
          support: team-a-v1-support
          helpdesk: team-a-v1-helpdesk
```

4. 在 System 库中先执行 `sql/mysql/ai-platform-creation-menu.sql`，再执行 `sql/mysql/ai-platform-assistant-menu.sql`。给员工角色及其租户套餐授予目录和 `ai-platform:assistant:use`。手机端与后台均受服务端权限约束。

## 客户端契约

前缀为 `/admin-api/ai-platform/assistants`，采用芋道员工登录凭据。服务端选择 APP、最终用户及允许的 Agent。自建客户端可使用与示例相同的 TypeScript API，路径为 `src/api/ai-platform/assistant`。

| 操作 | 行为 |
| --- | --- |
| GET /catalog | 当前租户配置的助手代号。首次使用、每次读取和发消息时还核对真实 Agent 可见性。 |
| GET /{code}/sessions | 该员工在这个助手下最近 30 个会话。 |
| POST /{code}/sessions | 传入 text 和 UUID Idempotency-Key，创建会话并发出首条消息。 |
| POST /{code}/sessions/{id}/messages | 用相同格式继续同一会话。网络请求未获确认时重试同一个键。 |
| GET /{code}/sessions/{id} | 返回最近 100 个公开条目的正文、工具卡、待审批信息和会话状态。hasEarlier 表示还有历史。 |
| POST /{code}/sessions/{id}/events | 只读 SSE 订阅。首次发送空对象，断线后传入最近帧的 cursor。snapshot 是持久历史，delta 是消息增量，tool 按声明 ID 更新卡片。gap 表示该执行段的短期事件已过期，以后续快照恢复。renew 提示按游标续订并重新鉴权。 |
| POST /{code}/sessions/{id}/approval | 提交 turnId、waitpointId 和有序 decisions，携带 UUID Idempotency-Key。服务端复核员工、助手、所有调用以及允许的决定，过期等待点返回 409；请回读历史核对，不自动重做。 |

轻量网页、移动 H5、App 和微信小程序都订阅同一份员工会话。每个打开的页面独立持有游标；关闭页面只结束订阅。完整 Yuxi 工作台另有工作区身份和会话。员工客服、获准使用工具的合同审核、流式创作分别有独立的端到端验证。客服模板只读 FAQ，不执行退款、人工转接或建单。会员、匿名访客、会员和访客需使用独立身份与渠道。员工 App 与微信小程序见前端仓 mobile 目录。

## 本机运行验证

`check_chat.py` 验证两家合成企业使用各自的 FAQ，第一家的内部服务台复用同一接口，多轮记忆、重试幂等，以及跨租户、跨员工和跨助手的拒读。需要 httpx、服务端开通及四个测试账号。合成测试中两家企业分别使用售后编号 AC-731、BX-509，内部设备报修使用 IT-826。

`check_mobile.py` 使用 Playwright 的 390 × 844 触屏视口，从员工登录、手机提问、连续追问到桌面后台读取同一会话。测试数据不包含真实客户信息。物理真机、弱网、长文档检索及生产流量需另行验证。

复验时设置 `PORTAL_URL` 为网页同域地址（不含 /admin-api），`TEST_ACCOUNTS` 为私有 JSON 文件。测试账号键为 a-staff、a-studio、a-operator、b-staff，每条包含 tenant（名称）、tenantId、username 和 password。a-studio 是与 a-staff 同租户、有助手权限的另一员工，a-operator 没有助手权限。B 只开通 support。使用者可用自己的合成材料、账号和断言替换示例。

```sh
python3 ai-business/enterprise-assistants/check_chat.py
python3 ai-business/enterprise-assistants/check_mobile.py --portal "$PORTAL_URL" --accounts "$TEST_ACCOUNTS"
```


## 模型选择

轻量 H5、后台助手和基础 uni-app 共用 `GET /{code}/models` 取得当前租户对该助手开放的别名。首轮或后续消息可以传入可选的 `model` 别名，省略时沿用会话或助手配置。未知别名返回 403。Java 转交 Yuxi 的原生模型覆盖字段。引擎负责模型配置、凭据和运行。在部署配置的 `yudao.ai-workshop.tenants[租户ID].assistant-models.助手代号.别名` 中设置已启用的 Yuxi 聊天模型标识。没有配置可选模型时，默认模式依然可用。

## 工具卡与审批

在各租户的 ai-workshop 绑定中选择可展示的字段。工具卡默认显示工具名称和状态。配置后还可展示工具返回的 JSON 对象中指定的标量字段。例如企业自己的建单工具返回 ticket_id 和 status 时，可以只公布这两个字段。

```yaml
yudao:
  ai-workshop:
    max-streams: 64
    tenants:
      101:
        tool-review-fields:
          create_ticket: [subject, queue]
        tool-result-fields:
          create_ticket: [ticket_id, status]
```

配置示例定义员工可见范围。业务 Agent 需先在 Yuxi 注册工具并设置人工确认。每个调用只有在全部参数能完整展示、引擎也允许同意时才提供同意选项。未公布的字段、嵌套对象、过长值和原始工具输出保留在引擎侧。只有被授权的决定能通过服务端校验。每个 Java 实例的订阅并发上限可按部署资源配置；代理需逐帧转发 text/event-stream。

使用 check_stream.py 的 --portal 和 --accounts 参数可以验收真实增量、断线恢复、员工角色及租户隔离。此测试使用上文的合成客服、标准模型别名和账号。
