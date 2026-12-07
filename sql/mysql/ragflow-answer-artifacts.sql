-- Framework-owned private exports of completed answers. Run after ragflow-integration.sql.
CREATE TABLE IF NOT EXISTS eap_answer_artifact (
    id CHAR(36) NOT NULL PRIMARY KEY,
    tenant_id BIGINT NOT NULL,
    owner_id BIGINT NOT NULL,
    session_id CHAR(36) NOT NULL,
    turn_id CHAR(36) NOT NULL,
    format VARCHAR(10) NOT NULL,
    status VARCHAR(12) NOT NULL,
    claim_id CHAR(36) NULL,
    lease_until DATETIME(3) NULL,
    file_size INT UNSIGNED NULL,
    sha256 CHAR(64) NULL,
    content MEDIUMBLOB NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    UNIQUE KEY uk_answer_format (session_id, turn_id, format),
    KEY idx_artifact_owner (tenant_id, owner_id, created_at),
    CONSTRAINT fk_eap_artifact_turn FOREIGN KEY (session_id, turn_id)
        REFERENCES ragflow_turn (session_id, id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
