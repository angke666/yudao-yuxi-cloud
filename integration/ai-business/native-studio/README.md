# 原生工作台部署

同域部署芋道门户和 /admin-api。按 workspace 锁将两个 Vue 工程并列检出。芋道生产构建先编译 Yuxi 的 yudao 模式，将独立 ES 模块和带 hash 的依赖、样式、PDF 字体映射置于 /yuxi-studio/。可设置 YUXI_FRONTEND_DIR 指向另一个已锁定的源码目录。CI 如已独立构建该模块，可设置 YUXI_STUDIO_ASSETS_DIR 直接装配同版本产物。避免把 index.html 的 SPA 回退用于缺失的模块或 manifest。

在 System 数据库执行 Java 仓的 `sql/mysql/ai-platform-native-studio.sql`。在「租户套餐」开通所需目录、页面和操作，在「系统管理 → 角色管理 → 菜单权限」分别勾选。例如仅查看智能体的人员只勾选「AI 工作台 → 智能体管理」，不勾操作、删除和其他功能页。提示词编辑需要单独勾选「提示词管理」及其操作。普通浏览器请求中的功能代号不能授予服务端权限。

完整工作台使用私网的租户专属引擎。每个实例的 `YUXI_INSTANCE_ID` 与 Java 绑定一致。在引擎 API 设置 `YUXI_STUDIO_TENANT_ID`、至少 32 字符随机的 `YUXI_STUDIO_SIGNING_KEY`。Java 配置 `yudao.ai-studio.tenants.<租户ID>.origin`、`instance-id`、`signing-key`，以及 `employees.<芋道员工ID>.uid`、`role`。映射值对应已开通的 Yuxi human 身份。浏览器只持芋道登录；API 服务按次签发 30 秒有效且绑定请求的内部断言。生产使用 TLS 与内网隔离，密钥从受控配置提供。账户开通与密钥轮换的自动化属于部署侧能力。

MCP 浏览器授权回调可在 Yuxi 配置 `YUXI_STUDIO_OAUTH_CALLBACK_URL=https://门户域名/admin-api/ai-platform/studio/oauth/callback`，回调地址须在提供商处登记。默认专用关联 Cookie 为 Secure、HttpOnly、SameSite=Lax。受控本机 HTTP 测试可将 Java `yudao.ai-studio.cookie-secure` 设置为 false。真实提供商需按自身授权策略验收。账户密码、CLI 登录及原生全权 API Key 签发由独立身份边界管理，工作台内的 API 集成菜单展示 APP 接入概览。

桌面通过 /ai-studio 下的芋道菜单进入，手机可访问 /m/workbench。用户侧客服 /m/agent 仍可读回以前的应用会话。此版本的代理会占用服务端连接，SSE 的容量、撤权传播延迟和多副本灾备需按目标部署测试。

验收脚本使用隔离的合成数据面。acceptance.py 验证菜单权限、真实运行、提示词并发保存及知识文件往返；browser.py 验证真实登录、独立菜单和可见控件；resources.py 验证 Skill 和大文件。目录中的浏览器截图与结果是本机验收记录。操作覆盖清单可用 catalog.py 从固定版 OpenAPI 与原生 Web 路由重新生成。
