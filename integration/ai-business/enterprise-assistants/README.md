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
| GET /catalog/entries | 取本租户绑定与当前引擎身份可见定义的交集，返回 code、name、description，网页与 App 直接使用引擎中的显示名。 |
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

独立 uni-app H5 需要单独运行浏览器验收。部署 `dist/build/h5` 并确认构建时配置的 API 网关可达后，运行 `python3 ai-business/enterprise-assistants/check_uni_h5.py --h5 "$H5_URL" --accounts "$TEST_ACCOUNTS"`。脚本使用合成租户的企业客服、`standard` 模型和已登记的售后编号，完成登录、选择模型、首轮回答与同会话追问。微信和 App 的实际设备验收另行记录。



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

工具卡按公开的调用 ID 对应结果。对状态为 `completed` 且无错误的调用，Java 从 JSON 对象、JSON 字符串或单个 `input_text` 块中的 JSON 对象提取配置的标量字段。多块、非 JSON 或失败的输出保留状态和工具名。业务单据是否生效仍由业务服务的回执确定。

配置示例定义员工可见范围。业务 Agent 需先在 Yuxi 注册工具并设置人工确认。每个调用只有在全部参数能完整展示、引擎也允许同意时才提供同意选项。未公布的字段、嵌套对象、过长值和原始工具输出保留在引擎侧。只有被授权的决定能通过服务端校验。每个 Java 实例的订阅并发上限可按部署资源配置；代理需逐帧转发 text/event-stream。

使用 check_stream.py 的 --portal 和 --accounts 参数可以验收真实增量、断线恢复、员工角色及租户隔离。此测试使用上文的合成客服、标准模型别名和账号。

## 新接一个业务 Agent

```mermaid
flowchart LR
  PC[芋道员工网页] --> J[Java 租户与员工鉴权]
  App[移动首页快捷入口] --> J
  J -->|租户助手代号 → 已发布 slug| E[Yuxi Agent 定义]
  E --> G[执行后端与 LangGraph]
  G --> K[获准的知识库]
  G --> T[内置工具、MCP、Skill]
  G --> C[按权限选择其他 Agent 协作]
  W[原生智能体管理页面] -->|在绑定的工作台实例维护| D[模型、提示词、资源与共享范围]
  D -.->|同数据面直接使用；跨实例显式发布| E
```

1. **创建定义。** 在“AI 工作台 → 智能体管理”新建角色，选择执行后端、模型、提示词、知识库、工具、MCP 和 Skill；设定读取与维护范围。模型选择、资源权限、个人记忆和会话快照分别生效。可以用同一个 ChatbotAgent 后端创建多个业务角色。需要专门的图、节点和分支时，在 Python 实现 BaseAgent 并注册 backend_id。[Agent 配置](https://github.com/angke666/yudao-yuxi-agent-python/blob/main/docs/agents/agents-config.md) · [新增执行后端](https://github.com/angke666/yudao-yuxi-agent-python/blob/main/docs/agents/agent-backend-development.md)
2. **发布到目标引擎。** 工作台的租户专属实例与企业助手使用的 Yuxi APP 可能位于不同数据面。员工入口绑定的 slug 必须存在于 Java 配置的 ai-workshop.base-url，并对该 APP 的凭据所有者可运行。跨实例时显式发布定义，并使用目标实例实际资源 ID。可复制本目录的 business-agent.example.json，填写业务代号、模型以外的资源清单和提示词。以下命令使用受限共享范围，已有定义与清单不符会拒绝覆盖，升级时采用新版本前缀。

   ```sh
   python3 ai-business/enterprise-assistants/publish.py --url "$YUXI_URL" \
     --token-file "$OWNER_TOKEN_FILE" --prefix team-v1 --model "$YUXI_MODEL_ID" \
     --definition ai-business/enterprise-assistants/business-agent.example.json
   ```

   清单顶层的 `backend_id` 默认是 `ChatbotAgent`。业务有固定步骤或嵌套子图时，先将顶层后端注册并部署到目标 API 和 worker，再把清单的 `backend_id` 改为该注册标识。登录目标引擎后可从 `GET /api/agent/backends` 查看 API 已加载的标识。发布器回读已保存的后端、上下文和共享范围。同一 slug 已使用其他后端时会报告冲突，切换后端应采用新的版本前缀发布，再更新员工入口绑定。

3. **开放入口。** 将返回的 `service-guide: team-v1-service-guide` 加到目标租户的 assistants 配置，按需配置模型别名。具有企业助手使用权的员工可从网页或移动选择器进入。移动应用管理可配置默认助手和多个按序命名的快捷入口，均复用同一聊天页。当前开通粒度是租户助手目录及员工使用权限；资源共享、工具执行身份和数据权限还需在引擎和业务服务中配置。
4. **维护工具。** Python 内置工具用 `@tool` 声明并由 builtin 包显式导入；“工具管理”展示目录、参数及说明。远程业务服务可提供 MCP，在“MCP 连接”维护服务、凭据和工具开关；再在各 Agent 配置中选择需要的工具。可复用操作指南作为 Skill 管理。业务服务对写操作校验当前主体、幂等和审批，员工工具卡只发布已配置的字段。[工具开发规范](https://github.com/angke666/yudao-yuxi-agent-python/blob/main/docs/agents/tools-system.md) · [MCP 配置](https://github.com/angke666/yudao-yuxi-agent-python/blob/main/docs/agents/mcp-integration.md)
5. **验收。** 用已授权员工完成两轮问答，回读历史与用量；用另一租户及未开通角色核对拒绝；含工具的 Agent 检查实际调用、允许展示的字段和重复确认；含知识的 Agent 用刚索引的合成资料核对引用。上线前分别验证网页与所需发布渠道。

**个人记忆。** 原生工作台从“个人空间 → 个人记忆”查看开关和工作区的 `/agents/MEMORY.md`。记忆按引擎用户保存，同一身份的新主会话可读取。用户明确要求记住时，模型可以调用 remember_memory；打开历史会话继续聊则使用会话历史和 checkpoint。APP 终端用户按 APP、凭据所有者及员工标识映射为独立身份，原生工作台的人类账号与轻量助手不会自动共享同一份个人记忆。轻量端目前提供会话和工具卡，记忆文件维护入口在原生工作台。企业公用制度归知识库维护。

**可视化范围。** 角色目录与配置表单用于设计业务 Agent；协作树用于观察运行中的父子会话、委派和等待。通用拖拽节点画布仍属于旧 Java 工作流，没有纳入默认单引擎菜单。多个员工首页入口、协作树和工作流画布承担不同职责。[会话协作](https://github.com/angke666/yudao-yuxi-agent-python/blob/main/docs/agents/session-cooperation.md)

可在合成租户运行跨会话和协作验收。用 `check_agent_foundation.py --url "$YUXI_URL" --app-key-file "$APP_KEY_FILE" --agent "$AGENT_SLUG"` 检查明确写入、全新会话回忆和不同终端用户隔离。追加 `--delegate "$HELPDESK_SLUG" --task '设备报修服务编号是什么？' --expected IT-826` 可检查子会话实际绑定的业务角色及回执。测试会产生新的测试身份和会话并使用配置的模型。

## 用户意图与助手选择

员工从网页或移动端进入客服、内部服务台等入口时，Java 先检查芋道权限，再按当前租户将入口代号映射到已发布的 Agent。创建会话时，Java 将确定的 `agent_id` 传给 Yuxi。[入口与会话创建](https://github.com/angke666/yudao-yuxi-cloud/blob/v0.2.0/yudao-module-ai-platform/yudao-module-ai-platform-server/src/main/java/cn/iocoder/yudao/module/aiplatform/controller/admin/AssistantController.java#L142-L157)

进入 Agent 后，Yuxi 用配置的模型、提示词、技能和工具构建执行图。模型结合会话上下文选择直接回答或发起工具调用。例如，“差旅报销上限是多少”进入内置知识库问答后，预加载的知识库技能会指导模型检索员工可读的制度，需要时打开原文。运行时在提供工具和执行调用时检查授权。[执行图](https://github.com/angke666/yudao-yuxi-agent-python/blob/v0.2.0/backend/yuxi/modules/agents/runtime/agent_backends/chatbot/graph.py#L87-L119) · [知识库技能](https://github.com/angke666/yudao-yuxi-agent-python/blob/v0.2.0/backend/yuxi/modules/extensions/skills/builtin/knowledge-base/SKILL.md) · [工具授权](https://github.com/angke666/yudao-yuxi-agent-python/blob/v0.2.0/backend/yuxi/modules/agents/runtime/middlewares/authorization.py#L45-L58)

启用协作后，Agent 可用 `list_agents` 读取可调用助手的职责，再用 `create_session` 指派子任务。要提供统一的企业 AI 入口，业务方还需定义各助手的职责、问题含糊时如何追问，以及何时转人工。验收分流准确率时，应使用标有预期去向的真实业务问法；单次工具调用成功只能验证该次执行。[协作机制](https://github.com/angke666/yudao-yuxi-agent-python/blob/v0.2.0/backend/yuxi/modules/agents/runtime/middlewares/cooperation.py#L20-L30)
