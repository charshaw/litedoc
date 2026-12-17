package com.litedoc.security;

public class AuthUser {
    private String id;
    private String loginName;
    private String name;
    private String email;
    private String phone;
    private String avatarColor;
    private String systemRole;

    public AuthUser() {
    }

    public AuthUser(String id, String loginName, String name, String email, String phone,
                    String avatarColor, String systemRole) {
        this.id = id;
        this.loginName = loginName;
        this.name = name;
        this.email = email;
        this.phone = phone;
        this.avatarColor = avatarColor;
        this.systemRole = systemRole;
    }

    public boolean isAdmin() {
        return "ADMIN".equals(systemRole);
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getLoginName() {
        return loginName;
    }

    public void setLoginName(String loginName) {
        this.loginName = loginName;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public String getPhone() {
        return phone;
    }

    public void setPhone(String phone) {
        this.phone = phone;
    }

    public String getAvatarColor() {
        return avatarColor;
    }

    public void setAvatarColor(String avatarColor) {
        this.avatarColor = avatarColor;
    }

    public String getSystemRole() {
        return systemRole;
    }

    public void setSystemRole(String systemRole) {
        this.systemRole = systemRole;
    }
}

