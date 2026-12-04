# yudao-yuxi-vue-pro

三个工程组成一套带 Agent 的企业 SaaS。芋道 Cloud 管理租户、员工、权限、审批与业务事务。Yuxi 的 Python API 和 worker 执行模型、知识检索和工具。Vue 3 员工门户和手机 H5 共用同一套服务端接口。

| 工程 | 职责 | 公开源码 |
| --- | --- | --- |
| yudao-yuxi-cloud | Java / Maven，包含 SaaS 接入服务与合同复核工单 | [Java 后端](https://github.com/angke666/yudao-yuxi-cloud/tree/product) |
| yudao-yuxi-admin-vue3 | Vue 3 员工门户、企业客服、手机 H5 | [Vue 前端](https://github.com/angke666/yudao-yuxi-admin-vue3/tree/product) |
| yudao-yuxi-agent-python | Yuxi v0.8.0 / Python / LangGraph，引擎和可选管理前端 | [Agent 引擎](https://github.com/angke666/yudao-yuxi-agent-python/tree/product) |

此集成入口位于 Java 仓库的 **workspace** 分支，三个工程的默认开发代码在各自的 **product** 分支。上游代码来自 [芋道 Cloud](https://github.com/YunaiV/yudao-cloud)、[芋道 Vue 3](https://github.com/yudaocode/yudao-ui-admin-vue3) 和 [Yuxi](https://github.com/xerrors/Yuxi)。三个上游的许可证随代码保留。

## 获取固定版本

```sh
git clone --single-branch --branch workspace https://github.com/angke666/yudao-yuxi-cloud.git yudao-yuxi-vue-pro
cd yudao-yuxi-vue-pro
python3 workspace/checkout.py
```

此命令将三个工程检出到并列目录。可打开 [多工程工作区](yudao-yuxi-vue-pro.code-workspace)。运行需要芋道基础服务、Yuxi API 与 worker、模型、数据库及面向测试租户的凭据。首次开通时分配菜单权限并向 Yuxi 安装 Agent。密钥由部署者在服务端配置。

## 已接入的应用

- **企业客服与内部服务台。** 部署时随附两个只读 Agent 模板，可分别绑定每家企业核准的 FAQ。测试覆盖多轮上下文、重复发送、个人历史和跨租户隔离。员工后台的「企业助手」与手机 `/m/agent` 使用相同的 API 客户端。[开通和接口说明](ai-business/enterprise-assistants/README.md)
- **合同审核。** 从登记簿 MCP 和租户制度知识库取得真实工具输出，人工确认后创建复核工单。版本绑定和事务回执由 Java 服务保存。测试覆盖不同企业返回不同事实及重复确认只建一单。[合同模块说明](ai-business/contract-review/README.md)
- **创作坊。** 写作、翻译、思维导图共用 Yuxi 会话、流式事件与 worker。员工可回看、停止、归档和下载。[部署说明](ai-business/creation/README.md)

移动 H5 面向已登录的芋道员工，聊天示例使用轮询更新。公开客户渠道、匿名访客、原生 App、微信小程序和真人客服转接需要对应的身份和渠道适配。合成测试、桌面浏览器的触屏视口验收不能代替企业真实资料、真机兼容和生产容量验收。

[查看手机对话实测截图](evidence/mobile.png) · [固定提交清单](workspace/repositories.json) · [发布验证记录](VALIDATION.md)
