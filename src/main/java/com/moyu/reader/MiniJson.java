package com.moyu.reader;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 解析器（递归下降）。
 *
 * <p>刻意不依赖 Gson / Jackson：IDEA 各版本内置第三方库的位置和可见性并不一致，
 * 用 JDK 自带能力解析可以把插件的运行时依赖降到只有平台本身。
 * 支持对象、数组、字符串（含 Unicode 转义）、整数、浮点、布尔、null。</p>
 */
public final class MiniJson {

    private final String src;
    private int pos;

    private MiniJson(String src) {
        this.src = src;
    }

    public static Object parse(String text) {
        if (text == null || text.length() == 0) {
            return null;
        }
        try {
            MiniJson p = new MiniJson(text);
            p.skipWs();
            Object v = p.value();
            p.skipWs();
            // 被掐断的半截 JSON 或尾部混入脏字符时不能静默返回部分数据：
            // 否则 data 少几条、paging.next 丢失会被误判成「已经到底了」
            return p.pos == p.src.length() ? v : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private Object value() {
        skipWs();
        if (pos >= src.length()) {
            return null;
        }
        char c = src.charAt(pos);
        if (c == '{') {
            return object();
        }
        if (c == '[') {
            return array();
        }
        if (c == '"') {
            return string();
        }
        if (c == 't') {
            skipWord("true");
            return Boolean.TRUE;
        }
        if (c == 'f') {
            skipWord("false");
            return Boolean.FALSE;
        }
        if (c == 'n') {
            skipWord("null");
            return null;
        }
        if (c == '-' || (c >= '0' && c <= '9')) {
            return number();
        }
        throw new IllegalArgumentException("Unexpected char '" + c + "' at " + pos);
    }

    private Map<String, Object> object() {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        pos++; // {
        skipWs();
        if (peek() == '}') {
            pos++;
            return map;
        }
        while (pos < src.length()) {
            skipWs();
            String key = string();
            skipWs();
            if (peek() != ':') {
                throw new IllegalArgumentException("Expected ':' at " + pos);
            }
            pos++;
            map.put(key, value());
            skipWs();
            char c = peek();
            if (c == ',') {
                pos++;
                continue;
            }
            if (c == '}') {
                pos++;
                return map;
            }
            throw new IllegalArgumentException("Expected ',' or '}' at " + pos);
        }
        throw new IllegalArgumentException("Unterminated object at " + pos);
    }

    private List<Object> array() {
        List<Object> list = new ArrayList<Object>();
        pos++; // [
        skipWs();
        if (peek() == ']') {
            pos++;
            return list;
        }
        while (pos < src.length()) {
            list.add(value());
            skipWs();
            char c = peek();
            if (c == ',') {
                pos++;
                continue;
            }
            if (c == ']') {
                pos++;
                return list;
            }
            throw new IllegalArgumentException("Expected ',' or ']' at " + pos);
        }
        throw new IllegalArgumentException("Unterminated array at " + pos);
    }

    private String string() {
        skipWs();
        if (peek() != '"') {
            throw new IllegalArgumentException("Expected string at " + pos);
        }
        pos++;
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos++);
            if (c == '"') {
                return sb.toString();
            }
            if (c != '\\') {
                sb.append(c);
                continue;
            }
            if (pos >= src.length()) {
                break;
            }
            char e = src.charAt(pos++);
            switch (e) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (pos + 4 <= src.length()) {
                        try {
                            int cp = Integer.parseInt(src.substring(pos, pos + 4), 16);
                            pos += 4;
                            if (cp >= 0xD800 && cp <= 0xDBFF && pos + 6 <= src.length()
                                    && src.charAt(pos) == '\\' && src.charAt(pos + 1) == 'u') {
                                try {
                                    int low = Integer.parseInt(src.substring(pos + 2, pos + 6), 16);
                                    if (low >= 0xDC00 && low <= 0xDFFF) {
                                        cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
                                        pos += 6;
                                    }
                                } catch (NumberFormatException ignored) { }
                            }
                            sb.appendCodePoint(cp);
                        } catch (RuntimeException ignored) {
                            sb.append('?');
                        }
                    }
                    break;
                default: sb.append(e); break;
            }
        }
        throw new IllegalArgumentException("Unterminated string at " + pos);
    }

    private Object number() {
        int start = pos;
        boolean floating = false;
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if ((c >= '0' && c <= '9') || c == '-' || c == '+') {
                pos++;
            } else if (c == '.' || c == 'e' || c == 'E') {
                floating = true;
                pos++;
            } else {
                break;
            }
        }
        String raw = src.substring(start, pos);
        try {
            // 知乎的 id 是 19 位数字，超过 double 的精确范围，必须走 long
            return floating ? (Object) Double.valueOf(raw) : (Object) Long.valueOf(raw);
        } catch (NumberFormatException e) {
            try {
                return Double.valueOf(raw);
            } catch (NumberFormatException e2) {
                return Long.valueOf(0L);
            }
        }
    }

    private void skipWord(String word) {
        if (src.regionMatches(pos, word, 0, word.length())) {
            pos += word.length();
        } else {
            throw new IllegalArgumentException("Expected " + word + " at " + pos);
        }
    }

    private char peek() {
        return pos < src.length() ? src.charAt(pos) : '\0';
    }

    private void skipWs() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '\uFEFF') {
                pos++;
            } else {
                break;
            }
        }
    }

    // ---------------- 便捷访问 ----------------

    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<String, Object>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> arr(Object o) {
        return o instanceof List ? (List<Object>) o : new ArrayList<Object>();
    }

    public static String str(Object o, String def) {
        if (o == null) {
            return def;
        }
        if (o instanceof String) {
            return (String) o;
        }
        if (o instanceof Number || o instanceof Boolean) {
            return String.valueOf(o);
        }
        return def;
    }

    public static long num(Object o, long def) {
        if (o instanceof Number) {
            return ((Number) o).longValue();
        }
        if (o instanceof String) {
            try {
                return Long.parseLong((String) o);
            } catch (NumberFormatException ignored) {
                return def;
            }
        }
        return def;
    }

    /** 逐层取值，键为数字字符串时按数组下标处理。 */
    public static Object at(Object root, String... path) {
        Object cur = root;
        for (String key : path) {
            if (cur instanceof Map) {
                cur = ((Map<?, ?>) cur).get(key);
            } else if (cur instanceof List) {
                List<?> list = (List<?>) cur;
                int idx;
                try {
                    idx = Integer.parseInt(key);
                } catch (NumberFormatException e) {
                    return null;
                }
                cur = idx >= 0 && idx < list.size() ? list.get(idx) : null;
            } else {
                return null;
            }
        }
        return cur;
    }

    public static String s(Object root, String... path) {
        return str(at(root, path), "");
    }

    public static long n(Object root, String... path) {
        return num(at(root, path), 0L);
    }
}
