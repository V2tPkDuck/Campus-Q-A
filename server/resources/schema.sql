-- 宁事通 · 校园事务问答系统 表结构（H2 2.x，MODE=MySQL；由 spring.sql.init 在启动时幂等执行）
-- 与 v2.1 SQLite 版的 9 张表一一对应：仅把 AUTOINCREMENT/TEXT 改成 H2 等价类型，
-- 并把 meta(key,value) 的列名改成 k/v（KEY、VALUE 是 H2 保留字）。字段语义见 docx/设计报告.md。

CREATE TABLE IF NOT EXISTS users (
  id            BIGINT AUTO_INCREMENT PRIMARY KEY,
  username      VARCHAR(64) NOT NULL UNIQUE,
  name          VARCHAR(64) NOT NULL,
  role          VARCHAR(16) NOT NULL CHECK (role IN ('student','staff','expert')),
  dept          VARCHAR(128) NOT NULL DEFAULT '',
  password_hash VARCHAR(255) NOT NULL,
  created_at    VARCHAR(32) NOT NULL
);

CREATE TABLE IF NOT EXISTS categories (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  name        VARCHAR(64) NOT NULL UNIQUE,
  slug        VARCHAR(64) NOT NULL UNIQUE,
  description VARCHAR(255) NOT NULL DEFAULT '',
  sort_no     INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE IF NOT EXISTS kb_items (
  id           BIGINT AUTO_INCREMENT PRIMARY KEY,
  category_id  BIGINT NOT NULL REFERENCES categories(id),
  question     VARCHAR(255) NOT NULL,
  answer       VARCHAR(4000) NOT NULL,
  steps        VARCHAR(4000) NOT NULL DEFAULT '',
  dept         VARCHAR(128) NOT NULL DEFAULT '',
  channel      VARCHAR(128) NOT NULL DEFAULT '',
  basis        VARCHAR(500) NOT NULL DEFAULT '',
  tags         VARCHAR(255) NOT NULL DEFAULT '',
  source_note  VARCHAR(1000) NOT NULL DEFAULT '',
  status       VARCHAR(20) NOT NULL DEFAULT 'draft'
               CHECK (status IN ('draft','pending_review','published','archived')),
  version      INTEGER NOT NULL DEFAULT 1,
  author_id    BIGINT NOT NULL REFERENCES users(id),
  reviewer_id  BIGINT REFERENCES users(id),
  review_note  VARCHAR(1000) NOT NULL DEFAULT '',
  views        INTEGER NOT NULL DEFAULT 0,
  helpful      INTEGER NOT NULL DEFAULT 0,
  unhelpful    INTEGER NOT NULL DEFAULT 0,
  created_at   VARCHAR(32) NOT NULL,
  updated_at   VARCHAR(32) NOT NULL,
  published_at VARCHAR(32)
);

CREATE TABLE IF NOT EXISTS kb_revisions (
  id         BIGINT AUTO_INCREMENT PRIMARY KEY,
  item_id    BIGINT NOT NULL REFERENCES kb_items(id),
  version    INTEGER NOT NULL,
  action     VARCHAR(32) NOT NULL,
  snapshot   VARCHAR(4000) NOT NULL,
  editor_id  BIGINT NOT NULL REFERENCES users(id),
  note       VARCHAR(1000) NOT NULL DEFAULT '',
  created_at VARCHAR(32) NOT NULL
);

CREATE TABLE IF NOT EXISTS tickets (
  id             BIGINT AUTO_INCREMENT PRIMARY KEY,
  code           VARCHAR(64) NOT NULL UNIQUE,
  user_id        BIGINT NOT NULL REFERENCES users(id),
  question       VARCHAR(1000) NOT NULL,
  category_id    BIGINT REFERENCES categories(id),
  status         VARCHAR(20) NOT NULL DEFAULT 'pending'
                 CHECK (status IN ('pending','accepted','answered','closed','cancelled')),
  priority       VARCHAR(16) NOT NULL DEFAULT 'normal' CHECK (priority IN ('normal','urgent')),
  assignee_id    BIGINT REFERENCES users(id),
  answer         VARCHAR(4000) NOT NULL DEFAULT '',
  answer_at      VARCHAR(32),
  closed_at      VARCHAR(32),
  rating         INTEGER,
  rating_comment VARCHAR(500) NOT NULL DEFAULT '',
  kb_item_id     BIGINT REFERENCES kb_items(id),
  created_at     VARCHAR(32) NOT NULL,
  updated_at     VARCHAR(32) NOT NULL
);

CREATE TABLE IF NOT EXISTS asks (
  id              BIGINT AUTO_INCREMENT PRIMARY KEY,
  user_id         BIGINT NOT NULL REFERENCES users(id),
  question        VARCHAR(1000) NOT NULL,
  matched_item_id BIGINT REFERENCES kb_items(id),
  score           DOUBLE NOT NULL DEFAULT 0,
  hit             INTEGER NOT NULL DEFAULT 0,
  channel         VARCHAR(32) NOT NULL DEFAULT 'qa',
  risk_tag        VARCHAR(32) NOT NULL DEFAULT '',
  ticket_id       BIGINT REFERENCES tickets(id),
  rating          INTEGER,
  created_at      VARCHAR(32) NOT NULL
);

CREATE TABLE IF NOT EXISTS bookmarks (
  user_id    BIGINT NOT NULL REFERENCES users(id),
  item_id    BIGINT NOT NULL REFERENCES kb_items(id),
  created_at VARCHAR(32) NOT NULL,
  PRIMARY KEY (user_id, item_id)
);

CREATE TABLE IF NOT EXISTS events (
  id          BIGINT AUTO_INCREMENT PRIMARY KEY,
  at          VARCHAR(32) NOT NULL,
  actor_id    BIGINT,
  actor_name  VARCHAR(64) NOT NULL DEFAULT '',
  action      VARCHAR(64) NOT NULL,
  target_type VARCHAR(32) NOT NULL DEFAULT '',
  target_id   BIGINT,
  detail      VARCHAR(1000) NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_kb_status ON kb_items(status);
CREATE INDEX IF NOT EXISTS idx_kb_category ON kb_items(category_id);
CREATE INDEX IF NOT EXISTS idx_asks_created ON asks(created_at);
CREATE INDEX IF NOT EXISTS idx_tickets_status ON tickets(status);
CREATE INDEX IF NOT EXISTS idx_events_at ON events(at);

CREATE TABLE IF NOT EXISTS meta (
  k VARCHAR(64) PRIMARY KEY,
  v VARCHAR(255) NOT NULL
);