# 单引擎创作坊

员工从芋道「AI 创作 → 创作坊」进入写作、翻译和思维导图。Java 校验员工与租户权限，向本租户绑定的 Yuxi APP 发起请求。作品使用个人会话和轮次记录。前端通过 SSE 获取生成进度，支持个人历史、停止、归档、Markdown 下载，以及导图 PNG 导出。

按[三仓部署说明](../../README.md)部署配套版本的 API、worker 和实际模型，准备租户专属 APP 和 agents Key，以这个应用密钥所属维护者的管理 JWT 安装三个受限共享 Agent。从后端仓的 `integration/` 目录执行：

```sh
python3 ai-business/creation/install.py --url "$YUXI_URL" --prefix "$TENANT_PREFIX" \
  --model "$YUXI_MODEL_ID" --token-file "$OWNER_TOKEN_FILE"
mvn -f ../pom.xml -pl yudao-gateway,yudao-module-ai-platform/yudao-module-ai-platform-server -am package
```

Java 的 `yudao.ai-workshop.base-url` 指向 Yuxi。通过受控配置将每个芋道租户映射到 `tenants.<租户>.app-id`、`app-key` 和 `agents`。将 writing、translation、mindmap 绑定到安装脚本返回的 slug。执行 Java 子仓的 `sql/mysql/ai-platform-creation-menu.sql`，由管理员向租户套餐和员工角色授予目录和 `ai-platform:creation:use`。生产部署把 Vue 员工入口与 `/admin-api` 放在同域并支持 SSE 即时转发。七项员工操作可通过授权后的 `/admin-api/ai-platform/v3/api-docs` 查看。

[企业助手与手机 H5](../enterprise-assistants/README.md) · [验证范围](../../VALIDATION.md)
