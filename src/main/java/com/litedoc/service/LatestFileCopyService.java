package com.litedoc.service;

import com.litedoc.common.ApiException;
import com.litedoc.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

@Service
public class LatestFileCopyService {
    private static final Logger log = LoggerFactory.getLogger(LatestFileCopyService.class);

    private final AppProperties properties;

    public LatestFileCopyService(AppProperties properties) {
        this.properties = properties;
    }

    public Path rootDir() {
        return Paths.get(properties.getStorageRoot()).toAbsolutePath().normalize().resolve("files");
    }

    public Path projectDir(String repoKey) {
        validateRepoKey(repoKey);
        Path root = rootDir();
        Path dir = root.resolve(repoKey).normalize();
        if (!dir.startsWith(root)) {
            throw ApiException.badRequest("非法原始文件目录");
        }
        return dir;
    }

    public void initialize(String repoKey) {
        try {
            Files.createDirectories(projectDir(repoKey));
        } catch (IOException ex) {
            throw new IllegalStateException("初始化原始文件目录失败: " + ex.getMessage(), ex);
        }
    }

    public void apply(String repoKey, Map<String, byte[]> upserts, Set<String> exactDeletes,
                      Set<String> directoryDeletes) {
        Path base = projectDir(repoKey);
        try {
            Files.createDirectories(base);
            for (String dir : directoryDeletes == null ? Collections.<String>emptySet() : directoryDeletes) {
                deleteTreeWithinBase(base, resolveSafe(base, dir));
            }
            for (String file : exactDeletes == null ? Collections.<String>emptySet() : exactDeletes) {
                Path target = resolveSafe(base, file);
                Files.deleteIfExists(target);
                pruneEmptyParents(base, target.getParent());
            }
            for (Map.Entry<String, byte[]> item : (upserts == null
                    ? Collections.<String, byte[]>emptyMap() : upserts).entrySet()) {
                writeAtomically(resolveSafe(base, item.getKey()), item.getValue());
            }
        } catch (IOException ex) {
            throw new IllegalStateException("同步服务器原始文件失败: " + ex.getMessage(), ex);
        }
    }

    public void rebuild(String repoKey, Map<String, byte[]> files) {
        Path base = projectDir(repoKey);
        Path temp = rootDir().resolve("." + repoKey + ".tmp");
        try {
            Files.createDirectories(rootDir());
            deleteTreeWithinBase(rootDir(), temp);
            Files.createDirectories(temp);
            for (Map.Entry<String, byte[]> item : (files == null
                    ? Collections.<String, byte[]>emptyMap() : files).entrySet()) {
                Path target = resolveSafe(temp, item.getKey());
                if (!target.startsWith(temp)) {
                    throw ApiException.badRequest("非法原始文件路径");
                }
                writeAtomically(target, item.getValue());
            }
            deleteTreeWithinBase(rootDir(), base);
            try {
                Files.move(temp, base, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, base, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            throw new IllegalStateException("重建服务器原始文件副本失败: " + ex.getMessage(), ex);
        }
    }

    public void deleteProject(String repoKey) {
        Path base = projectDir(repoKey);
        try {
            deleteTreeWithinBase(rootDir(), base);
            Path temp = rootDir().resolve("." + repoKey + ".tmp");
            deleteTreeWithinBase(rootDir(), temp);
        } catch (IOException ex) {
            log.warn("清理服务器原始文件目录失败: {}", base, ex);
        }
    }

    private Path resolveSafe(Path base, String relative) {
        String value = relative == null ? "" : relative.replace('\\', '/');
        if (value.isEmpty() || value.startsWith("/") || value.contains("..")) {
            throw ApiException.badRequest("非法原始文件路径");
        }
        Path target = base.resolve(value).normalize();
        if (!target.startsWith(base) || target.equals(base)) {
            throw ApiException.badRequest("原始文件路径越界");
        }
        return target;
    }

    private void writeAtomically(Path target, byte[] bytes) throws IOException {
        Files.createDirectories(target.getParent());
        Path temp = Files.createTempFile(target.getParent(), ".litedoc-", ".tmp");
        try {
            Files.write(temp, bytes);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private void pruneEmptyParents(Path base, Path current) throws IOException {
        Path cursor = current;
        while (cursor != null && !cursor.equals(base) && cursor.startsWith(base)) {
            try (Stream<Path> entries = Files.list(cursor)) {
                if (entries.findAny().isPresent()) {
                    return;
                }
            }
            Files.deleteIfExists(cursor);
            cursor = cursor.getParent();
        }
    }

    private void deleteTreeWithinBase(Path allowedBase, Path target) throws IOException {
        Path base = allowedBase.toAbsolutePath().normalize();
        Path safeTarget = target.toAbsolutePath().normalize();
        if (!safeTarget.startsWith(base) || safeTarget.equals(base)) {
            throw ApiException.badRequest("拒绝删除越界目录");
        }
        if (!Files.exists(safeTarget)) {
            return;
        }
        try (Stream<Path> stream = Files.walk(safeTarget)) {
            Path[] paths = stream.sorted(Collections.reverseOrder()).toArray(Path[]::new);
            for (Path path : paths) {
                java.io.File file = path.toFile();
                if (!file.canWrite()) {
                    file.setWritable(true);
                }
                Files.deleteIfExists(path);
            }
        }
    }

    private void validateRepoKey(String repoKey) {
        if (repoKey == null || !repoKey.matches("[a-f0-9]{32}")) {
            throw ApiException.badRequest("非法仓库标识");
        }
    }
}
