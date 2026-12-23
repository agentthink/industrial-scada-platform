-- V1__init_schema.sql
-- 通用工业数据平台 V0.1 核心表结构（PostgreSQL 16+ / TimescaleDB）

CREATE EXTENSION IF NOT EXISTS pgcrypto;

-- 用户表（RBAC 与审计基础）
CREATE TABLE sys_user (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    username varchar(64) NOT NULL UNIQUE,
    password_hash varchar(255) NOT NULL,
    display_name varchar(128) NOT NULL,
    role varchar(32) NOT NULL DEFAULT 'VIEWER'
        CHECK (role IN ('ADMIN', 'ENGINEER', 'OPERATOR', 'VIEWER')),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- 工程项目边界
CREATE TABLE sys_project (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_code varchar(64) NOT NULL UNIQUE,
    project_name varchar(128) NOT NULL,
    description text,
    status varchar(16) NOT NULL DEFAULT 'ACTIVE',
    config_version bigint NOT NULL DEFAULT 1,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- 树形业务资产节点（行业无关）
CREATE TABLE asset_node (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    parent_id uuid REFERENCES asset_node(id) ON DELETE RESTRICT,
    asset_code varchar(64) NOT NULL,
    asset_name varchar(128) NOT NULL,
    asset_type varchar(32) NOT NULL,
    sort_no integer NOT NULL DEFAULT 0,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, asset_code)
);
CREATE INDEX idx_asset_parent ON asset_node(project_id, parent_id);

-- 物理设备实例
CREATE TABLE device_instance (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    asset_id uuid REFERENCES asset_node(id) ON DELETE SET NULL,
    device_code varchar(64) NOT NULL,
    device_name varchar(128) NOT NULL,
    vendor varchar(64),
    model varchar(64),
    device_type varchar(32),
    enabled boolean NOT NULL DEFAULT true,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, device_code)
);

-- 独立通信数据源（承担连接与协议驱动隔离单元）
CREATE TABLE data_source (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    device_id uuid NOT NULL REFERENCES device_instance(id) ON DELETE CASCADE,
    source_code varchar(64) NOT NULL,
    source_name varchar(128) NOT NULL,
    protocol_code varchar(32) NOT NULL,
    driver_id varchar(64) NOT NULL,
    connection_config jsonb NOT NULL DEFAULT '{}'::jsonb,
    connect_timeout_ms integer NOT NULL DEFAULT 5000,
    read_timeout_ms integer NOT NULL DEFAULT 3000,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, source_code)
);
CREATE INDEX idx_data_source_device ON data_source(device_id);

-- 采集调度组
CREATE TABLE collect_group (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    data_source_id uuid NOT NULL REFERENCES data_source(id) ON DELETE CASCADE,
    group_code varchar(64) NOT NULL,
    group_name varchar(128) NOT NULL,
    scan_interval_ms integer NOT NULL CHECK (scan_interval_ms >= 50),
    read_timeout_ms integer NOT NULL DEFAULT 3000,
    max_batch_size integer NOT NULL DEFAULT 500,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(data_source_id, group_code)
);

-- 逻辑变量定义
CREATE TABLE tag_definition (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    asset_id uuid REFERENCES asset_node(id) ON DELETE SET NULL,
    tag_code varchar(128) NOT NULL,
    tag_name varchar(128) NOT NULL,
    description text,
    tag_source_type varchar(16) NOT NULL DEFAULT 'DEVICE'
        CHECK (tag_source_type IN ('DEVICE', 'COUNTER', 'DERIVED', 'CONSTANT', 'MANUAL')),
    value_type varchar(16) NOT NULL,
    unit varchar(32),
    semantic_tags jsonb NOT NULL DEFAULT '[]'::jsonb,
    metadata jsonb NOT NULL DEFAULT '{}'::jsonb,
    history_enabled boolean NOT NULL DEFAULT false,
    alarm_enabled boolean NOT NULL DEFAULT false,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, tag_code)
);
CREATE INDEX idx_tag_semantic_tags ON tag_definition USING gin (semantic_tags);

-- 逻辑变量到物理地址的绑定
CREATE TABLE tag_binding (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    tag_id uuid NOT NULL REFERENCES tag_definition(id) ON DELETE CASCADE,
    data_source_id uuid NOT NULL REFERENCES data_source(id) ON DELETE CASCADE,
    group_id uuid REFERENCES collect_group(id) ON DELETE SET NULL,
    address varchar(256) NOT NULL,
    address_config jsonb NOT NULL DEFAULT '{}'::jsonb,
    access_mode varchar(16) NOT NULL DEFAULT 'READ'
        CHECK (access_mode IN ('READ', 'WRITE', 'READ_WRITE')),
    raw_type varchar(16),
    scale numeric(20,8) NOT NULL DEFAULT 1,
    offset_value numeric(20,8) NOT NULL DEFAULT 0,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_binding_source_group ON tag_binding(data_source_id, group_id);
CREATE INDEX idx_binding_tag ON tag_binding(tag_id);
CREATE UNIQUE INDEX uq_tag_one_enabled_binding
    ON tag_binding(tag_id) WHERE enabled = true;

-- 实时快照表（低频同步落盘）
CREATE TABLE tag_realtime (
    tag_id uuid PRIMARY KEY REFERENCES tag_definition(id) ON DELETE CASCADE,
    raw_value jsonb,
    engineering_value jsonb,
    value_type varchar(16) NOT NULL,
    quality varchar(16) NOT NULL,
    source_timestamp timestamptz,
    received_timestamp timestamptz NOT NULL,
    error_code varchar(64),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- 时序历史表（物理化 numeric_value，支持 TimescaleDB 列式压缩与聚合）
CREATE TABLE tag_history (
    tag_id uuid NOT NULL REFERENCES tag_definition(id) ON DELETE CASCADE,
    received_timestamp timestamptz NOT NULL,
    source_timestamp timestamptz,
    numeric_value double precision,
    text_value text,
    extra_value jsonb,
    value_type varchar(16) NOT NULL,
    quality varchar(16) NOT NULL,
    PRIMARY KEY(tag_id, received_timestamp)
);
CREATE INDEX idx_tag_history_source_time
    ON tag_history(tag_id, source_timestamp DESC);

-- 若存在 TimescaleDB 扩展则自动转为 7 天 Chunk 超表并开启压缩与 365 天保留策略
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM pg_available_extensions WHERE name = 'timescaledb') THEN
        CREATE EXTENSION IF NOT EXISTS timescaledb;
        PERFORM create_hypertable(
            'tag_history',
            'received_timestamp',
            chunk_time_interval => INTERVAL '7 days',
            if_not_exists => TRUE
        );
        ALTER TABLE tag_history SET (
            timescaledb.compress,
            timescaledb.compress_segmentby = 'tag_id',
            timescaledb.compress_orderby = 'received_timestamp DESC'
        );
        PERFORM add_compression_policy('tag_history', INTERVAL '7 days', if_not_exists => TRUE);
        PERFORM add_retention_policy('tag_history', INTERVAL '365 days', if_not_exists => TRUE);
    END IF;
END $$;

-- 通用报警规则
CREATE TABLE alarm_rule (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    tag_id uuid NOT NULL REFERENCES tag_definition(id) ON DELETE CASCADE,
    rule_code varchar(64) NOT NULL,
    rule_name varchar(128) NOT NULL,
    category varchar(64),
    dimensions jsonb NOT NULL DEFAULT '{}'::jsonb,
    condition_config jsonb NOT NULL,
    severity varchar(16) NOT NULL DEFAULT 'WARNING',
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, rule_code)
);

-- 通用报警事件
CREATE TABLE alarm_event (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    rule_id uuid REFERENCES alarm_rule(id) ON DELETE SET NULL,
    tag_id uuid REFERENCES tag_definition(id) ON DELETE SET NULL,
    asset_id uuid REFERENCES asset_node(id) ON DELETE SET NULL,
    event_type varchar(16) NOT NULL,
    category varchar(64),
    dimensions jsonb NOT NULL DEFAULT '{}'::jsonb,
    severity varchar(16) NOT NULL,
    message text NOT NULL,
    value_snapshot jsonb,
    occurred_at timestamptz NOT NULL,
    recovered_at timestamptz,
    duration_seconds integer,
    acknowledged_at timestamptz,
    acknowledged_by uuid REFERENCES sys_user(id) ON DELETE SET NULL,
    status varchar(16) NOT NULL DEFAULT 'ACTIVE',
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_alarm_event_project_time
    ON alarm_event(project_id, occurred_at DESC);
CREATE INDEX idx_alarm_event_dimensions
    ON alarm_event USING gin (dimensions);

-- 通用累计器定义
CREATE TABLE counter_definition (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    asset_id uuid REFERENCES asset_node(id) ON DELETE SET NULL,
    output_tag_id uuid REFERENCES tag_definition(id) ON DELETE SET NULL,
    counter_code varchar(64) NOT NULL,
    counter_name varchar(128) NOT NULL,
    counter_type varchar(32) NOT NULL
        CHECK (counter_type IN ('DURATION_WHILE', 'EDGE_COUNT', 'DELTA_SUM')),
    condition_config jsonb NOT NULL,
    source_tag_id uuid REFERENCES tag_definition(id) ON DELETE SET NULL,
    unit varchar(32),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, counter_code)
);

-- 累计器运行快照
CREATE TABLE counter_snapshot (
    counter_id uuid PRIMARY KEY REFERENCES counter_definition(id) ON DELETE CASCADE,
    accumulated_value double precision NOT NULL DEFAULT 0,
    last_condition_met boolean NOT NULL DEFAULT false,
    last_source_value double precision,
    last_update_time timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- 通用事件帧规则（V0.2 演进预留）
CREATE TABLE event_frame_rule (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    asset_id uuid REFERENCES asset_node(id) ON DELETE SET NULL,
    rule_code varchar(64) NOT NULL,
    rule_name varchar(128) NOT NULL,
    frame_type varchar(32) NOT NULL DEFAULT 'CYCLE',
    trigger_config jsonb NOT NULL,
    capture_config jsonb NOT NULL DEFAULT '{}'::jsonb,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, rule_code)
);

CREATE TABLE event_frame_record (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    rule_id uuid NOT NULL REFERENCES event_frame_rule(id) ON DELETE CASCADE,
    asset_id uuid REFERENCES asset_node(id) ON DELETE SET NULL,
    frame_type varchar(32) NOT NULL,
    start_time timestamptz NOT NULL,
    end_time timestamptz,
    duration_ms bigint,
    phases jsonb NOT NULL DEFAULT '[]'::jsonb,
    metrics jsonb NOT NULL DEFAULT '{}'::jsonb,
    tags jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_event_frame_project_time
    ON event_frame_record(project_id, start_time DESC);

-- 通用维保寿命追踪项
CREATE TABLE maintenance_item (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    asset_id uuid REFERENCES asset_node(id) ON DELETE SET NULL,
    metric_tag_id uuid NOT NULL REFERENCES tag_definition(id) ON DELETE CASCADE,
    item_code varchar(64) NOT NULL,
    item_name varchar(128) NOT NULL,
    unit varchar(32) NOT NULL,
    standard_limit double precision NOT NULL,
    base_offset double precision NOT NULL DEFAULT 0,
    warning_pct numeric(5,4) NOT NULL DEFAULT 0.8000,
    alarm_pct numeric(5,4) NOT NULL DEFAULT 0.9500,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, item_code)
);

CREATE TABLE maintenance_record (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    item_id uuid NOT NULL REFERENCES maintenance_item(id) ON DELETE CASCADE,
    action_type varchar(16) NOT NULL
        CHECK (action_type IN ('RESET', 'REPLACE', 'REPAIR', 'INSPECT')),
    metric_value_before double precision NOT NULL,
    base_offset_after double precision NOT NULL,
    performed_by uuid REFERENCES sys_user(id) ON DELETE SET NULL,
    performed_at timestamptz NOT NULL DEFAULT now(),
    notes text,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_maint_record_item_time
    ON maintenance_record(item_id, performed_at DESC);

-- 组态视图配置表
CREATE TABLE view_config (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    view_id varchar(64) NOT NULL,
    view_name varchar(128) NOT NULL,
    route varchar(128),
    schema_version varchar(16) NOT NULL DEFAULT '1.0',
    config_json jsonb NOT NULL,
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, view_id)
);

-- 项目配置不可变版本快照
CREATE TABLE project_config_version (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid NOT NULL REFERENCES sys_project(id) ON DELETE CASCADE,
    version_no bigint NOT NULL,
    config_json jsonb NOT NULL,
    checksum varchar(128) NOT NULL,
    change_summary text,
    created_by uuid REFERENCES sys_user(id) ON DELETE SET NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(project_id, version_no)
);

-- 不可变审计日志
CREATE TABLE audit_log (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    project_id uuid REFERENCES sys_project(id) ON DELETE SET NULL,
    actor_id uuid,
    actor_type varchar(16) NOT NULL DEFAULT 'USER',
    action varchar(64) NOT NULL,
    resource_type varchar(64) NOT NULL,
    resource_id varchar(128),
    detail jsonb NOT NULL DEFAULT '{}'::jsonb,
    created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_project_time ON audit_log(project_id, created_at DESC);
