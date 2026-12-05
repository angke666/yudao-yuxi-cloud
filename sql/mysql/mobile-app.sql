-- Apply to the integration service datasource.
CREATE TABLE IF NOT EXISTS mobile_app_release (
 tenant_id BIGINT NOT NULL, revision BIGINT NOT NULL, publisher BIGINT NOT NULL,
 settings JSON NOT NULL, created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
 PRIMARY KEY (tenant_id,revision)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
