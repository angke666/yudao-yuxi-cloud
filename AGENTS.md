# Yuxi Cloud（Java 管理面）开发约定

基于芋道 Cloud `master-jdk17` 的二开仓：Java 侧负责租户、员工身份、菜单权限、业务事务与 Yuxi 引擎接入。配套管理前端在 `yudao-yuxi-admin-vue3`，Agent 与知识引擎在 `yudao-yuxi-agent-python`；两者的实现细节不在本文件范围。

## 仓库与目录

- 本仓、`../yudao-yuxi-admin-vue3`、`../yudao-yuxi-agent-python` 是平级独立 Git 仓；父目录只是普通文件夹，不另设资料总仓。
- 项目总说明在 `README.md`，跨仓集成源码直接维护在 `integration/`。不要从旧总仓重导出覆盖这里，也不依赖旧总仓的 `workspace/`、研究资料或绝对路径。
- `integration/workspace/repositories.json` 只锁前端与引擎，后端版本由当前提交确定。更新配套版本时先验证子仓提交可取得，再更新本仓这一份锁。
- `python3 integration/workspace/checkout.py` 默认在后端的同级目录恢复配套检出；已有目录只核对版本，不覆盖改动。修改恢复脚本后运行 `python3 -m unittest discover -s integration/workspace -p 'test_*.py'`。

## 按任务范围加载

- 只改文案、注释或单文件逻辑：读本文件加被改文件即可。
- 改 AI 接入行为：先读 `integration/README.md` 与对应 `integration/ai-business/<域>/README.md`，再读 `yudao-module-ai-platform` 源码。
- 改数据库、菜单或权限：先读 `sql/mysql/README-ai.md`。
- 改部署：读 `script/docker-compose/README.md`。
- 本仓没有 `docs/` 目录，也没有其它 AGENTS/CLAUDE 指令文件；用户在当前任务中的明确要求优先于本文件。

## 构建与运行

- 版本只有一个来源：根 `pom.xml` 的 `${revision}`（当前 `2026.11-SNAPSHOT`）。子模块 parent 一律写 `${revision}`，不写死版本号；`flatten-maven-plugin` 生成的 `.flattened-pom.xml` 已被忽略，不要提交。
- Java 版本只在根 `pom.xml` 的 `<java.version>` 定义为 17，`maven.compiler.source/target` 与所有子模块继承它；`.github/workflows/maven.yml` 也从该字段解析 CI 的 JDK。根 pom 唯一的 Maven profile 是 `legacy-ai`，没有 jdk8/jdk25 分支 profile。
- 依赖坐标与版本只在 `yudao-dependencies/pom.xml` 维护，根 pom 以 `scope=import` 引入该 BOM；业务模块 pom 声明依赖时不写 `<version>`。
- 没有 Maven Wrapper，用本机 `mvn`。
- 命令（从仓根执行，括号内是文档出处）：
  - 全量：`mvn -B package -Dmaven.test.skip=true`（`.github/workflows/maven.yml`）
  - 网关 + AI 接入服务：`mvn -pl yudao-gateway,yudao-module-ai-platform/yudao-module-ai-platform-server -am package`（`integration/ai-business/creation/README.md`）
  - Compose 入门栈：`mvn clean package -pl yudao-gateway,yudao-module-system/yudao-module-system-server,yudao-module-infra/yudao-module-infra-server -am -Dmaven.test.skip=true`（`script/docker-compose/README.md`）
  - 单模块测试：`mvn -pl <module> -am test`；只跑指定类再补 `-Dtest=A,B -Dsurefire.failIfNoSpecifiedTests=false`（该写法见 `yudao-module-ragflow/README.md`）
  - 产物 jar 名取模块 pom 的 `<finalName>`：ai-platform 是 `ai-platform-server.jar`，上游模块是 `${project.artifactId}.jar`。
- 未实测项：本机 `mvn` 跑在 JDK 27、`java` 为 21，与 `java.version=17` 不一致；构建前自行确认 JDK，本文件不声称编译已验证。

## 模块骨架

- 新增一个业务模块按 `yudao-module-hrm` 的形状复制：聚合 pom（`<packaging>pom</packaging>`，parent 指根 `yudao`）+ `yudao-module-xxx-api` + `yudao-module-xxx-server`，并在根 `pom.xml` 的 `<modules>` 登记。
- `api` 模块放 `cn.iocoder.yudao.module.xxx.api.**`（Feign 接口 + `dto`）和 `enums.ApiConstants`：`ApiConstants.NAME` 必须等于该服务 `spring.application.name`，`PREFIX = RpcConstants.RPC_API_PREFIX + "/xxx"`（即 `/rpc-api/xxx`）。没有跨服务需求时它可以只是空壳（`hrm`/`oa` 的 api 模块目前只有 `ApiConstants`）。
- 跨服务调用只依赖对方的 `-api` 接口；实现类写在被调方 server 的 `api` 包内（`XxxApiImpl`），加 `@RestController` 并返回 `CommonResult`，调用方用 `.getCheckedData()` 取数。禁止跨模块直接读别人的表。
- server 分层固定为 `controller/admin/<域>`（VO 放其下的 `vo`）、`service/<域>`、`dal/dataobject`、`dal/mysql`、`enums`（含 `ErrorCodeConstants`）、`framework`（security/web/rpc 的 `*Configuration`），按需加 `job`、`mq`。
- `ai-platform` 是引擎接入层的例外：没有 `dal`/`service` 分层，用 `JdbcTemplate` 裸写 SQL。新增业务模块不要照它抄。
- `yudao-server` 是把 system/infra 装进单进程的壳（其余模块依赖在 pom 里被注释掉）。新模块按独立服务交付，不要往 `yudao-server` 加依赖。

## 框架层硬性约定

- controller 一律返回 `CommonResult<T>`（静态导入 `success`）；分页用 `PageParam` + `PageResult`。
- 权限用 `@PreAuthorize("@ss.hasPermission('模块:资源:动作')")`，权限串与菜单 SQL 里的标识保持一致。免鉴权路由在 server 的 `AuthorizeRequestsCustomizer` bean 里声明（见 `AiPlatformApplication`），租户豁免写 `yudao.tenant.ignore-urls`。
- 身份只从上下文取：`SecurityFrameworkUtils.getLoginUser()` 与 `TenantContextHolder.getRequiredTenantId()`；`aiplatform/security/EmployeePrincipal.java` 同时校验 ADMIN 用户类型和租户一致性。不接受请求参数传入 tenantId/userId。
- 异常：上游风格是 `throw exception(ErrorCodeConstants.X)`，错误码在模块 `enums/ErrorCodeConstants` 按号段登记；`ai-platform` 现有代码直接 `new ServiceException(code, "中文消息")`，新增上游风格模块用前者。
- 数据访问：Mapper `extends BaseMapperX<XxxDO>`（带 `@Mapper`），条件用 `LambdaQueryWrapperX`，DO 放 `dal/dataobject`。对象转换统一用 `BeanUtils.toBean`；MapStruct `convert` 包只在较早的上游模块（system/infra/pay/member/mp/mall/bpm/iot）残留，新代码不要再加。
- 每个服务在 `application.yaml` 设 `spring.application.name`（`<模块>-server`）和 `server.port`（48080 网关、48081 system、48082 infra … 48097 oa、48115 ragflow、48125 ai-platform）。
- 服务注册与远端配置都走 Nacos：上游模块导入 `optional:nacos:${spring.application.name}-${spring.profiles.active}.yaml`，`ai-platform` 导入 `optional:nacos:${spring.application.name}.yaml`。本地覆盖用 `application-local.yaml` 或 `.env`；`application-my.yaml`、`script/docker-compose/.env` 已被 `.gitignore` 忽略，密钥不要写进会被提交的 `application.yaml`。
- 新增对外路径必须同步 `yudao-gateway/src/main/resources/application.yaml`：路由用 `uri: grayLb://<服务名>`，`Path=` 是逐条枚举而不是通配（ai-platform 没有写 `/admin-api/ai-platform/**`），并在 knife4j `apis` 里加文档条目。漏加的表现是网关 404，不是服务没起。
- 注解处理器（Lombok、lombok-mapstruct-binding、MapStruct、configuration-processor）与 `-parameters` 都在根 pom 统一装配，`lombok.config` 全局 `accessors.chain=true`；子模块不要重复配置。

## 数据库脚本

- 只有 `sql/mysql` 承载自有 AI 增量；`sql/dm`、`sql/oracle` 等方言目录属于上游，其它数据库要支持这套 AI 增量需单独适配。
- 新库：先 `ruoyi-vue-pro.sql`（含 `DROP TABLE`，只能对空库执行），再 `ai-platform-install.sql`。已有库：`sh sql/mysql/ai-platform-install.sh all|system|ai` 生成增量后执行。依据 `sql/mysql/README-ai.md`。
- 新增 SQL 入口要同时更新 `ai-platform-install.sql`，并用整行 `-- @database system` / `-- @database ai` 标数据源；脚本必须可重复执行（`CREATE TABLE IF NOT EXISTS`、菜单幂等写入）。
- 菜单和角色不在 SQL 里绑租户，由「租户套餐」和「角色管理」发放。
- 复验命令：`python3 script/docker-compose/test-ai-init.py`（需 Docker，建独立 Compose 项目并回收数据卷）。

## 测试

- 测试放 `<module>-server/src/test/java/...`，配 `src/test/resources/application-unit-test.yaml`；基类在 `yudao-framework/yudao-spring-boot-starter-test`：`BaseDbUnitTest`（H2 + 每例后跑 `/sql/clean.sql`）、`BaseMockitoUnitTest`、`BaseRedisUnitTest`、`BaseDbAndRedisUnitTest`。
- `ai-platform` 现有 4 个测试是纯 JUnit 5，用匿名子类当替身，不启 Spring、无 test resources；新增该模块测试沿用这种写法。
- CI 只做 `package -Dmaven.test.skip=true`，不跑任何测试，也没有覆盖率门槛。没有查到成文的「哪些代码不写测试」约定（未验证）。
- 本文件的命令未实际执行过（受只读探索约束）；执行后请把结果写进交付说明。

## 已知陷阱

- `yudao-module-ragflow/` 已被 `a95eda818` 纳入版本管理，但**仍然不在根 `pom.xml` 的 `<modules>` 里**：根 `mvn package` 和 CI 都不会构建它，`yudao-server` 与 `script/docker-compose` 也没有它。要构建用 `mvn -f yudao-module-ragflow/pom.xml package`；该模块 README 写的 `mvn -pl yudao-module-ragflow ...` 依赖它先被登记进 `<modules>`，当前状态下未验证能否选中。是否接进聚合构建由用户决定，不要顺手改根 pom。
- 网关里 `ragflow-admin-api` 路由带 `LegacyAi=${YUDAO_LEGACY_AI_ROUTES:false}` 断言，默认关闭；只加路由不会让 `/admin-api/ragflow/**` 生效。
- `sql/mysql/ragflow-*.sql`、`sql/mysql/ai1-*.sql` 与 `yudao-module-ragflow/acceptance/` 同批入库，但没有接入 `ai-platform-install.sql` 清单，也不在 Docker Compose 的首装流程里；这些脚本的执行顺序只写在 `yudao-module-ragflow/README.md`。
- 干净检出可能是浅克隆，也未必配置了 `upstream`。比较上游前先确认本地引用与历史是否齐全；不能把浅历史上的 `merge-base` 失败当成没有共同来源。有对应引用时用 `git diff --name-only upstream/master-jdk17 HEAD` 比较工作树。
- HEAD 里那条 3059 提交的上游历史是 **JDK 8 线**（tip `6f7585072` 的 `revision` 是 `2026.11-jdk8-SNAPSHOT`），但工作树对齐上游 **master-jdk17**（143 文件差异）。别用 `git log` 里的上游提交推断当前代码来自哪个 JDK 分支。
- `main` 由三个根提交合并而来（`c5281bbd7` 有三个父提交），提交图不代表线性 fork 历史。
- `yudao-module-hrm`/`-fms`/`-pms`/`-oa`/`-im`/`-mes`/`-wms` 都是上游模块，不是自有业务模块。
- 上游旧 Java AI 模块 `yudao-module-ai` 被移出默认 `<modules>`，只在 `-Plegacy-ai` 下构建；对应网关路由由 `LegacyAi=${YUDAO_LEGACY_AI_ROUTES:false}` 关闭。默认发行不使用它，`sql/mysql/ai1-*.sql` 属于它的表。

## 改动边界

- 自有代码只落在：`yudao-module-ai-platform/**`、`yudao-module-ragflow/**`、`sql/mysql/ai-platform-*`、`sql/mysql/mobile-app*`、`sql/mysql/ragflow-*`、`sql/mysql/ai1-*`、`integration/**`、`script/docker-compose/**`、`yudao-gateway/**`（路由与 predicate）。
- `integration/` 只放跨仓工作区清单（`workspace/repositories.json`、`checkout.py`）、业务验收脚本与说明（`ai-business/*`）、发布验证记录（`VALIDATION.md`）和上游许可（`upstream-licenses/`）。
- 上游模块默认只读。截至 `a95eda818`，自有足迹共 143 个文件（`integration/` 49、`yudao-module-ai-platform` 35、`sql/mysql` 18、`yudao-module-ragflow` 29、`yudao-gateway` 3、`script/docker-compose` 3，其余为根 pom/README/LICENSE/.gitignore 与 2 个 framework 文件），其中被改动的上游文件只有 11 个：`.gitignore`、`LICENSE`、`README.md`、`pom.xml`、`script/docker-compose/{docker-compose.yml,README.md}`、`sql/mysql/ruoyi-vue-pro.sql`、`ServletUtils`、`CacheRequestBodyFilter`、`AccessLogFilter`、`yudao-gateway/.../application.yaml`（另新增 `LegacyAiRoutePredicateFactory`）。新需求优先在自有模块内解决，别再扩大上游 diff。
- 确实必须改上游时：写成加法式改动（新增方法、新增分支、自有标记），不重排、不格式化、不删除上游代码，以保证后续能继续合入上游。
- 自有集成代码用 MIT（`LICENSE`），上游版权声明随源码保留；改动涉及许可声明时同步 `integration/upstream-licenses/`。
- 已忽略、不要试图提交：`target/`、`.flattened-pom.xml`、`__pycache__/`、`*.pyc`、`application-my.yaml`、`script/docker-compose/.env`、`web/dist/`（见 `.gitignore` 与 `script/docker-compose/.gitignore`）。

## 与前端和 Python 引擎的契约

- `/admin-api` 前缀由框架按包名自动加：`WebProperties` 把 `**.controller.admin.**` 映射到 `/admin-api`、`**.controller.app.**` 映射到 `/app-api`。controller 上只写 `/ai-platform/...`，也不要手写 `/admin-api`。放在 `controller.admin` 之外的类拿不到这个前缀。
- 会改状态的会话接口带 `@RequestHeader("Idempotency-Key") UUID`，Java 侧把它拼成引擎的 intent 前缀（如 `chat-`、`chat-message-`、`chat-review-`），保证重放不重复扣量。新增写接口沿用这个模式。
- 引擎返回先按 `JsonNode` 白名单裁剪再出参：只有租户配置里登记的 `toolResultFields` / `toolReviewFields` 标量字段能进员工端，未公布字段和嵌套结构不出卡。放宽这个白名单需要明确需求。
- SSE、上传等需要原始流的 ai-platform 路由必须登记进 `AiPlatformApplication.nativeRequestBody()` 的 URL pattern：它给请求打 `yudao.forwardedOpaqueBody` 标记，使 `CacheRequestBodyFilter` 跳过缓存、`ServletUtils.getBody/getBodyBytes/getParamMap` 返回空。这些方法被 `ApiAccessLogFilter`、`ApiAccessLogInterceptor`、`GlobalExceptionHandler` 调用，漏登记会让它们去读原始流。
- `yudao-ui/` 在本仓只有 5 个指向官方前端的 README，不是代码位置。

## 证据规则

- 「测试通过」「接口可用」只在真实跑过之后才写；跨仓行为（Yuxi 引擎、前端页面）若未在本仓验证，明确标注范围而不是默认成立。
- 已验与待验的边界记录在 `integration/VALIDATION.md`（微信小程序、Android/iOS 真机目前标注为待验），新增发布范围时同步更新它。
- 三仓配套提交由 `integration/workspace/repositories.json` 固定，改本仓对外契约时同步检查配套版本。
- 提交信息沿用现状：中文 Conventional Commit（`feat:` / `fix:` / `docs:` / `chore(sql):` / `release:`）。
