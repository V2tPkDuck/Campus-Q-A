package edu.nbu.campusqa.seed;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

/**
 * 建表脚本（幂等）。表结构说明见 docs/04-数据库设计说明书.md。
 */
public final class Schema {

    private Schema() {}

    private static final List<String> DDL = List.of(
            """
            CREATE TABLE IF NOT EXISTS users (
              id            INTEGER PRIMARY KEY AUTOINCREMENT,
              username      TEXT NOT NULL UNIQUE,
              name          TEXT NOT NULL,
              role          TEXT NOT NULL CHECK (role IN ('student','staff','expert')),
              dept          TEXT NOT NULL DEFAULT '',
              password_hash TEXT NOT NULL,
              created_at    TEXT NOT NULL
            )""",
            """
            CREATE TABLE IF NOT EXISTS categories (
              id          INTEGER PRIMARY KEY AUTOINCREMENT,
              name        TEXT NOT NULL UNIQUE,
              slug        TEXT NOT NULL UNIQUE,
              description TEXT NOT NULL DEFAULT '',
              sort_no     INTEGER NOT NULL DEFAULT 0
            )""",
            """
            CREATE TABLE IF NOT EXISTS kb_items (
              id          INTEGER PRIMARY KEY AUTOINCREMENT,
              category_id INTEGER NOT NULL REFERENCES categories(id),
              question    TEXT NOT NULL,
              answer      TEXT NOT NULL,
              steps       TEXT NOT NULL DEFAULT '',
              dept        TEXT NOT NULL DEFAULT '',
              channel     TEXT NOT NULL DEFAULT '',
              basis       TEXT NOT NULL DEFAULT '',
              tags        TEXT NOT NULL DEFAULT '',
              source_note TEXT NOT NULL DEFAULT '',
              status      TEXT NOT NULL DEFAULT 'draft'
                          CHECK (status IN ('draft','pending_review','published','archived')),
              version     INTEGER NOT NULL DEFAULT 1,
              author_id   INTEGER NOT NULL REFERENCES users(id),
              reviewer_id INTEGER REFERENCES users(id),
              review_note TEXT NOT NULL DEFAULT '',
              views       INTEGER NOT NULL DEFAULT 0,
              helpful     INTEGER NOT NULL DEFAULT 0,
              unhelpful   INTEGER NOT NULL DEFAULT 0,
              created_at  TEXT NOT NULL,
              updated_at  TEXT NOT NULL,
              published_at TEXT
            )""",
            """
            CREATE TABLE IF NOT EXISTS kb_revisions (
              id         INTEGER PRIMARY KEY AUTOINCREMENT,
              item_id    INTEGER NOT NULL REFERENCES kb_items(id),
              version    INTEGER NOT NULL,
              action     TEXT NOT NULL,
              snapshot   TEXT NOT NULL,
              editor_id  INTEGER NOT NULL REFERENCES users(id),
              note       TEXT NOT NULL DEFAULT '',
              created_at TEXT NOT NULL
            )""",
            """
            CREATE TABLE IF NOT EXISTS tickets (
              id             INTEGER PRIMARY KEY AUTOINCREMENT,
              code           TEXT NOT NULL UNIQUE,
              user_id        INTEGER NOT NULL REFERENCES users(id),
              question       TEXT NOT NULL,
              category_id    INTEGER REFERENCES categories(id),
              status         TEXT NOT NULL DEFAULT 'pending'
                             CHECK (status IN ('pending','accepted','answered','closed','cancelled')),
              priority       TEXT NOT NULL DEFAULT 'normal' CHECK (priority IN ('normal','urgent')),
              assignee_id    INTEGER REFERENCES users(id),
              answer         TEXT NOT NULL DEFAULT '',
              answer_at      TEXT,
              closed_at      TEXT,
              rating         INTEGER,
              rating_comment TEXT NOT NULL DEFAULT '',
              kb_item_id     INTEGER REFERENCES kb_items(id),
              created_at     TEXT NOT NULL,
              updated_at     TEXT NOT NULL
            )""",
            """
            CREATE TABLE IF NOT EXISTS asks (
              id              INTEGER PRIMARY KEY AUTOINCREMENT,
              user_id         INTEGER NOT NULL REFERENCES users(id),
              question        TEXT NOT NULL,
              matched_item_id INTEGER REFERENCES kb_items(id),
              score           REAL NOT NULL DEFAULT 0,
              hit             INTEGER NOT NULL DEFAULT 0,
              channel         TEXT NOT NULL DEFAULT 'qa',
              risk_tag        TEXT NOT NULL DEFAULT '',
              ticket_id       INTEGER REFERENCES tickets(id),
              rating          INTEGER,
              created_at      TEXT NOT NULL
            )""",
            """
            CREATE TABLE IF NOT EXISTS bookmarks (
              user_id    INTEGER NOT NULL REFERENCES users(id),
              item_id    INTEGER NOT NULL REFERENCES kb_items(id),
              created_at TEXT NOT NULL,
              PRIMARY KEY (user_id, item_id)
            )""",
            """
            CREATE TABLE IF NOT EXISTS events (
              id          INTEGER PRIMARY KEY AUTOINCREMENT,
              at          TEXT NOT NULL,
              actor_id    INTEGER,
              actor_name  TEXT NOT NULL DEFAULT '',
              action      TEXT NOT NULL,
              target_type TEXT NOT NULL DEFAULT '',
              target_id   INTEGER,
              detail      TEXT NOT NULL DEFAULT ''
            )""",
            "CREATE INDEX IF NOT EXISTS idx_kb_status ON kb_items(status)",
            "CREATE INDEX IF NOT EXISTS idx_kb_category ON kb_items(category_id)",
            "CREATE INDEX IF NOT EXISTS idx_asks_created ON asks(created_at)",
            "CREATE INDEX IF NOT EXISTS idx_tickets_status ON tickets(status)",
            "CREATE INDEX IF NOT EXISTS idx_events_at ON events(at)",
            """
            CREATE TABLE IF NOT EXISTS meta (
              key   TEXT PRIMARY KEY,
              value TEXT NOT NULL
            )"""
    );

    public static void migrate(Connection conn) throws SQLException {
        try (Statement st = conn.createStatement()) {
            for (String ddl : DDL) st.execute(ddl);
        }
    }
}
