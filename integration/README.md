# yudao-yuxi-vue-pro

基于芋道 Cloud、芋道 Vue 3 和 Yuxi 的企业 Agent 应用框架。产品自有集成与示例使用 [MIT 许可](LICENSE)，上游版权声明、依赖与模型的许可分别保留。三个公开仓库使用 `main` 开发。

| 工程 | 职责 |
| --- | --- |
| [yudao-yuxi-cloud](https://github.com/angke666/yudao-yuxi-cloud) | Java SaaS、员工身份、租户和菜单权限、合同确认和业务事务。当前集成说明及验收程序在该仓库的 integration 目录。 |
| [yudao-yuxi-admin-vue3](https://github.com/angke666/yudao-yuxi-admin-vue3) | 员工 Web 门户、移动 H5，以及可构建为 App 与微信小程序的基础 Agent 客户端。 |
| [yudao-yuxi-agent-python](https://github.com/angke666/yudao-yuxi-agent-python) | Yuxi 原生管理页面、Python API/worker、LangGraph、知识检索和工具执行。 |

## 取得匹配的三个工程

```sh
mkdir yudao-yuxi-vue-pro
cd yudao-yuxi-vue-pro
git clone --branch main https://github.com/angke666/yudao-yuxi-cloud.git
python3 yudao-yuxi-cloud/integration/workspace/checkout.py --destination .
```

Java 后端就在当前仓库，运行本目录 ai-business 下的程序时先进入 integration。已检出的 Java 提交确定这次发行。脚本使用该提交随附的[版本清单](workspace/repositories.json)检出匹配的 Vue 与 Python 提交，并保留后续跟随 main 升级的能力。已有工作目录仅核对版本。[多工程工作区](yudao-yuxi-vue-pro.code-workspace)

## 使用入口

- **完整原生工作台**复用 Yuxi Vue 页面，桌面从芋道菜单进入，移动浏览器使用 `/m/workbench`。模型选择、原生对话、知识管理、工具和用量访问受角色及引擎资源约束。[部署及权限](ai-business/native-studio/README.md)
- **轻量客服**使用 `/m/agent`，可切换获准的企业客服与内部服务台、多轮问答、流式输出、工具卡、人工审批，以及选择管理员为该助手开通的模型。[Agent 配置](ai-business/enterprise-assistants/README.md)
- **移动应用管理**位于芋道独立菜单，可以按租户发布员工端品牌、首页入口、协议和 Android / iOS 版本策略，支持历史恢复。[安装与授权](https://github.com/angke666/yudao-yuxi-admin-vue3/tree/main/mobile#配置发布)
- **基础移动 App 与小程序**使用单独的 uni-app 界面，保留芋道登录与租户边界，复用轻量助手 API。[移动工程与构建方法](https://github.com/angke666/yudao-yuxi-admin-vue3/tree/main/mobile)
- **合同审核**实际查询登记簿 MCP 与授权知识库，人工确认和工单在同一数据库事务提交。[合同接入](ai-business/contract-review/README.md)
- **员工创作坊**支持写作、翻译和思维导图的流式生成、历史与导出。[部署说明](ai-business/creation/README.md)

本版移动入口使用员工身份。客户会员、匿名访客和人工客服转接需要对应业务接入。示例使用合成企业和本地模型。[验收记录](VALIDATION.md) · [基础 Agent App 的 H5 实测](evidence/agent-app.png)
