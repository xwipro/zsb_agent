package org.aiagent.zsb.agent_backend.config;

import org.aiagent.zsb.agent_backend.auth.ClientHashPasswordEncoder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.nio.file.Path;
import java.nio.file.Paths;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final String[] origins;
    private final String uploadDir;

    public WebConfig(@Value("${app.cors.allowed-origins:*}") String origins,
                     @Value("${app.upload-dir:./upload}") String uploadDir) {
        this.origins = origins.split("\\s*,\\s*");
        this.uploadDir = uploadDir;
    }

    /**
     * 前端先 SHA-256 一次（含用户名当盐），后端再 Argon2id 加盐存库；
     * 明文既不进网络请求体，也不进数据库。
     */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new ClientHashPasswordEncoder();
    }

    /**
     * 前后端同源时（nginx 反代 /api）这里用不上；后端 jar 独立端口、前端页面另起时，
     * 前端就是跨域直连，白名单必须写全，否则浏览器预检直接被拦成 403。
     * /upload/** 也要放行：导出 PDF 是前端 fetch 成 blob 再落盘，不是 <a download>。
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        on(registry.addMapping("/api/**"));
        on(registry.addMapping("/upload/**"));
    }

    private void on(org.springframework.web.servlet.config.annotation.CorsRegistration reg) {
        reg.allowedOriginPatterns(origins)
                .allowedMethods("GET", "POST", "PUT", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION,
                        org.springframework.http.HttpHeaders.CONTENT_LENGTH)
                .maxAge(3600);
    }

    /** 头像这类上传文件：库里只存相对路径，文件直接从磁盘对外供给 */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        Path dir = Paths.get(uploadDir).toAbsolutePath().normalize();
        registry.addResourceHandler("/upload/**")
                .addResourceLocations(dir.toUri().toString());
    }
}
