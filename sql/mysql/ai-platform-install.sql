-- MySQL client entry point for the single-database Docker installation.
SET NAMES utf8mb4;
-- @database system
SOURCE /opt/yudao/sql/mysql/ai-platform-default-menus.sql
-- @database system
SOURCE /opt/yudao/sql/mysql/ai-platform-creation-menu.sql
-- @database system
SOURCE /opt/yudao/sql/mysql/ai-platform-assistant-menu.sql
-- @database system
SOURCE /opt/yudao/sql/mysql/ai-platform-native-studio.sql
-- @database ai
SOURCE /opt/yudao/sql/mysql/ai-platform-workflow.sql
-- @database ai
SOURCE /opt/yudao/sql/mysql/ai-platform-managed-usage.sql
-- @database ai
SOURCE /opt/yudao/sql/mysql/mobile-app.sql
-- @database system
SOURCE /opt/yudao/sql/mysql/mobile-app-menu.sql
