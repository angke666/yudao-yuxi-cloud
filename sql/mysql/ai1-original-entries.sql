-- Retain the upstream named routes used by Spring AI deep links as well as the existing RAGFlow URLs.
-- Apply after ragflow-native-menus.sql. Entitlements are assigned by the tenant package and role.
START TRANSACTION;
INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component_name,keep_alive)
SELECT 'Spring AI 工具','',1,90,791,'spring-tools','ep:tools','AiSpringTools',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=791 AND path='spring-tools' AND deleted=0);
SET @spring_tools=(SELECT id FROM system_menu WHERE parent_id=791 AND path='spring-tools' AND deleted=0 LIMIT 1);
UPDATE system_menu SET component_name='WorkspaceRagflowChat' WHERE id=792 AND parent_id=791 AND component='ragflow/assistant/index' AND deleted=0;
INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '原版多模态会话','',2,1,@spring_tools,'session','ep:grid','ai1/session/my/index','AiSession',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@spring_tools AND path='session' AND deleted=0);
UPDATE system_menu SET component_name='WorkspaceRagflowAgents' WHERE id=25400 AND parent_id=791 AND component='ragflow/agents/index' AND deleted=0;
INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '原版 Agent 配置','',2,2,@spring_tools,'agent','ep:grid','ai1/agent/my/index','AiAgentConfig',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@spring_tools AND path='agent' AND deleted=0);
UPDATE system_menu SET component_name='WorkspaceRagflowKnowledge' WHERE id=850 AND parent_id=791 AND component='ragflow/knowledge/index' AND deleted=0;
INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '原版知识库','',2,3,@spring_tools,'knowledge','ep:grid','ai1/knowledge/my/index','AiKnowledgeConfig',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@spring_tools AND path='knowledge' AND deleted=0);
UPDATE system_menu SET component_name='WorkspaceRagflowPublished' WHERE id=911 AND parent_id=791 AND component='ragflow/workflows/index' AND deleted=0;
INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '原版工作流','',2,4,@spring_tools,'workflow','ep:grid','ai1/workflow/index','AiWorkflow',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@spring_tools AND path='workflow' AND deleted=0);
UPDATE system_menu SET component_name='WorkspaceRagflowModels' WHERE id=800 AND parent_id=793 AND component='ragflow/models/index' AND deleted=0;
INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '模型与供应商配置','',2,5,@spring_tools,'model','ep:grid','ai1/model/index','AiModel',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@spring_tools AND path='model' AND deleted=0);
UPDATE system_menu SET component_name='WorkspaceRagflowStudio' WHERE id=25464 AND parent_id=793 AND component='ragflow/studio/index' AND deleted=0;
INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '原版工作流管理','',2,6,@spring_tools,'workflow-manager','ep:grid','ai1/workflow/manager/index','AiWorkflowManager',0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@spring_tools AND path='workflow-manager' AND deleted=0);
COMMIT;
