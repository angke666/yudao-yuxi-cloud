CREATE TABLE IF NOT EXISTS ai_platform_usage_source (
 tenant_id BIGINT NOT NULL, engine_app VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
 engine_run_id VARCHAR(64) COLLATE utf8mb4_bin NOT NULL, thread_id VARCHAR(255) NOT NULL,
 agent VARCHAR(128), PRIMARY KEY (tenant_id,engine_app,engine_run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
-- @database system
-- Assign the personal ledger to employee packages explicitly. The two role-ceiling permissions
-- are for trusted administrators of dedicated planes, in addition to individual menu actions.
SET @workshop=(SELECT id FROM system_menu WHERE path='/ai-workshop' AND parent_id=0 AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '我的模型用量','ai-platform:usage:query',2,20,@workshop,'my-usage','ep:data-analysis','ai-platform/usage/index','EmployeeModelUsage',0
WHERE @workshop IS NOT NULL AND NOT EXISTS(SELECT 1 FROM system_menu WHERE parent_id=@workshop AND path='my-usage' AND deleted=0);
SET @studio=(SELECT id FROM system_menu WHERE path='/ai-studio' AND parent_id=0 AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '管理有权维护的 AI 资源','ai-platform:studio:resources:manage',3,90,@studio,'',0
WHERE @studio IS NOT NULL AND NOT EXISTS(SELECT 1 FROM system_menu WHERE permission='ai-platform:studio:resources:manage' AND deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '管理租户专属引擎','ai-platform:studio:instance:manage',3,91,@studio,'',0
WHERE @studio IS NOT NULL AND NOT EXISTS(SELECT 1 FROM system_menu WHERE permission='ai-platform:studio:instance:manage' AND deleted=0);
