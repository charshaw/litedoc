CREATE TABLE IF NOT EXISTS sd_doc_user (
    id VARCHAR(64) PRIMARY KEY,
    login_name VARCHAR(100) NOT NULL COLLATE NOCASE,
    password VARCHAR(100) NOT NULL,
    name VARCHAR(100) NOT NULL,
    email VARCHAR(200),
    phone VARCHAR(200),
    avatar_color VARCHAR(20) NOT NULL DEFAULT '#6B7FA3',
    login_ip VARCHAR(100),
    login_date DATETIME,
    login_fail_count INTEGER NOT NULL DEFAULT 0,
    login_flag VARCHAR(16) NOT NULL DEFAULT '0',
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_doc_user_login ON sd_doc_user(login_name);

CREATE TABLE IF NOT EXISTS sd_doc_role (
    id VARCHAR(64) PRIMARY KEY,
    name VARCHAR(100) NOT NULL,
    enname VARCHAR(64) NOT NULL,
    role_type VARCHAR(32) NOT NULL DEFAULT 'BUSINESS',
    useable VARCHAR(16) NOT NULL DEFAULT '1',
    is_sys VARCHAR(16) NOT NULL DEFAULT '1',
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_doc_role_enname ON sd_doc_role(enname);

CREATE TABLE IF NOT EXISTS sd_doc_role_permission (
    role_id VARCHAR(64) NOT NULL,
    permission_code VARCHAR(64) NOT NULL,
    create_by VARCHAR(64),
    create_date DATETIME,
    update_by VARCHAR(64),
    update_date DATETIME,
    del_flag INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (role_id, permission_code)
);
CREATE INDEX IF NOT EXISTS idx_sd_doc_role_perm_role ON sd_doc_role_permission(role_id);

CREATE TABLE IF NOT EXISTS sd_doc_user_role (
    user_id VARCHAR(64) NOT NULL,
    role_id VARCHAR(64) NOT NULL,
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255),
    PRIMARY KEY (user_id, role_id)
);

CREATE TABLE IF NOT EXISTS sd_doc_project_folder (
    id VARCHAR(64) PRIMARY KEY,
    parent_id VARCHAR(64) NOT NULL DEFAULT '0',
    parent_ids VARCHAR(2000) NOT NULL DEFAULT '0,',
    name VARCHAR(150) NOT NULL,
    path VARCHAR(1500) NOT NULL,
    sort INTEGER NOT NULL DEFAULT 0,
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE INDEX IF NOT EXISTS idx_sd_doc_project_folder_parent ON sd_doc_project_folder(parent_id);
CREATE INDEX IF NOT EXISTS idx_sd_doc_project_folder_deleted ON sd_doc_project_folder(del_flag);

CREATE TABLE IF NOT EXISTS sd_doc_project (
    id VARCHAR(64) PRIMARY KEY,
    code VARCHAR(64) NOT NULL COLLATE NOCASE,
    name VARCHAR(150) NOT NULL,
    description VARCHAR(600),
    folder_id VARCHAR(64),
    owner_id VARCHAR(64) NOT NULL,
    visibility VARCHAR(16) NOT NULL DEFAULT 'PRIVATE',
    repo_key VARCHAR(64) NOT NULL,
    default_branch VARCHAR(64) NOT NULL DEFAULT 'master',
    repo_status VARCHAR(16) NOT NULL DEFAULT 'READY',
    repo_size BIGINT NOT NULL DEFAULT 0,
    last_commit_id VARCHAR(40),
    last_commit_message VARCHAR(500),
    last_commit_date DATETIME,
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_doc_project_code ON sd_doc_project(code);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_doc_project_repo_key ON sd_doc_project(repo_key);
CREATE INDEX IF NOT EXISTS idx_sd_doc_project_owner ON sd_doc_project(owner_id);

CREATE TABLE IF NOT EXISTS sd_doc_project_member (
    project_id VARCHAR(64) NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    role_id VARCHAR(64) NOT NULL,
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255),
    PRIMARY KEY (project_id, user_id)
);
CREATE INDEX IF NOT EXISTS idx_sd_doc_project_member_user ON sd_doc_project_member(user_id);

CREATE TABLE IF NOT EXISTS sd_doc_folder (
    id VARCHAR(64) PRIMARY KEY,
    project_id VARCHAR(64) NOT NULL,
    parent_id VARCHAR(64) NOT NULL DEFAULT '0',
    parent_ids VARCHAR(2000) NOT NULL DEFAULT '0,',
    name VARCHAR(150) NOT NULL,
    path VARCHAR(1000) NOT NULL,
    sort INTEGER NOT NULL DEFAULT 0,
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE INDEX IF NOT EXISTS idx_sd_doc_folder_project_parent ON sd_doc_folder(project_id, parent_id);

CREATE TABLE IF NOT EXISTS sd_doc_file (
    id VARCHAR(64) PRIMARY KEY,
    project_id VARCHAR(64) NOT NULL,
    folder_id VARCHAR(64) NOT NULL DEFAULT '0',
    name VARCHAR(255) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    path VARCHAR(1000) NOT NULL,
    extension VARCHAR(20) NOT NULL DEFAULT '',
    mime_type VARCHAR(150) NOT NULL DEFAULT 'application/octet-stream',
    size_bytes BIGINT NOT NULL DEFAULT 0,
    checksum_sha256 VARCHAR(64),
    git_commit VARCHAR(40),
    git_blob_id VARCHAR(40),
    current_version_no INTEGER NOT NULL DEFAULT 1,
    description VARCHAR(600),
    tags VARCHAR(500),
    extracted_text TEXT,
    download_count BIGINT NOT NULL DEFAULT 0,
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE INDEX IF NOT EXISTS idx_sd_doc_file_project_folder ON sd_doc_file(project_id, folder_id);
CREATE INDEX IF NOT EXISTS idx_sd_doc_file_project_path ON sd_doc_file(project_id, path);

CREATE TABLE IF NOT EXISTS sd_doc_file_version (
    id VARCHAR(64) PRIMARY KEY,
    project_id VARCHAR(64) NOT NULL,
    file_id VARCHAR(64) NOT NULL,
    path VARCHAR(1000) NOT NULL,
    version_no INTEGER NOT NULL,
    git_commit VARCHAR(40) NOT NULL,
    git_blob_id VARCHAR(40) NOT NULL,
    file_name VARCHAR(255) NOT NULL,
    size_bytes BIGINT NOT NULL DEFAULT 0,
    mime_type VARCHAR(150) NOT NULL DEFAULT 'application/octet-stream',
    checksum_sha256 VARCHAR(64),
    note VARCHAR(255),
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_doc_file_version_no ON sd_doc_file_version(file_id, version_no);
CREATE INDEX IF NOT EXISTS idx_sd_doc_file_version_file ON sd_doc_file_version(file_id);

CREATE TABLE IF NOT EXISTS sd_doc_share (
    id VARCHAR(64) PRIMARY KEY,
    project_id VARCHAR(64) NOT NULL,
    file_id VARCHAR(64) NOT NULL,
    token VARCHAR(96) NOT NULL,
    password VARCHAR(100),
    allow_download INTEGER NOT NULL DEFAULT 1,
    expire_date DATETIME,
    visit_count BIGINT NOT NULL DEFAULT 0,
    revoked_date DATETIME,
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_doc_share_token ON sd_doc_share(token);
CREATE INDEX IF NOT EXISTS idx_sd_doc_share_file ON sd_doc_share(file_id);

-- 字段命名与现有 MySQL 系统保持一致；MySQL 版本见 docs/schema-mysql.sql
CREATE TABLE IF NOT EXISTS sd_doc_access_token (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    name VARCHAR(100) NOT NULL,
    token_prefix VARCHAR(16) NOT NULL,
    token_hash VARCHAR(128) NOT NULL,
    expire_date DATETIME,
    last_used_date DATETIME DEFAULT NULL,
    last_used_ip VARCHAR(100) DEFAULT NULL,
    revoked_date DATETIME,
    create_by VARCHAR(64),
    create_date DATETIME NOT NULL,
    update_by VARCHAR(64),
    update_date DATETIME NOT NULL,
    remarks VARCHAR(255),
    del_flag INTEGER NOT NULL DEFAULT 0,
    ext1 VARCHAR(255), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255),
    ext6 VARCHAR(255), ext7 VARCHAR(255), ext8 VARCHAR(255), ext9 VARCHAR(255), ext10 VARCHAR(255)
);
CREATE UNIQUE INDEX IF NOT EXISTS uk_sd_doc_access_token_hash ON sd_doc_access_token(token_hash);
CREATE INDEX IF NOT EXISTS idx_sd_doc_access_token_user ON sd_doc_access_token(user_id);

CREATE TABLE IF NOT EXISTS sd_doc_audit_log (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64),
    login_name VARCHAR(100),
    action VARCHAR(64) NOT NULL,
    project_id VARCHAR(64),
    target_type VARCHAR(32),
    target_id VARCHAR(64),
    detail VARCHAR(1000),
    ip_address VARCHAR(100),
    request_path VARCHAR(255),
    create_date DATETIME NOT NULL,
    ext1 VARCHAR(100), ext2 VARCHAR(255), ext3 VARCHAR(255), ext4 VARCHAR(255), ext5 VARCHAR(255)
);
CREATE INDEX IF NOT EXISTS idx_doc_audit_created ON sd_doc_audit_log(create_date);
CREATE INDEX IF NOT EXISTS idx_doc_audit_project ON sd_doc_audit_log(project_id);
