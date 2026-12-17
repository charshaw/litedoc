package com.litedoc.config;

import com.litedoc.security.AuthUser;
import com.litedoc.service.GitRepositoryService;
import com.litedoc.service.ProjectService;
import com.litedoc.service.TokenService;
import com.litedoc.web.WebUtils;
import org.eclipse.jgit.http.server.GitServlet;
import org.eclipse.jgit.lib.Repository;
import org.eclipse.jgit.storage.file.FileRepositoryBuilder;
import org.eclipse.jgit.transport.UploadPack;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

@Configuration
public class GitHttpConfig {

    @Bean
    public ServletRegistrationBean<GitServlet> gitServletRegistration(GitRepositoryService git,
                                                                      ProjectService projects) {
        GitServlet servlet = new GitServlet();
        servlet.setRepositoryResolver((request, name) -> {
            String repoKey = name.endsWith(".git") ? name.substring(0, name.length() - 4) : name;
            if (projects.findByRepoKey(repoKey) == null) {
                throw new org.eclipse.jgit.errors.RepositoryNotFoundException(name);
            }
            Repository repository;
            try {
                repository = new FileRepositoryBuilder()
                        .setGitDir(git.repoDir(repoKey).toFile()).setBare().build();
            } catch (java.io.IOException ex) {
                throw new org.eclipse.jgit.errors.RepositoryNotFoundException(name, ex);
            }
            if (!repository.getObjectDatabase().exists()) {
                repository.close();
                throw new org.eclipse.jgit.errors.RepositoryNotFoundException(name);
            }
            return repository;
        });
        servlet.setUploadPackFactory((request, repository) -> {
            UploadPack uploadPack = new UploadPack(repository);
            uploadPack.setTimeout(60);
            return uploadPack;
        });
        ServletRegistrationBean<GitServlet> registration = new ServletRegistrationBean<GitServlet>(
                servlet, "/sd/git/*");
        registration.setName("litedocGitServlet");
        registration.setLoadOnStartup(1);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<GitAccessFilter> gitAccessFilter(TokenService tokens, ProjectService projects) {
        FilterRegistrationBean<GitAccessFilter> registration = new FilterRegistrationBean<GitAccessFilter>();
        registration.setFilter(new GitAccessFilter(tokens, projects));
        registration.addUrlPatterns("/sd/git/*");
        registration.setName("litedocGitAccessFilter");
        registration.setOrder(-100);
        return registration;
    }

    public static class GitAccessFilter implements Filter {
        private final TokenService tokens;
        private final ProjectService projects;

        public GitAccessFilter(TokenService tokens, ProjectService projects) {
            this.tokens = tokens;
            this.projects = projects;
        }

        @Override
        public void doFilter(ServletRequest servletRequest, ServletResponse servletResponse, FilterChain chain)
                throws IOException, ServletException {
            HttpServletRequest request = (HttpServletRequest) servletRequest;
            HttpServletResponse response = (HttpServletResponse) servletResponse;
            String uri = request.getRequestURI();
            String service = request.getParameter("service");
            if (uri.endsWith("/git-receive-pack") || "git-receive-pack".equals(service)) {
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "LiteDoc Git service is read-only");
                return;
            }
            String authorization = request.getHeader("Authorization");
            if (authorization == null || !authorization.regionMatches(true, 0, "Basic ", 0, 6)) {
                challenge(response);
                return;
            }
            String credentials;
            try {
                credentials = new String(Base64.getDecoder().decode(authorization.substring(6).trim()),
                        StandardCharsets.UTF_8);
            } catch (Exception ex) {
                challenge(response);
                return;
            }
            int colon = credentials.indexOf(':');
            if (colon <= 0) {
                challenge(response);
                return;
            }
            String loginName = credentials.substring(0, colon);
            String token = credentials.substring(colon + 1);
            AuthUser user = tokens.authenticatePat(loginName, token, WebUtils.ip(request));
            if (user == null) {
                challenge(response);
                return;
            }
            String repoKey = extractRepoKey(uri);
            if (repoKey == null || !projects.canAccessRepo(repoKey, user)) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setContentType("text/plain;charset=UTF-8");
                response.getWriter().write("You are not a member of this project.\n");
                return;
            }
            chain.doFilter(request, response);
        }

        private void challenge(HttpServletResponse response) throws IOException {
            response.setHeader("WWW-Authenticate", "Basic realm=\"LiteDoc Git\"");
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("text/plain;charset=UTF-8");
            response.getWriter().write("Use your LiteDoc login name and personal access token.\n");
        }

        private String extractRepoKey(String uri) {
            String marker = "/sd/git/";
            int start = uri.indexOf(marker);
            if (start < 0) return null;
            String rest = uri.substring(start + marker.length());
            int slash = rest.indexOf('/');
            String name = slash >= 0 ? rest.substring(0, slash) : rest;
            return name.endsWith(".git") ? name.substring(0, name.length() - 4) : name;
        }
    }
}
