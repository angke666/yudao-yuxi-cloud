-- 在已经执行 ragflow-integration.sql 且选择 RAGFlow 作为 AI 执行引擎的部署中运行。
-- 保留上游种子 ID、父子结构及路径，其它模块和角色授权不在此脚本内修改。
START TRANSACTION;
UPDATE system_menu SET name='AI 平台'
WHERE id=791 AND path='/ai1' AND name='AI Agent 平台（SpringAI）' AND deleted=0;
UPDATE system_menu SET component='ragflow/assistant/index',permission='ragflow:assistant:use',keep_alive=0
WHERE id=792 AND parent_id=791 AND path='session' AND deleted=0;
UPDATE system_menu SET component='ragflow/knowledge/index',permission='ragflow:knowledge:read',keep_alive=0
WHERE id=850 AND parent_id=791 AND path='knowledge' AND deleted=0;
UPDATE system_menu SET component='ragflow/workflows/index',permission='ragflow:assistant:use',keep_alive=0
WHERE id=911 AND parent_id=791 AND path='workflow' AND deleted=0;
UPDATE system_menu SET component='ragflow/agents/index',permission='ragflow:assistant:use',keep_alive=0
WHERE id=25400 AND parent_id=791 AND path='agent' AND deleted=0;
UPDATE system_menu SET component='ragflow/studio/index',permission='ragflow:studio:open',keep_alive=0
WHERE id=25464 AND parent_id=793 AND path='workflow' AND deleted=0;
UPDATE system_menu SET component='ragflow/models/index',permission='ragflow:model:read',keep_alive=0
WHERE id=800 AND parent_id=793 AND path='model' AND deleted=0;
UPDATE system_menu SET parent_id=25464 WHERE type=3 AND permission IN ('ragflow:studio:edit','ragflow:studio:publish') AND deleted=0;
UPDATE system_menu SET parent_id=850 WHERE type=3 AND permission='ragflow:knowledge:write' AND deleted=0;
-- 已收藏的 /ragflow/* 地址仍可使用；侧栏仅显示上游 /ai1 层级。
UPDATE system_menu SET visible=0 WHERE parent_id=0 AND path='/ragflow' AND deleted=0;
COMMIT;
