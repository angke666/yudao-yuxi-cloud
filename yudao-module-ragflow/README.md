# 芋道 Cloud 接入 RAGFlow

**独立 AI 核心部署。** 本模块使用芋道 SaaS 的登录、租户与权限 RPC，自身对接 RAGFlow。构建 Gateway 与本模块即可接入已有的 System 和 Infra。新库在宿主菜单表准备好后，依次执行[核心初始化 SQL](../sql/mysql/ragflow-integration.sql)、[独立工作台菜单](../sql/mysql/ragflow-workspace-menus.sql)和[私有回答产物表](../sql/mysql/ragflow-answer-artifacts.sql)。独立菜单使用宿主分配的 ID，提供 `/ragflow/assistant`、`/ragflow/agents`、`/ragflow/knowledge`、`/ragflow/workflows`、`/ragflow/models`、`/ragflow/studio` 六个入口。宿主管理员把对应目录、页面和按钮加入租户套餐并按角色授权。已装核心的实例补充产物表即可使用导出；芋道原 `ai-server` 及 `ai1_*` 表不参与此部署。本文后段的双服务步骤用于原型对照和迁移。

[隔离验收](acceptance/verify_host_only.py)在授权的本地 MySQL 8 测试容器中创建临时空库和专属用户，启动两个新的回环端口，使用 Spring 标准负载均衡与静态服务发现，并在结束后清理测试库、账号和测试引擎会话。测试复用当前 SaaS 身份、Redis、RAGFlow 与模型。运行环境需要 Docker 和 Java，账号与服务端绑定均从私有配置传入。示例命令为 `python acceptance/verify_host_only.py --with-exports --accounts /私有目录/portal-logins.json --bindings /私有目录/bindings.json`，Redis 密码从 `YUDAO_TEST_REDIS_PASSWORD` 读取，宿主及引擎端口可通过参数指定。既有数据库的迁移与回填另行验证。


`ragflow-server` 是一个独立的 Spring Boot 服务，通过芋道认证、权限 RPC 和租户过滤器接入 Gateway。RAGFlow v1.0.0 独立运行，负责文档解析、索引和 Agent 执行。芋道 Vue 3 工作台使用 Vue Flow 编辑图，通过本服务保存草稿、试跑和发布。浏览器使用芋道登录态，编排员和员工均可从芋道原菜单进入。页面代码位于配套管理前端 `src/views/ragflow`、`src/api/ragflow` 和原员工工作流列表 `src/views/ai1/workflow/index.vue`。

## 接入环境

1. 准备可用的芋道 Cloud Gateway、System、Infra、Nacos、MySQL 8 和 Redis。RAGFlow 中为各客户配置只可访问对应资料的服务账号、API Key、知识库和已发布工作流。用工作流实际绑定的知识库填写后面的配置。
2. 在芋道数据库依次执行 [集成表与按钮权限](../sql/mysql/ragflow-integration.sql) 和 [切换六个原 AI 菜单的组件](../sql/mysql/ragflow-native-menus.sql)。第二个脚本适用于已选择 RAGFlow 的部署，保留原菜单 ID、路径及上下级关系，并隐藏旧侧栏兼容入口。这两个脚本可重复执行。此前指向外部编排页的菜单将改为本地 Vue 组件。
3. 在芋道“租户套餐”和“角色管理”中分配菜单。员工使用 `ragflow:assistant:use` 运行已发布流程，知识库读取与维护分别用 `ragflow:knowledge:read`、`ragflow:knowledge:write`。模型目录用 `ragflow:model:read`。编排台分为查看 `ragflow:studio:open`、编辑和试跑 `ragflow:studio:edit`、发布 `ragflow:studio:publish`。分配对应页面以及目录，权限缓存由系统管理入口同步更新。
4. 将 [配置示例](ragflow-server.example.yaml) 作为服务端配置提供给 Spring。每个芋道租户先绑定服务凭据及知识库。可选的 `assistants` 用于导入已配置的引擎工作流，也可从空列表开始在 Vue 画布新建。通过工作台发布的流程会出现在本租户员工列表，无需为每一个新流程修改 YAML。API Key 由部署环境或密钥管理系统提供。Gateway 与各服务使用同一服务发现命名空间和分组。
5. 在 Cloud 源码根目录执行 `mvn -pl yudao-gateway,yudao-module-ragflow -am package`，运行构建所得的 Gateway 和 `yudao-module-ragflow/target/ragflow-server.jar`。管理前端按照原 Vue 3 工程构建，`VITE_BASE_URL` 指向芋道 Gateway。浏览器的业务 API 入口为 `/admin-api/ragflow/**`。下游 Java 服务使用芋道网关传递的身份，只部署在受信网络中。

## 使用和二开

| 能力 | 芋道接口 | 授权与数据 |
| --- | --- | --- |
| 选择助手和会话 | `GET /assistants`、`GET /sessions`、`POST /sessions` | 均在上述 API 前缀下。新会话提交 `requestId`（UUID）、`assistant`（配置中的代码）和 `title`。列表返回当前用户最近的 60 个会话。 |
| 继续问答 | `GET /sessions/{id}/messages`、`POST /sessions/{id}/messages` | 提交 `requestId` 和 `question`。返回 SSE 的 `started`、`delta`、`done` 或 `failure`。完成后用同一请求编号重试会重放已交付结果。会话按租户、用户和当前 Agent 绑定核对。 |
| 管理知识 | `GET /documents`、`POST /documents`、`POST /documents/{id}/parse`、`GET /documents/{id}/file` | 上传使用 multipart 的 `file` 字段，当前上限 16 MB。上传和发起解析是两个操作。解析提交失败时，可针对已经上传的文件重试。读取原件前检查它是否属于当前配置的知识库。 |

若需要跨会话记忆，在工作流的 Begin 定义文本输入 `business_subject`，让 Message 的记忆写入和 Retrieval 的记忆检索均绑定这个 Begin 输出。Java 按芋道登录态生成 `yudao:<租户>:admin:<用户>`，浏览器只需提供问题。不要把同一后台凭据的系统身份当作所有终端用户的个人记忆身份。

接客服或医疗行政业务时，原生画布可以选择已登记的只读 HTTP 工具，接现有的工单或预约服务。RAGFlow 还提供 MCP 能力，完整的 MCP 管理页面需继续适配。工具端依然要验证对应记录的权限。此版本使用管理端账号，保存在芋道的历史答案、引用摘录与 RAGFlow 源文件有不同生命周期。调整租户数据保留策略时需同时覆盖两侧。

## 回答导出与私有文件

普通员工使用现有 `ragflow:assistant:use` 权限，从自己的已完成回答导出 DOCX、PDF、Markdown、TXT 或 HTML。`POST /admin-api/ragflow/sessions/{session}/messages/{turn}/exports` 接受 `{"format":"docx"}`，返回平台自己的产物编号和状态。通过 `GET /admin-api/ragflow/exports/{id}` 查看状态，通过 `GET /admin-api/ragflow/exports/{id}/content` 下载。创建、查询和下载都复核租户、用户以及当前已授权的会话绑定。文件只包含已保存的回答，知识库原件继续走各自的授权接口。

固定的服务端工作流将正文作为运行输入传给 RAGFlow v1 的 DocGenerator，不重新调用语言模型。文件完成后以二进制、SHA-256 及来源轮次写入 `eap_answer_artifact`，单个文件的当前上限为 8 MiB。相同回答与格式只有一条记录，生成失败或租约到期可以再次领取。文件交付由 Java 控制，引擎的临时工作流/会话随生成操作清理。上游产生的附件副本还需要遵守引擎自己的存储保留策略。

[独立工作台浏览器回归](acceptance/verify_workspace_ui.py)使用两次真实 SaaS 登录，分别验证发布员在独立路径浏览与运行工作流，以及普通员工从本人会话重复下载同一文档。传入 `--accounts`、可选的 `--chromium` 和本机 `--portal` 即可运行；试用数据需含办公指南和循环示例。

## 原生编排

员工在 `/ai1/workflow` 运行已发布的流程，编排员在 `/ai1/console/workflow` 编辑。原生画布支持开始、智能体、知识检索、关键词条件分支、登记过的只读业务接口和回复。可以添加、移动、连接及移除节点，配置提示词、模型、知识检索和上游输出，再从试运行窗口查看真实执行节点、回答和知识来源。已导入的受支持记忆节点保留其原有资源绑定。高级循环、未识别的自定义工具及不兼容节点只提供结构查看，不会用简化表示覆盖原图。

草稿存在 `ragflow_workflow`，由租户、知识库、流程标识和修订号共同限定。保存与发布校验修订号。试跑在引擎临时副本中运行，使用独立的预览业务身份，结束后清理副本。发布通过 RAGFlow 发布 API 原子更新目标图与版本，完成后员工端才能使用新版本。若引擎版本在芋道以外被修改，发布会报告冲突。发布员可在“流程信息”中明确选择从引擎重新导入草稿。RAGFlow 对上游画布名有唯一约束，适配器将业务标识加入引擎名称，工作台保留业务显示名。

业务接口节点只允许选择该租户在 `tools` 登记的接口。URL 和可选的 Bearer 由服务端填入，工具只接收约定的查询参数和服务端生成的 `business_subject`；业务服务自身检查记录归属。原生模型管理目前展示接入实例、用途和默认模型，知识库配置包含文件上传、解析、原件预览与检索测试。完整 RAGFlow 原版编辑器与本工作台采用不同前端实现。

## 验证

本模块的 JUnit 用例覆盖 SSE 格式、引用按库过滤、连接意外结束、上游业务错误以及图转换、分支、变量、资源授权和未支持的节点。执行 `mvn -pl yudao-module-ragflow -am test -Dtest=RagflowClientTest,StudioGraphTest -Dsurefire.failIfNoSpecifiedTests=false` 可单独复跑。

[双租户验收程序](acceptance/verify.py) 适用于本次的合成数据，经过真实芋道登录和 Gateway。它会在试用库中新建测试会话和一份小文件。在已安装 Python `requests` 的环境中运行 `python acceptance/verify.py --url http://127.0.0.1:18891/admin-api --accounts /私有目录/portal-logins.json`。账户文件包含 `a-operator`、`a-staff`、`b-operator` 三个测试身份，每项含 `tenant`、`tenantId`、`username`、`password`。若青桥租户还绑定了 `memory-example`，程序会额外验证同一用户跨会话召回及同租户另一用户的记忆边界。

[草稿与发布回归](acceptance/verify_studio.py) 使用同一组参数与额外的 `a-studio`、`b-studio` 测试身份，创建一个新的合成工作流，验证两个条件分支、员工运行旧版到新版的切换、过期修订及跨租户检查。应在隔离试用环境执行。

[浏览器验收](acceptance/verify_studio_ui.py) 使用两份全新的浏览器会话，实际点击编辑和运行页面，检查登录次数、iframe 数和浏览器请求目的地。安装 Python Playwright 与 Chromium 后，可运行 `python acceptance/verify_studio_ui.py --accounts /私有目录/portal-logins.json --output /临时目录/界面证据`。已安装本机 Chrome 的环境也可传入 `--chromium` 指定可执行文件。

## 同时启用芋道原 AI 服务和官方 React 画布

本机的产品入口仍是芋道管理前端。`/admin-api/ai1/**` 由原 `ai-server` 处理；`/admin-api/ragflow/**` 由本模块处理。前者管理芋道原创作、会话、技能、知识库、模型和用量，后者连接 RAGFlow 的知识/Agent 引擎。两个服务分别保存业务数据，使用相同的芋道账号、菜单和租户上下文。

1. 在新 MySQL 8 实例导入芋道基础 SQL 后应用 [原 AI 模块兼容表结构](../sql/mysql/ai1-integration-schema.sql)、[RAGFlow 模块表与权限](../sql/mysql/ragflow-integration.sql)、[六个原菜单的组件映射](../sql/mysql/ragflow-native-menus.sql)，补充[私有回答产物表](../sql/mysql/ragflow-answer-artifacts.sql)，最后应用 [Spring AI 原功能入口](../sql/mysql/ai1-original-entries.sql)。按租户套餐和角色分配需要的原菜单、Spring AI 工具和按钮权限。初始化脚本不包含模型密钥。已有数据的正式部署需要核对现有表结构与索引。用 [docker-compose.yml](../script/docker-compose/docker-compose.yml) 起库时这五步已按 `03`~`07` 前缀挂在 `docker-entrypoint-initdb.d` 上，空卷首启自动执行；只挂 `01`+`02` 的旧配置起库得到 56 张表，补齐后与在用实例的 97 张一致。
2. 在芋道 Cloud 根目录构建 `mvn -pl yudao-module-ai/yudao-module-ai-server,yudao-module-ragflow,yudao-gateway -am package`。启动原 AI 服务和本模块，并向同一 Nacos 命名空间、分组注册。给原 AI 模块配置数据库、Redis 和可用的模型供应商。本机采用 `spring.ai.vectorstore.type=none` 关闭 Spring 的全局向量库自动装配；原版知识库使用其自身的动态 SimpleVectorStore，在本机已验证实际分块和检索。
3. 管理前端执行 `pnpm run build:prod`。它会准备固定提交 `db1cd5929a7885a3074547791f5ecc4d2f891739` 的官方 RAGFlow 源码、构建 React 画布并打入同一站点。首次需要 Git、npm 和网络。已有 RAGFlow v1.0.0 源码/依赖时，可设置 `RAGFLOW_WEB` 为其 `web` 目录；若目录与原仓库分开，另设 `RAGFLOW_ROOT` 指向原仓库。开发模式可先执行 `pnpm run build:ragflow-editor`。画布资源按需加载，Vite 主站部署到子目录时跟随主站资源前缀。
4. 从「Agent 控制台 → AI 工作流」选择流程并打开「官方编排器」。支持 `/ai1/console/workflow?workflow=<工作流标识>&editor=official`。React 官方画布和节点表单使用独立 Shadow DOM，资源按芋道授权提供。编辑、单节点调试、整图试跑、发布都是 Java 受保护的接口。包含外部业务工具或个人记忆的节点通过整图试跑传入业务身份。工作流定义中的服务凭据在引擎执行前由 Java 填入。已登记的流程如果包含未支持的节点，简版工作台可查看结构。
5. 运行 [浏览器与循环流程回归](acceptance/verify_official.py) 可复核编辑、刷新、试跑、发布和双租户边界。示例命令为 `python acceptance/verify_official.py --accounts /私有目录/portal-logins.json --chromium /已安装浏览器的路径`。程序创建独立的合成测试工作流，依赖 Python requests 和 Playwright。
