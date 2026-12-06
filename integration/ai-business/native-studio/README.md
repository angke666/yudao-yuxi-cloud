# 原生工作台部署

同域部署芋道门户和 /admin-api。按 workspace 锁将两个 Vue 工程并列检出。芋道生产构建先编译 Yuxi 的 yudao 模式，将独立 ES 模块和带 hash 的依赖、样式、PDF 字体映射置于 /yuxi-studio/。可设置 YUXI_FRONTEND_DIR 指向另一个已锁定的源码目录。CI 如已独立构建该模块，可设置 YUXI_STUDIO_ASSETS_DIR 直接装配同版本产物。避免把 index.html 的 SPA 回退用于缺失的模块或 manifest。

在 System 数据库执行 Java 仓的 `sql/mysql/ai-platform-native-studio.sql`。在「租户套餐」开通所需目录、页面和操作，在「系统管理 → 角色管理 → 菜单权限」分别勾选。例如仅查看智能体的人员只勾选「AI 工作台 → 智能体管理」，不勾操作、删除和其他功能页。提示词编辑需要单独勾选「提示词管理」及其操作。普通浏览器请求中的功能代号不能授予服务端权限。

完整工作台使用私网的租户专属引擎。每个实例的 `YUXI_INSTANCE_ID` 与 Java 绑定一致。在引擎 API 设置 `YUXI_STUDIO_TENANT_ID`、至少 32 字符随机的 `YUXI_STUDIO_SIGNING_KEY`。Java 配置 `yudao.ai-studio.tenants.<租户ID>.origin`、`instance-id`、`signing-key`，以及 `employees.<芋道员工ID>.uid`、`role`。映射值对应已开通的 Yuxi human 身份。浏览器只持芋道登录；API 服务按次签发 30 秒有效且绑定请求的内部断言。生产使用 TLS 与内网隔离，密钥从受控配置提供。账户开通与密钥轮换的自动化属于部署侧能力。

MCP 浏览器授权回调可在 Yuxi 配置 `YUXI_STUDIO_OAUTH_CALLBACK_URL=https://门户域名/admin-api/ai-platform/studio/oauth/callback`，回调地址须在提供商处登记。默认专用关联 Cookie 为 Secure、HttpOnly、SameSite=Lax。受控本机 HTTP 测试可将 Java `yudao.ai-studio.cookie-secure` 设置为 false。真实提供商需按自身授权策略验收。账户密码、CLI 登录及原生全权 API Key 签发由独立身份边界管理，工作台内的 API 集成菜单展示 APP 接入概览。

桌面通过 /ai-studio 下的芋道菜单进入，手机可访问 /m/workbench。用户侧客服 /m/agent 仍可读回以前的应用会话。此版本的代理会占用服务端连接，SSE 的容量、撤权传播延迟和多副本灾备需按目标部署测试。

验收脚本使用隔离的合成数据面。acceptance.py 验证菜单权限、真实运行、提示词并发保存及知识文件往返；browser.py 验证真实登录、独立菜单和可见控件；resources.py 验证 Skill 和大文件。目录中的浏览器截图与结果是本机验收记录。操作覆盖清单可用 catalog.py 从固定版 OpenAPI 与原生 Web 路由重新生成。

## 菜单可见和开通状态

芋道 System 按套餐和角色返回菜单与按钮权限。门户登录及刷新时，对已获授权的 AI 菜单再查询当前员工的 `GET /admin-api/ai-platform/menu-access`。响应只有四个布尔值，表示服务器已加载的配置，不暴露地址、凭据或其他员工的信息。开通状态只能缩小可见菜单；直接请求接口仍校验员工、租户、权限及引擎身份。

| 菜单 | 需要检查的配置 |
| --- | --- |
| AI 工作台各页面 | 对应的 `ai-platform:studio:<section>:view` 菜单权限、`yudao.ai-studio.tenants` 中的租户实例和该员工的 Yuxi UID/角色。身份断言还要通过 Yuxi 校验。 |
| 企业助手 | `ai-platform:assistant:use`、租户的 `ai-workshop.tenants.*.assistants`。可选助手是租户绑定和 Yuxi 可运行定义的交集；目录为空时检查共享范围与目标实例。 |
| 创作坊 | `ai-platform:creation:use`、该租户至少一个已配置的创作类型。 |
| 合同审核 | `ai-platform:review:use` 和 `ai-review.tenants` 下该租户的发布、引擎及 APP 凭据，确认建单另需 confirm 权限。 |

已授权但尚未配置的入口会从导航隐藏，收藏的旧地址仍可打开并显示原因。修改开通配置或角色后，重新加载门户。切换访问租户时，员工 AI 入口限于本人所属租户。开通接口暂时不可用时保留已授权导航并由页面报告服务状态；排查 502 先核对网关和服务。工作台显示员工映射缺失时，应确认员工应该使用的 UID、角色和资源范围后再由部署者配置。线上开户、映射维护仍是部署侧操作。

使用合成账号可运行 `python3 ai-business/native-studio/check_menu_access.py --portal "$PORTAL_URL" --accounts "$TEST_ACCOUNTS" --account a-studio`，逐项比对芋道菜单、当前账号已开通的能力和入口响应。诊断不修改角色、套餐或员工映射。

菜单诊断可重复指定 `--expect-entry "菜单名称"`，将账号应有的全部可用入口与实际结果比较。常规入口探测只能证明已返回的项目可访问，授权矩阵还要用只读角色、其他租户及直接 API 请求检验拒绝路径。
