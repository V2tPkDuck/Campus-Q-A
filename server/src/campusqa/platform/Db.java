package campusqa.platform;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 数据访问层：Spring 管理的 DataSource（H2，MySQL 兼容模式）+ 轻量手写映射。
 *
 * <p>与 v2.1 的 SQLite 直连版相比，连接的开与关改由 HikariCP 连接池负责：
 * {@link DbConfig} 启动时把 Spring 的 DataSource 挂到本类上，业务服务于是用同一套
 * {@code one/list/exec/insert/count/tx} 调用，SQL 基本不动。
 *
 * <p>并发控制不依赖数据库锁模式：仍用"条件 UPDATE + 影响行数"实现乐观并发，
 * 两个老师同时受理同一张工单时只有一个 UPDATE 能命中 status='pending'。
 */
public final class Db {

    private Db() {}

    private static volatile DataSource source;

    /** 由 {@link DbConfig} 在 Spring 容器启动时调用。 */
    public static void attach(DataSource dataSource) {
        source = dataSource;
    }

    private static Connection open() throws SQLException {
        DataSource ds = source;
        if (ds == null) throw new IllegalStateException("Db.attach() 尚未调用：DataSource 尚未就绪");
        return ds.getConnection();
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

    /** 写事务：失败回滚并还原自动提交标记，再把连接还给连接池。 */
    public static <T> T tx(Work<T> work) {
        try (Connection c = open()) {
            boolean autoCommit = c.getAutoCommit();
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
            } finally {
                try {
                    c.setAutoCommit(autoCommit);
                } catch (SQLException ignore) {
                    // 还原失败时连接会被连接池丢弃，不影响主流程
                }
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
            if (v instanceof Float f) v = f.doubleValue();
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