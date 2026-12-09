package edu.nbu.campusqa.core;

import org.sqlite.SQLiteConfig;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 数据访问层：SQLite + 手写轻量映射。
 *
 * 关键点：
 * 1) 开启 WAL、busy_timeout=15s，允许读写并发；
 * 2) 事务模式设为 IMMEDIATE，写事务一开始就拿写锁，配合条件 UPDATE 实现乐观并发；
 * 3) 不做连接池：SQLite 本地文件连接开销很小，按请求开关反而更简单可靠。
 */
public final class Db {

    private Db() {}

    private static String url;
    private static SQLiteConfig config;

    public static synchronized void init(Path dbFile) {
        try {
            Files.createDirectories(dbFile.getParent());
        } catch (Exception e) {
            throw new IllegalStateException("无法创建数据目录：" + dbFile.getParent(), e);
        }
        url = "jdbc:sqlite:" + dbFile.toAbsolutePath();
        SQLiteConfig cfg = new SQLiteConfig();
        cfg.setJournalMode(SQLiteConfig.JournalMode.WAL);
        cfg.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        cfg.setBusyTimeout(15000);
        cfg.enforceForeignKeys(true);
        cfg.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        config = cfg;
        try {
            Class.forName("org.sqlite.JDBC");
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("未找到 sqlite-jdbc 驱动，请确认 lib/ 目录下有 sqlite-jdbc-*.jar", e);
        }
    }

    public static Connection open() throws SQLException {
        if (config == null) throw new IllegalStateException("Db.init() 尚未调用");
        return config.createConnection(url);
    }

    public interface Work<T> {
        T run(Connection conn) throws SQLException;
    }

    public static <T> T with(Work<T> work) {
        try (Connection c = open()) {
            return work.run(c);
        } catch (SQLException e) {
            throw new DbException(e);
        }
    }

    /** 写事务：IMMEDIATE 模式，冲突时最多等待 busy_timeout。 */
    public static <T> T tx(Work<T> work) {
        try (Connection c = open()) {
            c.setAutoCommit(false);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (RuntimeException | SQLException e) {
                try {
                    c.rollback();
                } catch (SQLException ignore) {
                    // 回滚失败不掩盖原始异常
                }
                if (e instanceof RuntimeException re) throw re;
                throw new DbException((SQLException) e);
            }
        } catch (SQLException e) {
            throw new DbException(e);
        }
    }

    public static Row one(String sql, Object... args) {
        return with(c -> one(c, sql, args));
    }

    public static Row one(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? read(rs) : null;
            }
        }
    }

    public static List<Row> list(String sql, Object... args) {
        return with(c -> list(c, sql, args));
    }

    public static List<Row> list(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                List<Row> rows = new ArrayList<>();
                while (rs.next()) rows.add(read(rs));
                return rows;
            }
        }
    }

    public static int exec(String sql, Object... args) {
        return with(c -> exec(c, sql, args));
    }

    public static int exec(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            return ps.executeUpdate();
        }
    }

    public static long insert(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, args);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0L;
            }
        }
    }

    public static long count(String sql, Object... args) {
        return with(c -> count(c, sql, args));
    }

    public static long count(Connection c, String sql, Object... args) throws SQLException {
        Row row = one(c, sql, args);
        if (row == null || row.isEmpty()) return 0L;
        Object v = row.values().iterator().next();
        return v instanceof Number n ? n.longValue() : 0L;
    }

    private static void bind(PreparedStatement ps, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object a = args[i];
            int idx = i + 1;
            if (a == null) ps.setNull(idx, java.sql.Types.NULL);
            else if (a instanceof Boolean b) ps.setInt(idx, b ? 1 : 0);
            else if (a instanceof Integer || a instanceof Long || a instanceof Short) ps.setLong(idx, ((Number) a).longValue());
            else if (a instanceof Number n) ps.setDouble(idx, n.doubleValue());
            else ps.setString(idx, String.valueOf(a));
        }
    }

    private static Row read(ResultSet rs) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        Row row = new Row();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            String label = md.getColumnLabel(i).toLowerCase(Locale.ROOT);
            Object v = rs.getObject(i);
            if (v instanceof Integer || v instanceof Short) v = ((Number) v).longValue();
            row.put(label, v);
        }
        return row;
    }

    public static final class DbException extends RuntimeException {
        public DbException(SQLException cause) {
            super(cause.getMessage(), cause);
        }

        public boolean isBusy() {
            String m = getMessage();
            return m != null && (m.contains("SQLITE_BUSY") || m.contains("database is locked"));
        }
    }
}
