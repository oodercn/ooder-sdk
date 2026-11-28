package net.ooder.common.database.util;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.SimpleDateFormat;
import java.util.Date;

/**
 * 日期列读取兼容器（TODO-10）。
 *
 * <p><b>缺陷背景</b>：生成模板对 {@code java.util.Date} 字段落到 {@code rs.getObject} + 裸强转，
 * 存量库里的 TEXT 日期（{@code 2024-03-01} / {@code 2024/03/01} / {@code 20240301}）或
 * sqlite 默认的毫秒整数会抛 {@code ClassCastException}，整行映射失败。</p>
 *
 * <p>口径：**绝不因单个日期值格式异常打断整行映射** —— 解析失败返回 {@code null} 并保持列可读，
 * 由上层展示/后续迁移处理。</p>
 */
public final class DateValueReader {

    private static final String[] PATTERNS = {
            "yyyy-MM-dd HH:mm:ss.SSS",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd",
            "yyyy/MM/dd HH:mm:ss",
            "yyyy/MM/dd",
            "yyyyMMddHHmmss",
            "yyyyMMdd"
    };

    private DateValueReader() {
    }

    /**
     * 读取日期列，兼容 Date / 数字时间戳 / 常见文本格式。
     *
     * @return 解析结果；空值或无法解析 ⇒ {@code null}
     */
    public static Date read(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        return convert(value);
    }

    /** 对象 → 日期（供非 JDBC 场景复用）。 */
    public static Date convert(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Date) {
            return (Date) value;
        }
        if (value instanceof Number) {
            long n = ((Number) value).longValue();
            if (n <= 0) {
                return null;
            }
            // 10 位按秒、13 位按毫秒
            return new Date(n < 100000000000L ? n * 1000L : n);
        }
        String s = String.valueOf(value).trim();
        if (s.isEmpty()) {
            return null;
        }
        for (String p : PATTERNS) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(p);
                f.setLenient(false);
                return f.parse(s);
            } catch (Exception ignore) {
                // 尝试下一种格式
            }
        }
        return null;
    }

    /**
     * 日期 → 统一文本（{@code yyyy-MM-dd HH:mm:ss}），供写路径使用。
     *
     * <p>存量 TEXT 与新写入必须同一种表示，否则按日期等值/范围查询无法命中。</p>
     */
    public static String toText(Object value) {
        Date d = convert(value);
        if (d == null) {
            return null;
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(d);
    }
}
