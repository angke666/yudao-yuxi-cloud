CREATE TABLE IF NOT EXISTS ai_platform_release (
 tenant_id BIGINT NOT NULL, app VARCHAR(48) NOT NULL, version VARCHAR(48) NOT NULL,
 agent VARCHAR(96) NOT NULL, knowledge_id VARCHAR(96) NOT NULL, source_id VARCHAR(96) NOT NULL,
 PRIMARY KEY (tenant_id, app, version)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS ai_platform_release_engine (
 tenant_id BIGINT NOT NULL, app VARCHAR(48) NOT NULL, version VARCHAR(48) NOT NULL,
 engine_app VARCHAR(64) NOT NULL, engine_origin VARCHAR(512) NOT NULL, test_pricing BOOLEAN NOT NULL DEFAULT FALSE,
 PRIMARY KEY (tenant_id,app,version)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS ai_platform_run (
 id CHAR(36) PRIMARY KEY, tenant_id BIGINT NOT NULL, owner_id BIGINT NOT NULL,
 app VARCHAR(48) NOT NULL, version VARCHAR(48) NOT NULL, intent CHAR(36) NOT NULL,
 subject VARCHAR(96) NOT NULL, state VARCHAR(24) NOT NULL, session_id CHAR(36),
 evidence TEXT, receipt VARCHAR(128), approved_by BIGINT, approved_at DATETIME(6), created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE KEY uq_intent (tenant_id,owner_id,app,intent), KEY ix_history (tenant_id,owner_id,app,created_at)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS ai_review_ticket (
 id CHAR(36) PRIMARY KEY, tenant_id BIGINT NOT NULL, run_id CHAR(36) NOT NULL,
 subject VARCHAR(96) NOT NULL, created_by BIGINT NOT NULL, created_at DATETIME(6) DEFAULT CURRENT_TIMESTAMP(6),
 UNIQUE KEY uq_ticket (tenant_id,run_id)
) ENGINE=InnoDB;
CREATE TABLE IF NOT EXISTS ai_platform_usage (
 tenant_id BIGINT NOT NULL, owner_id BIGINT NOT NULL,
 app VARCHAR(48) NOT NULL, engine_app VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
 workflow_run_id CHAR(36) NOT NULL, engine_run_id VARCHAR(64) COLLATE utf8mb4_bin NOT NULL,
 operation_id VARCHAR(128) COLLATE utf8mb4_bin NOT NULL,
 input_tokens BIGINT, output_tokens BIGINT, total_tokens BIGINT,
 price_version VARCHAR(32), test_amount DECIMAL(28,8),
 PRIMARY KEY (tenant_id,engine_app,engine_run_id,operation_id),
 KEY ix_workflow_usage (tenant_id,owner_id,app,workflow_run_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
CREATE TABLE IF NOT EXISTS ai_platform_usage_sync (
 run_id CHAR(36) PRIMARY KEY, next_poll_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 KEY ix_usage_pending (next_poll_at,run_id)
) ENGINE=InnoDB;
-- @database system
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,icon,component,component_name,keep_alive)
SELECT '合同审核','ai-platform:review:use',2,2,m.id,'reviews','ep:document','ai-platform/review/index','ContractReview',0
FROM system_menu m WHERE m.path='/ai-workshop' AND m.deleted=0
AND NOT EXISTS(SELECT 1 FROM system_menu c WHERE c.parent_id=m.id AND c.path='reviews' AND c.deleted=0);
INSERT INTO system_menu(name,permission,type,sort,parent_id,path,keep_alive)
SELECT '确认并建工单','ai-platform:review:confirm',3,1,m.id,'',0
FROM system_menu m WHERE m.permission='ai-platform:review:use' AND m.deleted=0
AND NOT EXISTS(SELECT 1 FROM system_menu c WHERE c.parent_id=m.id AND c.permission='ai-platform:review:confirm' AND c.deleted=0);
