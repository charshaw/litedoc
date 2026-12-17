package com.litedoc.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public class AppProperties {
    private String storageRoot = "./data";
    private String jwtSecret = "LiteDoc-Change-This-Production-Secret-2026-At-Least-32-Bytes";
    private int jwtExpiryDays = 7;
    private boolean cookieSecure = false;
    private boolean seedDemo = false;
    private String publicBaseUrl = "";
    private long uploadMaxBytes = 52428800L;
    private int extractedTextLimit = 300000;

    public String getStorageRoot() {
        return storageRoot;
    }

    public void setStorageRoot(String storageRoot) {
        this.storageRoot = storageRoot;
    }

    public String getJwtSecret() {
        return jwtSecret;
    }

    public void setJwtSecret(String jwtSecret) {
        this.jwtSecret = jwtSecret;
    }

    public int getJwtExpiryDays() {
        return jwtExpiryDays;
    }

    public void setJwtExpiryDays(int jwtExpiryDays) {
        this.jwtExpiryDays = jwtExpiryDays;
    }

    public boolean isCookieSecure() {
        return cookieSecure;
    }

    public void setCookieSecure(boolean cookieSecure) {
        this.cookieSecure = cookieSecure;
    }

    public boolean isSeedDemo() {
        return seedDemo;
    }

    public void setSeedDemo(boolean seedDemo) {
        this.seedDemo = seedDemo;
    }

    public String getPublicBaseUrl() {
        return publicBaseUrl;
    }

    public void setPublicBaseUrl(String publicBaseUrl) {
        this.publicBaseUrl = publicBaseUrl;
    }

    public long getUploadMaxBytes() {
        return uploadMaxBytes;
    }

    public void setUploadMaxBytes(long uploadMaxBytes) {
        this.uploadMaxBytes = uploadMaxBytes;
    }

    public int getExtractedTextLimit() {
        return extractedTextLimit;
    }

    public void setExtractedTextLimit(int extractedTextLimit) {
        this.extractedTextLimit = extractedTextLimit;
    }
}

