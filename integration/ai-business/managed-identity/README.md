# 专属数据面的芋道托管身份

本模式在 v0.1.0 之后开发。工作台、创作坊与助手使用同一芋道员工及套餐权限，Python 按员工与应用空间自动创建内部资源所有者。网页与移动端使用同一助手接口。合同审核继续使用该发布已绑定的 APP 和员工范围。已有 APP、旧工作台人员映射可保留在原配置。开启托管模式会使用新的资源空间。

## 从新租户开始

1. 在 Java 仓按 `sql/mysql/README-ai.md` 完成初始化。标准 Compose 首装按清单加载基础和 AI 表；已有库用增量入口，分库时分别生成 `system` 和 `ai` SQL。完成菜单注册后，平台管理员在芋道创建套餐和租户，部署该租户专属的 Yuxi 实例。
2. 为每套数据面生成互相独立的身份签名密钥、执行回查密钥及实例 ID。API 配置 `YUXI_INSTANCE_ID`、`YUXI_STUDIO_TENANT_ID`、`YUXI_STUDIO_SIGNING_KEY`。API 和 worker 均配置相同实例和租户 ID、`YUXI_YUDAO_AUTHZ_KEY` 及 `YUXI_YUDAO_AUTHZ_URL`，回查地址指向 Java 服务的 `/admin-api/ai-platform/internal/authorize-run`。worker 只需要回查密钥。生产环境将引擎和此回查服务放在受控网络内并使用 HTTPS。
3. 运行新镜像的标准 app-init，再启动同版本 API 和 worker。业务 schema 从 2 升到 3，知识库 schema 为 2。升级前先保存数据库，v0.1.0 与业务 schema 3 应使用各自匹配的数据面。
4. 用以下配置发布租户入口。模型和共享的写作 Agent 可由获得对应管理权限的租户管理员在芋道工作台设置。初次授权和模型发布均独立于员工开户。
5. 通过芋道 System 创建用户、角色并分配菜单。聊天员工通常需要 `chat:view` 和 `chat:write`（完整前缀为 `ai-platform:studio:`）、`ai-platform:creation:use`、`ai-platform:assistant:use`、`ai-platform:usage:query`。租户套餐也需要包含这些菜单及其父目录。在后台“我的模型用量”查看自己的记录。具有资源维护职责的角色可分配工作台的“管理有权维护的 AI 资源”，实例级管理员可分配“管理租户专属引擎”，同时分配具体菜单动作。这些权限全部由 System 发放。模型供应商、业务 MCP 和个人第三方 OAuth 继续按实际集成配置。

```yaml
yudao:
  ai-studio:
    tenants:
      101:
        managed-identity: true
        origin: ${TENANT_ENGINE_ORIGIN}
        instance-id: ${TENANT_ENGINE_INSTANCE}
        signing-key: ${TENANT_SIGNING_KEY}
        run-authorization-key: ${TENANT_RUN_AUTHORIZATION_KEY}
        test-pricing: false
  ai-workshop:
    base-url: ${DEFAULT_ENGINE_ORIGIN}
    tenants:
      101:
        managed-identity: true
        agents:
          writing: writing-fixture
        assistants:
          support: default-chatbot
```

工作台、创作、助手各自拥有会话、记忆和工作文件。托管的本地账号持久角色为普通用户，资源管理上限只在签名工作台请求内生效。部门在访问及模型或工具操作前按 System 当前组织刷新。未分配部门的员工各有独立范围。应用授权失效会阻止后续模型或工具调用，已发给供应商的请求可能已经产生用量。

## 用量与验收

引擎在同一事务中保存待同步回执。Java 成功入账后按版本确认，丢失确认允许重复投递。直接模型操作、自动标题、上下文摘要和来源标注有各自记录。缺有效用量时先显示待核对，后续完整回执可补齐。已确认回执保留在引擎供核对。试算采用固定版本 `test-cny-v1`，仅在明确配置试算的租户产生金额。独立计价的嵌入、重排、OCR、第三方工具及供应商内部重试需通过相应供应商凭证对账。

在新租户的专属数据面中，给两名芋道员工分配上述员工权限，发布示例中的写作 Agent 和客服入口。下列脚本通过正式网关分别发起三个业务空间的模型运行并检查员工隔离和用量。账号文件使用 `employee1`、`employee2` 两个对象，每项包含 `tenant`、`tenantId`、`username` 和 `password`。使用能报告完整 Token 的测试模型。

```sh
python3 ai-business/managed-identity/check.py --portal "$PORTAL_URL" --accounts "$TEST_ACCOUNTS"
```

## 合成企业验收记录

2026-12-06 在独立端口，以芋道 System 的租户、套餐、用户、角色 API 创建租户 81003 并授权。租户管理员从芋道工作台配置本地模型并发布写作 Agent。最后新增的一名员工首次操作前，在 Yuxi 中的关联身份数为 0。仅从芋道门户发起三个业务场景，确认了以下结果。

| 入口 | 引擎回执 | Token |
| --- | --- | ---: |
| 工作台 | 默认 Agent 对话和自动标题各一次 | 15,240 |
| 创作坊 | 写作 Agent 一次 | 7,013 |
| 企业助手 | 客服入口一次 | 15,161 |

四条回执均已确认。Java API 和 PostgreSQL 按员工、空间、Run、操作逐条一致，共 37,414 Token，本地测试价为 0.37414000 CNY。另一名员工无法读取这三个会话。停止专属测试 worker、提交新任务、通过 System 撤销助手权限后再恢复 worker，入口返回 403，原已排队任务失败，模型操作数为 0。浏览器从正常网关登录、打开“我的模型用量”看到了三个应用的流水。上述数字是合成输入的实测样本。

常用门户独立运行 v0.1.0。验证机上的新租户服务在验收后停止，数据库、配置和复验资料保留，以免第三套完整数据面争用日常服务内存。

## 跨工程代码约定

- Java 从已认证的 System 上下文取得租户和员工。页面可见、按钮可用及业务对象可操作各有对应检查，敏感写入和恢复执行需在服务端复核。员工用量查询限定本人和租户。
- Python 保留模型事实和用量完整性。Java 在持久化入账后确认对应版本。新增计费路径要覆盖重复投递、缺失用量、错误员工和错误租户。
- PC 和移动端使用服务端公布的助手、模型与权限。增加功能时分别验收浏览器、独立 H5、目标构建和真机；记录实际测到的终端。
- 修改网关、SQL 或菜单时，将页面组件、接口路由、权限标识和数据库安装清单一并核对。Java 使用模块的 Maven 测试，Python 使用 Ruff、pytest 及真实 PostgreSQL 迁移测试，Vue 使用类型检查、ESLint、Prettier 和组件测试。
