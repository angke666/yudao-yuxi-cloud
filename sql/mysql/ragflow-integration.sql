-- MySQL 8. Run after the Cloud schema. Assign these menus to the intended tenant packages and roles.
CREATE TABLE IF NOT EXISTS ragflow_session (
    id CHAR(36) NOT NULL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    assistant VARCHAR(64) NOT NULL,
    title VARCHAR(120) NOT NULL,
    agent_id VARCHAR(128) NOT NULL,
    dataset_id VARCHAR(128) NOT NULL,
    remote_id VARCHAR(128) NULL,
    active_turn CHAR(36) NULL,
    lease_until DATETIME(3) NULL,
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    KEY idx_ragflow_session_owner (tenant_id, user_id, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ragflow_turn (
    session_id CHAR(36) NOT NULL,
    id CHAR(36) NOT NULL,
    question TEXT NOT NULL,
    answer MEDIUMTEXT NOT NULL,
    status VARCHAR(12) NOT NULL,
    sources MEDIUMTEXT NOT NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (session_id, id),
    KEY idx_ragflow_turn_order (session_id, created_at),
    CONSTRAINT fk_ragflow_turn_session FOREIGN KEY (session_id) REFERENCES ragflow_session(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS ragflow_workflow (
    tenant_id BIGINT NOT NULL,
    code VARCHAR(64) NOT NULL,
    dataset_id VARCHAR(128) NOT NULL,
    name VARCHAR(160) NOT NULL,
    description TEXT NOT NULL,
    draft_dsl MEDIUMTEXT NOT NULL,
    revision BIGINT NOT NULL DEFAULT 1,
    tested_revision BIGINT NULL,
    published_revision BIGINT NOT NULL DEFAULT 0,
    remote_id VARCHAR(128) NULL,
    from_config BOOLEAN NOT NULL DEFAULT FALSE,
    remote_signature CHAR(64) NULL,
    live_name VARCHAR(160) NULL,
    live_description TEXT NULL,
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (tenant_id, code),
    KEY idx_ragflow_workflow_dataset (tenant_id,dataset_id,updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

START TRANSACTION;
INSERT INTO system_menu (name, type, sort, parent_id, path, icon)
SELECT 'AI 工作台', 1, 30, 0, '/ragflow', 'ep:chat-line-round'
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=0 AND path='/ragflow' AND deleted=0);
SET @rf_root = (SELECT id FROM system_menu WHERE parent_id=0 AND path='/ragflow' AND deleted=0 LIMIT 1);
INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, keep_alive)
SELECT '业务助手', 'ragflow:assistant:use', 2, 1, @rf_root, 'assistant', 'ep:chat-dot-round',
       'ragflow/assistant/index', 'RagflowAssistant', 0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@rf_root AND path='assistant' AND deleted=0);
INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, keep_alive)
SELECT '知识库', 'ragflow:knowledge:read', 2, 2, @rf_root, 'knowledge', 'ep:reading',
       'ragflow/knowledge/index', 'RagflowKnowledge', 0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE parent_id=@rf_root AND path='knowledge' AND deleted=0);
SET @rf_knowledge = (SELECT id FROM system_menu WHERE parent_id=@rf_root AND path='knowledge' AND deleted=0 LIMIT 1);
INSERT INTO system_menu (name, permission, type, sort, parent_id)
SELECT '上传与解析', 'ragflow:knowledge:write', 3, 1, @rf_knowledge
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE type=3 AND permission='ragflow:knowledge:write' AND deleted=0);

-- 兼容早期的编排入口，原有只读授权不自动升级为编辑和发布权。
INSERT INTO system_menu (name, permission, type, sort, parent_id, path, icon, component, component_name, keep_alive)
SELECT '工作流管理', 'ragflow:studio:open', 2, 3, @rf_root, 'studio', 'ep:connection', 'ragflow/studio/index', 'RagflowStudio', 0
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE component_name='RagflowStudio' AND deleted=0);
UPDATE system_menu SET name='工作流管理',type=2,parent_id=@rf_root,path='studio',component='ragflow/studio/index',keep_alive=0
WHERE component_name='RagflowStudio' AND deleted=0;
SET @rf_studio=(SELECT id FROM system_menu WHERE component_name='RagflowStudio' AND deleted=0 LIMIT 1);
INSERT INTO system_menu (name,permission,type,sort,parent_id)
SELECT '编辑与试跑','ragflow:studio:edit',3,1,@rf_studio
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission='ragflow:studio:edit' AND deleted=0);
INSERT INTO system_menu (name,permission,type,sort,parent_id)
SELECT '发布工作流','ragflow:studio:publish',3,2,@rf_studio
WHERE NOT EXISTS (SELECT 1 FROM system_menu WHERE permission='ragflow:studio:publish' AND deleted=0);
COMMIT;
