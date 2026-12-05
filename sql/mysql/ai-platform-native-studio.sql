-- Apply after the System menu schema. Assign page, action and package grants in Yudao.
START TRANSACTION;
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT 'AI 工作台','',1,74,0,'/ai-studio','ep:monitor',NULL,NULL,0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=0 AND path='/ai-studio' AND deleted=0);
SET @studio_root=(SELECT id FROM system_menu WHERE parent_id=0 AND path='/ai-studio' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT 'AI 对话','ai-platform:studio:chat:view',2,1,@studio_root,'chat','ep:grid','ai-platform/studio/index?section=chat','StudioChat',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='chat' AND deleted=0);
UPDATE system_menu SET name='AI 对话', permission='ai-platform:studio:chat:view', sort=1, component='ai-platform/studio/index?section=chat' WHERE parent_id=@studio_root AND path='chat' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=chat') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='chat' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT 'AI 对话 · 操作','ai-platform:studio:chat:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:chat:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT 'AI 对话 · 删除','ai-platform:studio:chat:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:chat:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '个人工作区','ai-platform:studio:space:view',2,2,@studio_root,'space','ep:grid','ai-platform/studio/index?section=space','StudioSpace',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='space' AND deleted=0);
UPDATE system_menu SET name='个人工作区', permission='ai-platform:studio:space:view', sort=2, component='ai-platform/studio/index?section=space' WHERE parent_id=@studio_root AND path='space' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=space') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='space' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '个人工作区 · 操作','ai-platform:studio:space:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:space:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '个人工作区 · 删除','ai-platform:studio:space:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:space:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '智能体管理','ai-platform:studio:agents:view',2,3,@studio_root,'agents','ep:grid','ai-platform/studio/index?section=agents','StudioAgents',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='agents' AND deleted=0);
UPDATE system_menu SET name='智能体管理', permission='ai-platform:studio:agents:view', sort=3, component='ai-platform/studio/index?section=agents' WHERE parent_id=@studio_root AND path='agents' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=agents') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='agents' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '智能体管理 · 操作','ai-platform:studio:agents:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:agents:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '智能体管理 · 删除','ai-platform:studio:agents:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:agents:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '智能体管理 · 移交所有权','ai-platform:studio:agents:transfer',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:agents:transfer' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '提示词管理','ai-platform:studio:prompts:view',2,4,@studio_root,'prompts','ep:grid','ai-platform/studio/index?section=prompts','StudioPrompts',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='prompts' AND deleted=0);
UPDATE system_menu SET name='提示词管理', permission='ai-platform:studio:prompts:view', sort=4, component='ai-platform/studio/index?section=prompts' WHERE parent_id=@studio_root AND path='prompts' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=prompts') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='prompts' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '提示词管理 · 操作','ai-platform:studio:prompts:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:prompts:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '模型供应商','ai-platform:studio:models:view',2,5,@studio_root,'models','ep:grid','ai-platform/studio/index?section=models','StudioModels',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='models' AND deleted=0);
UPDATE system_menu SET name='模型供应商', permission='ai-platform:studio:models:view', sort=5, component='ai-platform/studio/index?section=models' WHERE parent_id=@studio_root AND path='models' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=models') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='models' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '模型供应商 · 操作','ai-platform:studio:models:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:models:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '模型供应商 · 删除','ai-platform:studio:models:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:models:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '定时任务','ai-platform:studio:schedules:view',2,6,@studio_root,'schedules','ep:grid','ai-platform/studio/index?section=schedules','StudioSchedules',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='schedules' AND deleted=0);
UPDATE system_menu SET name='定时任务', permission='ai-platform:studio:schedules:view', sort=6, component='ai-platform/studio/index?section=schedules' WHERE parent_id=@studio_root AND path='schedules' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=schedules') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='schedules' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '定时任务 · 操作','ai-platform:studio:schedules:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:schedules:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '定时任务 · 删除','ai-platform:studio:schedules:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:schedules:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT 'API 集成概览','ai-platform:studio:integration:view',2,7,@studio_root,'integration','ep:grid','ai-platform/studio/index?section=integration','StudioIntegration',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='integration' AND deleted=0);
UPDATE system_menu SET name='API 集成概览', permission='ai-platform:studio:integration:view', sort=7, component='ai-platform/studio/index?section=integration' WHERE parent_id=@studio_root AND path='integration' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=integration') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='integration' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '知识库与文档','ai-platform:studio:knowledge:view',2,8,@studio_root,'knowledge','ep:grid','ai-platform/studio/index?section=knowledge','StudioKnowledge',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='knowledge' AND deleted=0);
UPDATE system_menu SET name='知识库与文档', permission='ai-platform:studio:knowledge:view', sort=8, component='ai-platform/studio/index?section=knowledge' WHERE parent_id=@studio_root AND path='knowledge' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=knowledge') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='knowledge' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '知识库与文档 · 操作','ai-platform:studio:knowledge:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:knowledge:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '知识库与文档 · 删除','ai-platform:studio:knowledge:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:knowledge:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '知识库与文档 · 移交所有权','ai-platform:studio:knowledge:transfer',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:knowledge:transfer' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '知识评测','ai-platform:studio:evaluation:view',2,9,@studio_root,'evaluation','ep:grid','ai-platform/studio/index?section=evaluation','StudioEvaluation',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='evaluation' AND deleted=0);
UPDATE system_menu SET name='知识评测', permission='ai-platform:studio:evaluation:view', sort=9, component='ai-platform/studio/index?section=evaluation' WHERE parent_id=@studio_root AND path='evaluation' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=evaluation') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='evaluation' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '知识评测 · 操作','ai-platform:studio:evaluation:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:evaluation:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '知识评测 · 删除','ai-platform:studio:evaluation:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:evaluation:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '技能管理','ai-platform:studio:skills:view',2,10,@studio_root,'skills','ep:grid','ai-platform/studio/index?section=skills','StudioSkills',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='skills' AND deleted=0);
UPDATE system_menu SET name='技能管理', permission='ai-platform:studio:skills:view', sort=10, component='ai-platform/studio/index?section=skills' WHERE parent_id=@studio_root AND path='skills' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=skills') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='skills' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '技能管理 · 操作','ai-platform:studio:skills:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:skills:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '技能管理 · 删除','ai-platform:studio:skills:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:skills:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '技能管理 · 移交所有权','ai-platform:studio:skills:transfer',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:skills:transfer' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '工具管理','ai-platform:studio:tools:view',2,11,@studio_root,'tools','ep:grid','ai-platform/studio/index?section=tools','StudioTools',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='tools' AND deleted=0);
UPDATE system_menu SET name='工具管理', permission='ai-platform:studio:tools:view', sort=11, component='ai-platform/studio/index?section=tools' WHERE parent_id=@studio_root AND path='tools' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=tools') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='tools' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT 'MCP 连接','ai-platform:studio:mcp:view',2,12,@studio_root,'mcp','ep:grid','ai-platform/studio/index?section=mcp','StudioMcp',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='mcp' AND deleted=0);
UPDATE system_menu SET name='MCP 连接', permission='ai-platform:studio:mcp:view', sort=12, component='ai-platform/studio/index?section=mcp' WHERE parent_id=@studio_root AND path='mcp' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=mcp') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='mcp' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT 'MCP 连接 · 操作','ai-platform:studio:mcp:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:mcp:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT 'MCP 连接 · 删除','ai-platform:studio:mcp:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:mcp:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '运行概览','ai-platform:studio:analytics:view',2,13,@studio_root,'analytics','ep:grid','ai-platform/studio/index?section=analytics','StudioAnalytics',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='analytics' AND deleted=0);
UPDATE system_menu SET name='运行概览', permission='ai-platform:studio:analytics:view', sort=13, component='ai-platform/studio/index?section=analytics' WHERE parent_id=@studio_root AND path='analytics' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=analytics') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='analytics' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '会话管理','ai-platform:studio:sessions:view',2,14,@studio_root,'sessions','ep:grid','ai-platform/studio/index?section=sessions','StudioSessions',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='sessions' AND deleted=0);
UPDATE system_menu SET name='会话管理', permission='ai-platform:studio:sessions:view', sort=14, component='ai-platform/studio/index?section=sessions' WHERE parent_id=@studio_root AND path='sessions' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=sessions') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='sessions' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '模型与 Token 用量','ai-platform:studio:usage:view',2,15,@studio_root,'usage','ep:grid','ai-platform/studio/index?section=usage','StudioUsage',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='usage' AND deleted=0);
UPDATE system_menu SET name='模型与 Token 用量', permission='ai-platform:studio:usage:view', sort=15, component='ai-platform/studio/index?section=usage' WHERE parent_id=@studio_root AND path='usage' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=usage') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='usage' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '智能体反馈','ai-platform:studio:feedback:view',2,16,@studio_root,'feedback','ep:grid','ai-platform/studio/index?section=feedback','StudioFeedback',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='feedback' AND deleted=0);
UPDATE system_menu SET name='智能体反馈', permission='ai-platform:studio:feedback:view', sort=16, component='ai-platform/studio/index?section=feedback' WHERE parent_id=@studio_root AND path='feedback' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=feedback') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='feedback' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '后台作业','ai-platform:studio:jobs:view',2,17,@studio_root,'jobs','ep:grid','ai-platform/studio/index?section=jobs','StudioJobs',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='jobs' AND deleted=0);
UPDATE system_menu SET name='后台作业', permission='ai-platform:studio:jobs:view', sort=17, component='ai-platform/studio/index?section=jobs' WHERE parent_id=@studio_root AND path='jobs' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=jobs') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='jobs' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '后台作业 · 操作','ai-platform:studio:jobs:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:jobs:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '后台作业 · 删除','ai-platform:studio:jobs:delete',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:jobs:delete' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '引擎配置','ai-platform:studio:settings:view',2,18,@studio_root,'settings','ep:grid','ai-platform/studio/index?section=settings','StudioSettings',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='settings' AND deleted=0);
UPDATE system_menu SET name='引擎配置', permission='ai-platform:studio:settings:view', sort=18, component='ai-platform/studio/index?section=settings' WHERE parent_id=@studio_root AND path='settings' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=settings') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='settings' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '引擎配置 · 操作','ai-platform:studio:settings:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:settings:write' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '个人沙箱','ai-platform:studio:sandbox:view',2,19,@studio_root,'sandbox','ep:grid','ai-platform/studio/index?section=sandbox','StudioSandbox',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@studio_root AND path='sandbox' AND deleted=0);
UPDATE system_menu SET name='个人沙箱', permission='ai-platform:studio:sandbox:view', sort=19, component='ai-platform/studio/index?section=sandbox' WHERE parent_id=@studio_root AND path='sandbox' AND (component='ai-platform/studio/index' OR component='ai-platform/studio/index?section=sandbox') AND deleted=0;
SET @studio_page=(SELECT id FROM system_menu WHERE parent_id=@studio_root AND path='sandbox' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '个人沙箱 · 操作','ai-platform:studio:sandbox:write',3,1,@studio_page,'',0 WHERE NOT EXISTS
(SELECT 1 FROM system_menu WHERE parent_id=@studio_page AND permission='ai-platform:studio:sandbox:write' AND deleted=0);
COMMIT;
