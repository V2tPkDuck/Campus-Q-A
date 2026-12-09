package edu.nbu.campusqa.core;

import java.util.LinkedHashMap;

/**
 * 一行数据库记录。列名统一小写，取值用类型化方法，避免到处强转。
 */
public class Row extends LinkedHashMap<String, Object> {

    public String s(String key) {
        Object v = get(key);
        return v == null ? "" : String.valueOf(v);
    }

    public String s(String key, String def) {
        Object v = get(key);
        return v == null ? def : String.valueOf(v);
    }

    public long l(String key) {
        Object v = get(key);
        if (v instanceof Number n) return n.longValue();
        if (v == null) return 0L;
        try {
            return Long.parseLong(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    public int i(String key) {
        return (int) l(key);
    }

    public double d(String key) {
        Object v = get(key);
        if (v instanceof Number n) return n.doubleValue();
        if (v == null) return 0d;
        try {
            return Double.parseDouble(String.valueOf(v).trim());
        } catch (NumberFormatException e) {
            return 0d;
        }
    }

    public boolean b(String key) {
        Object v = get(key);
        if (v instanceof Boolean bool) return bool;
        if (v instanceof Number n) return n.intValue() != 0;
        return "1".equals(String.valueOf(v)) || "true".equalsIgnoreCase(String.valueOf(v));
    }

    @Override
    public Row put(String key, Object value) {
        super.put(key, value);
        return this;
    }
}
