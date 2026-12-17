package com.litedoc.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;

@Controller
public class SpaController {
    @GetMapping("/")
    public String root() {
        return "redirect:/sd/";
    }

    @GetMapping({
            "/sd", "/sd/", "/sd/login", "/sd/dashboard", "/sd/projects", "/sd/shares", "/sd/trash",
            "/sd/admin/users", "/sd/admin/roles", "/sd/admin/audits", "/sd/settings/tokens"
    })
    public String spaRoot() {
        return "forward:/index.html";
    }

    @GetMapping({
            "/sd/projects/{id}/library", "/sd/projects/{id}/repo", "/sd/projects/{id}/members",
            "/sd/projects/{id}/commits", "/sd/projects/{id}/commits/{sha}",
            "/sd/s/{token}"
    })
    public String spaNested(@PathVariable(required = false) String id,
                            @PathVariable(required = false) String sha,
                            @PathVariable(required = false) String token) {
        return "forward:/index.html";
    }
}
