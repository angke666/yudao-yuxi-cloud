# AI 平台的 MySQL 初始化

本文对应 v0.2.0 托管身份发行版。MySQL 保存芋道账号、角色、菜单和 Java 业务账本。Yuxi 的 PostgreSQL 由匹配版本的 app-init 初始化。

## 新环境

本仓标准 Docker Compose 在首次建立 MySQL 数据卷时，先导入 `ruoyi-vue-pro.sql`，再执行 `ai-platform-install.sql`。后者列出 Python 引擎模式所需的脚本和顺序。Compose 入门栈提供芋道基础服务，使用 AI 功能还需部署同版 ai-platform-server、Yuxi API 与 worker，并配置真实引擎地址和租户绑定。[Compose 入门部署](../../script/docker-compose/README.md) · [托管租户接入](../../integration/ai-business/managed-identity/README.md)

手工安装从 Java 仓库根目录执行。基础转储包含 `DROP TABLE`，只对新建的空 System 库或空共享库执行第一条命令。

```sh
mysql --default-character-set=utf8mb4 -u yudao -p system_db < sql/mysql/ruoyi-vue-pro.sql
```

## 同库安装和已有环境补装

```sh
ai_sql_dir=$(mktemp -d)
sh sql/mysql/ai-platform-install.sh all > "$ai_sql_dir/all.sql" &&
  mysql --default-character-set=utf8mb4 -u yudao -p system_db < "$ai_sql_dir/all.sql"
```

已有基础库直接运行这组命令。新增角色权限通过“租户套餐”和“角色管理”发放。脚本采用默认单 Python 引擎配置，会关闭旧 Java AI 菜单根目录；显式使用旧引擎的安装应按自身发布配置选择菜单脚本。已有数据卷须手工补装。既有表的字段变更需要对应版本的迁移。

## System 与 AI 分库

以下命令假定 System 已有芋道基础表，AI 业务库已创建，可分别使用两个库的数据库账号。

```sh
ai_sql_dir=$(mktemp -d)
sh sql/mysql/ai-platform-install.sh system > "$ai_sql_dir/system.sql" &&
  mysql --default-character-set=utf8mb4 -u system_admin -p system_db < "$ai_sql_dir/system.sql"
sh sql/mysql/ai-platform-install.sh ai > "$ai_sql_dir/ai.sql" &&
  mysql --default-character-set=utf8mb4 -u ai_admin -p ai_db < "$ai_sql_dir/ai.sql"
```

System 脚本安装工作台、创作坊、助手、合同、个人模型用量和移动应用管理的菜单及按钮。AI 脚本安装合同运行和确认、发布绑定、模型流水与回执补收、来源关联以及移动发布记录，共八张表。新租户使用托管工作台时，按接入文档完成专属引擎和模型发布，然后仅在 System 建员工、分配角色。终端应用和数据库脚本的版本应配套使用。

## 维护安装清单

新增 SQL 入口时更新 `ai-platform-install.sql`。文件级数据源标记为 `-- @database system` 或 `-- @database ai`。包含两类语句的历史文件在切换处使用同样的独立行标记，保留直接同库执行能力。验证时分别对空共享库和分库安装，重复执行增量脚本，核对菜单身份、业务表及套餐、角色授权。其他数据库方言需要单独适配这套 AI 增量。

在装有 Docker Compose 的开发机，从 Java 仓根目录运行 `python3 script/docker-compose/test-ai-init.py` 可复验。测试创建独立 Compose 项目，直接使用这里的默认 MySQL 服务定义，检查同库、分库和重复补装，结束后回收测试项目的数据卷。
