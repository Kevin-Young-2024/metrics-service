CREATE TABLE IF NOT EXISTS deployment (
    id           BIGINT AUTO_INCREMENT PRIMARY KEY,
    service      VARCHAR(120) NOT NULL,
    sha          VARCHAR(64)  NOT NULL,
    promotion_id VARCHAR(120),
    committed_at TIMESTAMP    NOT NULL,
    deployed_at  TIMESTAMP    NOT NULL,
    failed       BOOLEAN      NOT NULL DEFAULT FALSE,
    note         VARCHAR(500)
);

CREATE TABLE IF NOT EXISTS defect (
    id        BIGINT AUTO_INCREMENT PRIMARY KEY,
    defect_id VARCHAR(120) NOT NULL,
    service   VARCHAR(120) NOT NULL,
    stage     VARCHAR(8)   NOT NULL,
    found_at  TIMESTAMP    NOT NULL,
    CONSTRAINT uk_defect UNIQUE (defect_id, service)
);

-- 需求提出时间，可空。老数据没有这一列，补列时保持 NULL，不猜
ALTER TABLE deployment ADD COLUMN IF NOT EXISTS requirement_at TIMESTAMP;

CREATE INDEX IF NOT EXISTS idx_deploy_deployed_at ON deployment(deployed_at);
CREATE INDEX IF NOT EXISTS idx_defect_found_at ON defect(found_at);
