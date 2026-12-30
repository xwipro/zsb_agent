package org.aiagent.zsb.agent_backend.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.aiagent.zsb.agent_backend.auth.JwtAuthFilter;
import org.aiagent.zsb.agent_backend.settings.UserSettingsStore;
import org.aiagent.zsb.agent_backend.user.UserAccount;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

/**
 * 账号设置接口：一个账号一份，存在 app_user_settings。
 * 库里没有时返回 {@code {"settings": null}}，由前端决定是否写入默认值。
 */
@RestController
@RequestMapping("/api/settings")
public class SettingsController {

    private final UserSettingsStore store;

    public SettingsController(UserSettingsStore store) {
        this.store = store;
    }

    /** initialized=false 表示这个账号还没存过设置，前端据此写一次默认值 */
    public record SettingsResponse(boolean initialized, JsonNode settings) {}

    @GetMapping
    public SettingsResponse get(HttpServletRequest request) {
        JsonNode saved = store.load(current(request).getId());
        return new SettingsResponse(saved != null, saved);
    }

    @PutMapping
    public Map<String, Object> save(HttpServletRequest request, @RequestBody JsonNode body) {
        if (body == null || !body.isObject() || body.size() > 40) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "设置内容不合法");
        }
        store.save(current(request).getId(), body);
        return Map.of("ok", true);
    }

    @DeleteMapping
    public Map<String, Object> delete(HttpServletRequest request) {
        store.delete(current(request).getId());
        return Map.of("ok", true);
    }

    private UserAccount current(HttpServletRequest request) {
        Object user = request.getAttribute(JwtAuthFilter.ATTR_USER);
        if (user instanceof UserAccount account) return account;
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
    }
}
