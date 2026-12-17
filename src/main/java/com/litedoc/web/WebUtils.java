package com.litedoc.web;

import com.litedoc.common.ApiException;

import javax.servlet.http.HttpServletRequest;
import java.util.Map;

public final class WebUtils {
    private WebUtils() {
    }

    public static String str(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        return value == null ? null : String.valueOf(value);
    }

    public static String required(Map<String, Object> body, String key, String message) {
        String value = str(body, key);
        if (value == null || value.trim().isEmpty()) {
            throw ApiException.badRequest(message);
        }
        return value.trim();
    }

    public static Boolean bool(Map<String, Object> body, String key) {
        Object value = body == null ? null : body.get(key);
        if (value == null) return null;
        if (value instanceof Boolean) return (Boolean) value;
        return "true".equalsIgnoreCase(String.valueOf(value)) || "1".equals(String.valueOf(value));
    }

    public static Integer integer(Map<String, Object> body, String key, Integer fallback) {
        Object value = body == null ? null : body.get(key);
        if (value == null) return fallback;
        try {
            return Integer.valueOf(String.valueOf(value));
        } catch (Exception ex) {
            return fallback;
        }
    }

    public static String ip(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.trim().isEmpty()) {
            return forwarded.split(",")[0].trim();
        }
        String real = request.getHeader("X-Real-IP");
        return real == null || real.trim().isEmpty() ? request.getRemoteAddr() : real.trim();
    }

    public static String baseUrl(HttpServletRequest request, String configured) {
        if (configured != null && !configured.trim().isEmpty()) {
            String base = configured.trim();
            return base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
        }
        String scheme = request.getHeader("X-Forwarded-Proto");
        if (scheme == null || scheme.trim().isEmpty()) scheme = request.getScheme();
        String host = request.getHeader("X-Forwarded-Host");
        if (host == null || host.trim().isEmpty()) host = request.getHeader("Host");
        return scheme + "://" + host;
    }
}
