package com.litedoc.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.litedoc.common.ApiResponse;
import com.litedoc.security.JwtAuthFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

import javax.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthFilter jwtAuthFilter,
                                                   ObjectMapper objectMapper) throws Exception {
        http.csrf().disable()
                .cors().disable()
                .sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS).and()
                .headers().frameOptions().sameOrigin().and()
                .authorizeRequests()
                .antMatchers("/", "/favicon.svg", "/sd/", "/sd/index.html", "/sd/assets/**",
                        "/sd/login", "/sd/s/**", "/sd/git/**",
                        "/sd/api/auth/login", "/sd/api/public/**").permitAll()
                .antMatchers("/sd/api/admin/**").hasRole("ADMIN")
                .antMatchers("/sd/api/tokens", "/sd/api/tokens/**").hasRole("ADMIN")
                .antMatchers("/sd/api/**").authenticated()
                .anyRequest().permitAll().and()
                .exceptionHandling()
                .authenticationEntryPoint((request, response, ex) -> writeError(response, objectMapper,
                        HttpServletResponse.SC_UNAUTHORIZED, "登录已失效，请重新登录"))
                .accessDeniedHandler((request, response, ex) -> writeError(response, objectMapper,
                        HttpServletResponse.SC_FORBIDDEN, "当前账号无权访问该资源"))
                .and()
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }

    private void writeError(HttpServletResponse response, ObjectMapper mapper, int status, String message)
            throws java.io.IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(mapper.writeValueAsString(ApiResponse.error(message)));
    }
}

