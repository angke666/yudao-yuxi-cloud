# 三仓集成与部署

本目录是后端仓内直接维护的集成源码，不再从外层资料仓导出。项目总览见[后端 README](../README.md)；版本锁、业务模板和验收程序的变更在后端仓提交，历史调研不作为运行依赖。

基于芋道 Cloud、芋道 Vue 3 和 Yuxi 的企业 Agent 应用框架。产品自有集成与示例使用 [MIT 许可](LICENSE)，上游版权声明、依赖与模型的许可分别保留。三个公开仓库使用 `main` 开发。

| 工程 | 职责 |
| --- | --- |
| [yudao-yuxi-cloud](https://github.com/angke666/yudao-yuxi-cloud) | Java SaaS、员工身份、租户和菜单权限、合同确认和业务事务。当前集成说明及验收程序在该仓库的 integration 目录。 |
| [yudao-yuxi-admin-vue3](https://github.com/angke666/yudao-yuxi-admin-vue3) | 员工 Web 门户、移动 H5，以及可构建为 App 与微信小程序的基础 Agent 客户端。 |
| [yudao-yuxi-agent-python](https://github.com/angke666/yudao-yuxi-agent-python) | Yuxi 原生管理页面、Python API/worker、LangGraph、知识检索和工具执行。 |

三仓统一标签为 `v0.2.0`。本版支持专属数据面的员工自动开户、运行授权及工作台、创作坊和企业助手的模型计量。[托管员工接入](ai-business/managed-identity/README.md) · [发行验证](VALIDATION.md)

## 取得匹配的三个工程

```sh
mkdir yudao-yuxi
cd yudao-yuxi
git clone --branch v0.2.0 https://github.com/angke666/yudao-yuxi-cloud.git
python3 yudao-yuxi-cloud/integration/workspace/checkout.py --destination .
```

使用开发版时在上例将 `--branch v0.2.0` 改为 `--branch main`，后续命令会读取该提交随附的组件版本锁。

Java 后端就在当前仓库，运行本目录 ai-business 下的程序时先进入 integration。已检出的 Java 提交确定这次发行。脚本使用该提交随附的[版本清单](workspace/repositories.json)检出匹配的 Vue 与 Python 提交，并保留后续跟随 main 升级的能力。已有工作目录仅核对版本。[多工程工作区](yudao-yuxi-vue-pro.code-workspace)

新安装或已有库补装请先按[MySQL 初始化说明](../sql/mysql/README-ai.md)选择同库或分库入口。升级前备份 MySQL 和每个数据面的 PostgreSQL，停止旧 API 和 worker，使用同版本 app-init 将业务 schema 2 升至 3，再启动 v0.2.0 的各 Python 服务。回退 v0.1.0 时应使用迁移前的数据库恢复点。生产容量、会员产品和真实扣费按各自业务验收。

## 默认功能和升级

默认 Maven 配置及网关使用 Python 引擎。新建 MySQL 的基线将旧 SpringAI 目录禁用。已有部署选择默认模式时，在 System 数据源执行 `sql/mysql/ai-platform-default-menus.sql`，再通过套餐和角色分配工作台、创作坊与移动入口。旧子菜单、历史数据和单项设置均保留。明确选择旧 Java AI 的部署需要构建 `-Plegacy-ai`、运行对应服务、配置网关 `YUDAO_LEGACY_AI_ROUTES=true`，并在菜单管理中启用原目录及所需授权。

| 已接入的能力 | 维护位置 |
| --- | --- |
| 多个业务 Agent、绑定模型和提示词、知识库、Skill、MCP、工具清单、会话与 Token 用量 | 芋道 AI 工作台独立菜单。个人空间可查看和管理个人长期记忆，聊天中可观察协作树。 |
| 企业员工多入口、模型别名和工具卡 | Java 服务端绑定租户助手代号，客户端获取可见 Agent 的名称与描述，移动应用管理维护首页发布内容。 |
| 写作、翻译、思维导图、合同审核 | 创作坊与合同审核页面；合同使用知识和登记簿工具，经人工确认后建立工单。 |
| 原 Java 绘图、视频、音乐、PPT、语音、短剧、通用工作流画布 | 默认单引擎发行没有提供这些原应用的等价入口。可分别接入业务工具或开发新的 Python 执行图。 |

业务流程采用代码优先方式。确定性规则与工单事务由业务服务维护；需要自定义 Agent 节点或分支时，在 Python 的 BaseAgent 执行后端中构建 LangGraph。开发时可从实际编译对象导出只读拓扑，例如在已准备好 context 的开发测试中：

```python
from pathlib import Path

compiled = await agent.get_graph(context=context)
Path("agent-flow.mmd").write_text(compiled.get_graph().draw_mermaid(), encoding="utf-8")
```

[服务台示例的只读执行拓扑](evidence/helpdesk-flow.svg)来自该 Agent 本轮测试运行的配置快照与当前代码重新构图，包含 12 个节点和 14 条边。拓扑展示代码定义的候选执行路径。运行时的实际委派、工具结果、人工确认与模型用量分别在协作会话、工具卡和用量页面回读。默认菜单继续关闭旧 SpringAI 工作流画布。

在开发分支上，可为聊天角色绑定业务工具，也可在助手发布清单中指定自己的 `backend_id`。有固定次序的业务可把编译好的子图作为父图节点；需要人工确认的工具名可通过部署变量 `YUXI_REQUIRED_APPROVAL_TOOLS` 登记。客户端通过工具卡读回已配置的业务回执字段。[自定义后端与嵌套子图示例](https://github.com/angke666/yudao-yuxi-agent-python/blob/main/docs/agents/agent-backend-development.md) · [工具审批配置](https://github.com/angke666/yudao-yuxi-agent-python/blob/main/docs/agents/tools-system.md)

接入新业务可从[可运行清单和接入流程](ai-business/enterprise-assistants/README.md#新接一个业务-agent)开始。生产部署按 Python 仓的[固定镜像发行与就绪检查](https://github.com/angke666/yudao-yuxi-agent-python/blob/main/docs/advanced/deployment.md)操作。

## 使用入口

- **完整原生工作台**复用 Yuxi Vue 页面，桌面从芋道菜单进入，移动浏览器使用 `/m/workbench`。模型选择、原生对话、知识管理、工具和用量访问受角色及引擎资源约束。[部署及权限](ai-business/native-studio/README.md)
- **轻量客服**使用 `/m/agent`，可切换获准的企业客服与内部服务台、多轮问答、流式输出、工具卡、人工审批，以及选择管理员为该助手开通的模型。[Agent 配置](ai-business/enterprise-assistants/README.md)
- **移动应用管理**位于芋道独立菜单，可以按租户发布员工端品牌、首页入口、协议和 Android / iOS 版本策略，支持历史恢复。[安装与授权](https://github.com/angke666/yudao-yuxi-admin-vue3/tree/main/mobile#配置发布)
- **基础移动 App 与小程序**使用单独的 uni-app 界面，保留芋道登录与租户边界，复用轻量助手 API。[移动工程与构建方法](https://github.com/angke666/yudao-yuxi-admin-vue3/tree/main/mobile)
- **合同审核**实际查询登记簿 MCP 与授权知识库，人工确认和工单在同一数据库事务提交。[合同接入](ai-business/contract-review/README.md)
- **员工创作坊**支持写作、翻译和思维导图的流式生成、历史与导出。[部署说明](ai-business/creation/README.md)

本版移动入口使用员工身份。客户会员、匿名访客和人工客服转接需要对应业务接入。示例使用合成企业和本地模型。[验收记录](VALIDATION.md) · [基础 Agent App 的 H5 实测](evidence/agent-app.png)
