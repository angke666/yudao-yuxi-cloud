-- Optional for upgrades from the combined demo, standard for a new standalone workspace.
-- Run after ragflow-integration.sql. No original AI menu IDs, components or privileges are required.
START TRANSACTION;
SET @rf_workspace=(SELECT id FROM system_menu WHERE parent_id=0 AND path='/ragflow' AND deleted=0 LIMIT 1);
UPDATE system_menu SET visible=1 WHERE id=@rf_workspace;

INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '助手目录','ragflow:assistant:use',2,2,@rf_workspace,'agents','ep:user','ragflow/agents/index','RagflowWorkspaceAgents',0
WHERE @rf_workspace IS NOT NULL AND NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@rf_workspace AND path='agents' AND deleted=0);
INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '已发布工作流','ragflow:assistant:use',2,4,@rf_workspace,'workflows','ep:connection','ragflow/workflows/index','RagflowWorkspaceRuns',0
WHERE @rf_workspace IS NOT NULL AND NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@rf_workspace AND path='workflows' AND deleted=0);
INSERT INTO system_menu (name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '模型目录','ragflow:model:read',2,5,@rf_workspace,'models','ep:cpu','ragflow/models/index','RagflowWorkspaceModels',0
WHERE @rf_workspace IS NOT NULL AND NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@rf_workspace AND path='models' AND deleted=0);

-- A previous compatibility install may have assigned action buttons beneath the old AI tree.
-- Keep the independent workspace grantable by itself without moving anybody's existing buttons.
SET @rf_editor=(SELECT id FROM system_menu WHERE parent_id=@rf_workspace AND path='studio' AND deleted=0 LIMIT 1);
SET @rf_library=(SELECT id FROM system_menu WHERE parent_id=@rf_workspace AND path='knowledge' AND deleted=0 LIMIT 1);
INSERT INTO system_menu(name,permission,type,sort,parent_id)
SELECT '编辑与试跑','ragflow:studio:edit',3,1,@rf_editor WHERE @rf_editor IS NOT NULL
AND NOT EXISTS(SELECT 1 FROM system_menu WHERE parent_id=@rf_editor AND permission='ragflow:studio:edit' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id)
SELECT '发布工作流','ragflow:studio:publish',3,2,@rf_editor WHERE @rf_editor IS NOT NULL
AND NOT EXISTS(SELECT 1 FROM system_menu WHERE parent_id=@rf_editor AND permission='ragflow:studio:publish' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id)
SELECT '上传与解析','ragflow:knowledge:write',3,1,@rf_library WHERE @rf_library IS NOT NULL
AND NOT EXISTS(SELECT 1 FROM system_menu WHERE parent_id=@rf_library AND permission='ragflow:knowledge:write' AND deleted=0);
COMMIT;
