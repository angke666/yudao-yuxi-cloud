# yudao-yuxi-cloud

基于芋道 Cloud 的企业应用后端，与芋道 Vue 3 管理端、Yuxi Agent 引擎配套使用。Java 负责登录、租户、员工权限和业务事务；Python 负责 Agent 执行、知识检索与工具调用。员工通过同一个管理后台使用工作台、创作坊、企业助手和合同审核。

## 三个独立工程

| 仓库 | 职责 | 上游源码 |
| --- | --- | --- |
| [yudao-yuxi-cloud](https://github.com/angke666/yudao-yuxi-cloud) | Java 管理面、网关、业务事务与引擎接入 | [YunaiV/yudao-cloud](https://github.com/YunaiV/yudao-cloud) |
| [yudao-yuxi-admin-vue3](https://github.com/angke666/yudao-yuxi-admin-vue3) | 员工管理后台、移动 H5 与基础移动客户端 | [yudaocode/yudao-ui-admin-vue3](https://github.com/yudaocode/yudao-ui-admin-vue3) |
| [yudao-yuxi-agent-python](https://github.com/angke666/yudao-yuxi-agent-python) | Python API、worker、知识库与工具执行 | [xerrors/Yuxi](https://github.com/xerrors/Yuxi) |

三个仓保留各自的 Git 历史、依赖和许可，放在一个普通目录下，不需要外层 Git 总仓或单独的资料仓：

```text
yudao-yuxi/
├── yudao-yuxi-cloud/
├── yudao-yuxi-admin-vue3/
└── yudao-yuxi-agent-python/
```

跨仓安装说明、组件版本锁、业务接入模板和验收脚本直接维护在本仓的 [integration](integration/README.md)。历史研究与本机试验资料不属于安装依赖。

## 获取代码

```sh
mkdir yudao-yuxi
cd yudao-yuxi
git clone --branch main https://github.com/angke666/yudao-yuxi-cloud.git
python3 yudao-yuxi-cloud/integration/workspace/checkout.py --destination .
```

恢复脚本按后端提交随附的[版本锁](integration/workspace/repositories.json)取得匹配的前端和引擎；已有目录只核对版本，不覆盖改动或切换分支。后端版本由当前检出的提交确定，不在自己的组件锁里重复锁定自己。

复现公开稳定版时将 `main` 换成 `v0.2.0`。稳定版与开发分支的功能及验证范围分别见[发行验证](integration/VALIDATION.md)，不要混用不同版本的 API、worker 和数据库初始化程序。[三个工程的编辑器工作区](integration/yudao-yuxi-vue-pro.code-workspace)

## 代码结构

| 路径 | 内容 |
| --- | --- |
| [yudao-gateway](yudao-gateway/) | 网关与路由 |
| [yudao-module-system](yudao-module-system/) | 员工、租户、菜单与权限 |
| [yudao-module-infra](yudao-module-infra/) | 基础设施 |
| [yudao-module-ai-platform](yudao-module-ai-platform/) | Yuxi 接入、助手、创作、合同与用量接口 |
| [sql/mysql](sql/mysql/README-ai.md) | MySQL 首装与幂等增量入口 |
| [script/docker-compose](script/docker-compose/README.md) | 基础服务体验环境 |
| [integration](integration/README.md) | 三仓集成、业务模板、版本锁及验收 |

其余业务模块沿用芋道上游结构，按实际业务选择。默认 AI 执行引擎是 Yuxi；旧 Java AI 只在 `legacy-ai` 配置下构建，RAGFlow 是保留的可选模块，不是第四个工程，也不在默认聚合构建及默认 AI 路由中。

## 构建与部署

后端的 Java 目标版本由根 [pom.xml](pom.xml) 定义为 17；使用 Maven。从本仓根目录构建网关与 AI 接入服务：

```sh
mvn -pl yudao-gateway,yudao-module-ai-platform/yudao-module-ai-platform-server -am package
```

部署按以下顺序准备：

1. 按 [MySQL 安装说明](sql/mysql/README-ai.md)区分新库、已有库及同库／分库。含删除表语句的基础初始化脚本只能对空库使用。
2. 按 [Compose 说明](script/docker-compose/README.md)准备基础服务，或使用已有基础设施。该编排不包含完整 AI 接入服务和 Python 数据面。
3. 按 [托管员工接入](integration/ai-business/managed-identity/README.md)配置租户专属数据面、模型和员工授权。Python API、worker 与 app-init 使用同一版本；升级前备份 MySQL 与 PostgreSQL。
4. 按[前端说明](https://github.com/angke666/yudao-yuxi-admin-vue3)构建员工门户，浏览器与 `/admin-api` 同域部署；内嵌工作台从同级 Python 仓构建。
5. 使用各业务目录下的验收程序核对对应部署，不把历史测试结果当作新环境已通过。

模型密钥、应用密钥和数据库密码由私有配置或环境变量提供，不提交到 Git。微信小程序及 App 的构建记录不代表真机、签名或渠道发布已验收。

## 业务接入

- [AI 工作台与菜单权限](integration/ai-business/native-studio/README.md)
- [企业助手、工具与移动入口](integration/ai-business/enterprise-assistants/README.md)
- [创作坊](integration/ai-business/creation/README.md)
- [合同审核与人工确认](integration/ai-business/contract-review/README.md)
- [开发约定](AGENTS.md)

## 来源与许可

本仓基于 [芋道 Cloud](https://github.com/YunaiV/yudao-cloud)，当前工作树采用其 `master-jdk17` 代码线；配套前端与引擎的上游见工程表。自有集成代码采用 [MIT 许可](LICENSE)。上游版权声明、源码中的许可头及[上游许可副本](integration/upstream-licenses/)保留；第三方依赖和模型分别遵守各自的许可。
