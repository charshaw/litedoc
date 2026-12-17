package com.litedoc;

import com.litedoc.config.AppProperties;
import com.litedoc.tools.BackupCli;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableConfigurationProperties(AppProperties.class)
public class LiteDocApplication {
    public static final String BUILD_ID = "2026-12-16.7";

    public static void main(String[] args) throws Exception {
        if (args.length > 0 && "--backup".equals(args[0])) {
            int exitCode = BackupCli.run(args);
            if (exitCode != 0) {
                System.exit(exitCode);
            }
            return;
        }
        prepareRuntimeDirectories();
        System.out.println("[LiteDoc] BUILD_ID=" + BUILD_ID + " PID=" +
                java.lang.management.ManagementFactory.getRuntimeMXBean().getName());
        SpringApplication.run(LiteDocApplication.class, args);
    }

    private static void prepareRuntimeDirectories() throws Exception {
        String sqlitePath = setting("SQLITE_PATH", "./data/litedoc.db");
        String storageRoot = setting("STORAGE_ROOT", "./data");
        String logFile = setting("LOG_FILE", "./logs/litedoc.log");
        Path sqlite = Paths.get(sqlitePath).toAbsolutePath().normalize();
        if (sqlite.getParent() != null) Files.createDirectories(sqlite.getParent());
        Path storage = Paths.get(storageRoot).toAbsolutePath().normalize();
        Files.createDirectories(storage.resolve("git-repos"));
        Files.createDirectories(storage.resolve("backups"));
        Path log = Paths.get(logFile).toAbsolutePath().normalize();
        if (log.getParent() != null) Files.createDirectories(log.getParent());
    }

    private static String setting(String key, String fallback) {
        String value = System.getProperty(key);
        if (value == null || value.trim().isEmpty()) value = System.getenv(key);
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }
}

