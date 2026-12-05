# 受权查询、人工确认和本地工单

员工入口是芋道 Vue 的「AI 创作 → 合同审核」。示例合同编号为 `HT-204`。模型运行在 Yuxi，检索制度库并调用受限的只读合同 MCP。Java 根据同一轮次的调用 ID 匹配真实工具输出，必须同时取得对应合同的状态、流转号与已绑定制度文件的检索结果，才允许员工确认。

## 接入其他业务

`WorkflowStore` 为多个应用共享。每个操作传入从登录上下文取得的租户、员工和逻辑应用标识。运行表保存请求幂等键、输入主题、版本、引擎会话和状态。首次使用时将版本绑定持久化，同一版本的目标发生变化会返回冲突。新运行选取当前版本，历史运行和原意图重试使用原来的版本。安装时为每版发布独立的 Yuxi Agent slug，并保留旧版本的资源和读取授权。引擎管理员仍可在 Yuxi 改定义，生产发行需要约束管理权限和制品变更。

通用确认操作先锁定当前主体的运行。仅当状态为 waiting 时执行领域回调，然后将确认人、时间和回执与领域记录在同一数据库事务内提交。重复确认返回已存回执，工单表另有租户和运行号的唯一键。本例允许有确认权限的发起人确认自己的审核。跨人审批须另设受众和指派策略。领域回调必须使用同一事务的数据源。独立工单服务、外部扣款、发邮件等应使用事务发件箱、对方幂等键与对账。

合同特有的内容集中在 ReviewEngine 和 ReviewController 的领域回调。新增业务实现自己的证据规则和领域命令，复用运行、版本、确认与回执。创作坊继续直接读 Yuxi 首轮作品，两类数据生命周期独立。

## 部署

1. 构建芋道 Cloud 的 gateway 及 ai-platform-server，部署 System、数据库、Redis、Yuxi API/worker 与模型。先运行 `sql/mysql/ai-platform-creation-menu.sql`，再运行 `sql/mysql/ai-platform-workflow.sql`。把页面和按钮分别分配给目标套餐和角色。查询权限为 `ai-platform:review:use`，确认为 `ai-platform:review:confirm`。
2. 在 Yuxi 建立获授权的知识库，完成制度索引，注册可按当前员工凭据返回数据的合同工具 `lookup_contract`。示例工具读取授权用户对应的合成登记簿。使用管理账号按版本创建受限共享的 Agent。发布程序复用该上游版本自带的知识技能。执行 `python3 ai-business/contract-review/publish.py --help` 查看参数。
3. 为使用者绑定个人的 Agent Key 和知识 Key。前端仅持芋道登录身份。部署配置写入服务端密钥存储或受控配置中心。每个租户可独立选择发布版本，并在试用期保留旧 Agent 与知识资源。
4. 部署 yudao-yuxi-admin-vue3，将同域 `/admin-api` 代理至网关。页面支持轮询运行状态、查看制度原文片段、明确确认和历史工单回执。

```yaml
yudao:
  ai-workshop:
    base-url: ${YUXI_BASE_URL}
  ai-review:
    tenants:
      101:
        version: v2
        agent: contract-team-a-v2
        knowledge: ${CONTRACT_KB_ID}
        source: ${CONTRACT_POLICY_FILE_ID}
        employees:
          1001:
            key: ${EMPLOYEE_AGENT_KEY}
            knowledge-key: ${EMPLOYEE_KNOWLEDGE_KEY}
```

接口前缀为 `/admin-api/ai-platform/reviews`。POST 创建，需 UUID 格式的 Idempotency-Key。GET 列出本人最近 30 个运行号。GET /{id} 读取快照，POST /{id}/refresh 查询引擎并推进状态，POST /{id}/confirm 确认并取得稳定工单号。知识库和助手可见性在读取证据、刷新和确认时重新检查。最近记录列表只返回本人运行号。合成示例采用员工级 Yuxi 绑定；大批量开户、凭据轮换与文件级独立撤权还需要专门实现。

## 验收

`accept.py` 通过真实芋道登录检查两租户，start 和 verify 两阶段之间发布新版本并重启接入服务。环境变量 TEST_ACCOUNTS 指向本机合成员工账号文件，TEST_RUN_STATE 保存同一次测试的运行号。浏览器脚本覆盖从登录到建单再刷新回看。丢回执脚本要求单独的本地接入服务副本，向该副本发送确认，独立读取已提交状态后执行测试者提供的重启命令，再从正式入口重试。压测脚本只使用合成测试账号和本地模型。
