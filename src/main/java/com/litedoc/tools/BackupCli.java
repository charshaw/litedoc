package com.litedoc.tools;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

public final class BackupCli {
    private BackupCli() {
    }

    public static int run(String[] args) {
        Path tempDir = null;
        try {
            Path storage = Paths.get(setting("STORAGE_ROOT", "./data")).toAbsolutePath().normalize();
            Path sqlite = Paths.get(setting("SQLITE_PATH", storage.resolve("litedoc.db").toString()))
                    .toAbsolutePath().normalize();
            String defaultBackupDir = storage.resolve("backups").toString();
            Path backupDir = Paths.get(args.length > 1 && !args[1].trim().isEmpty()
                    ? args[1].trim() : setting("BACKUP_DIR", defaultBackupDir)).toAbsolutePath().normalize();
            if (!Files.isRegularFile(sqlite)) {
                throw new IllegalStateException("数据库文件不存在: " + sqlite);
            }
            Files.createDirectories(backupDir);
            tempDir = Files.createTempDirectory("litedoc-backup-");
            Path snapshot = tempDir.resolve("litedoc.db");
            createSqliteSnapshot(sqlite, snapshot);
            Path archive = uniqueArchivePath(backupDir);
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(archive))) {
                addFile(zip, snapshot, "litedoc.db");
                addDirectory(zip, storage.resolve("git-repos"), "git-repos");
                addDirectory(zip, storage.resolve("files"), "files");
            }
            System.out.println(archive);
            return 0;
        } catch (Exception ex) {
            System.err.println("[LiteDoc] 备份失败: " + ex.getMessage());
            return 1;
        } finally {
            if (tempDir != null) {
                deleteQuietly(tempDir);
            }
        }
    }

    private static void createSqliteSnapshot(Path source, Path target) throws Exception {
        Class.forName("org.sqlite.JDBC");
        String url = "jdbc:sqlite:" + source.toString();
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout=15000");
            String escaped = target.toString().replace("'", "''");
            statement.execute("VACUUM INTO '" + escaped + "'");
        }
    }

    private static Path uniqueArchivePath(Path backupDir) {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss").format(new Date());
        Path candidate = backupDir.resolve("litedoc-backup-" + stamp + ".zip");
        int index = 1;
        while (Files.exists(candidate)) {
            candidate = backupDir.resolve("litedoc-backup-" + stamp + "-" + index++ + ".zip");
        }
        return candidate;
    }

    private static void addDirectory(ZipOutputStream zip, Path directory, String entryRoot) throws IOException {
        if (!Files.isDirectory(directory)) {
            return;
        }
        List<Path> files;
        try (Stream<Path> stream = Files.walk(directory)) {
            files = stream.filter(Files::isRegularFile).collect(Collectors.toList());
        }
        Collections.sort(files);
        for (Path file : files) {
            String relative = directory.relativize(file).toString().replace('\\', '/');
            addFile(zip, file, entryRoot + "/" + relative);
        }
    }

    private static void addFile(ZipOutputStream zip, Path file, String entryName) throws IOException {
        zip.putNextEntry(new ZipEntry(entryName));
        Files.copy(file, zip);
        zip.closeEntry();
    }

    private static void deleteQuietly(Path directory) {
        try (Stream<Path> stream = Files.walk(directory)) {
            Path[] paths = stream.sorted(Collections.reverseOrder()).toArray(Path[]::new);
            for (Path path : paths) {
                Path target = path;
                if (Files.isSymbolicLink(target)) {
                    Files.deleteIfExists(target);
                } else {
                    Files.deleteIfExists(target);
                }
            }
        } catch (IOException ignored) {
        }
    }

    private static String setting(String name, String fallback) {
        String value = System.getProperty(name);
        if (value == null || value.trim().isEmpty()) value = System.getenv(name);
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }
}

