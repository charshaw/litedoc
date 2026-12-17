package com.litedoc.util;

import com.litedoc.common.ApiException;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class FileNames {
    private static final Set<String> BLOCKED_EXTENSIONS = new HashSet<String>(Arrays.asList(
            "exe", "bat", "cmd", "com", "msi", "ps1", "vbs", "scr", "jar", "sh", "dll"
    ));

    private FileNames() {
    }

    public static String cleanFileName(String raw) {
        if (raw == null) {
            throw ApiException.badRequest("文件名不能为空");
        }
        String name = raw.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        name = name.replaceAll("[\\x00-\\x1f\\x7f]", "").trim();
        name = name.replaceAll("[<>:\"|?*]", "_");
        while (name.endsWith(".") || name.endsWith(" ")) {
            name = name.substring(0, name.length() - 1);
        }
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            throw ApiException.badRequest("文件名不合法");
        }
        if (name.length() > 200) {
            throw ApiException.badRequest("文件名不能超过 200 个字符");
        }
        return name;
    }

    public static String cleanFolderName(String raw) {
        return cleanFileName(raw);
    }

    public static String extension(String fileName) {
        int dot = fileName.lastIndexOf('.');
        if (dot <= 0 || dot == fileName.length() - 1) {
            return "";
        }
        return fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static void validateUpload(String fileName) {
        String ext = extension(fileName);
        if (BLOCKED_EXTENSIONS.contains(ext)) {
            throw ApiException.badRequest("出于安全考虑，不支持上传 ." + ext + " 文件");
        }
    }

    public static String joinPath(String folderPath, String fileName) {
        if (folderPath == null || folderPath.isEmpty() || "/".equals(folderPath)) {
            return fileName;
        }
        return folderPath.endsWith("/") ? folderPath + fileName : folderPath + "/" + fileName;
    }

    public static String normalizeDirectory(String raw) {
        if (raw == null || raw.trim().isEmpty() || "/".equals(raw.trim())) {
            return "";
        }
        String value = raw.replace('\\', '/').trim();
        while (value.startsWith("/")) {
            value = value.substring(1);
        }
        while (value.endsWith("/")) {
            value = value.substring(0, value.length() - 1);
        }
        if (value.isEmpty()) {
            return "";
        }
        String[] parts = value.split("/");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            String clean = cleanFileName(part);
            if (out.length() > 0) {
                out.append('/');
            }
            out.append(clean);
        }
        return out.toString();
    }

    public static String parentPath(String path) {
        int index = path.lastIndexOf('/');
        return index < 0 ? "" : path.substring(0, index);
    }

    public static String baseName(String path) {
        int index = path.lastIndexOf('/');
        return index < 0 ? path : path.substring(index + 1);
    }
}

