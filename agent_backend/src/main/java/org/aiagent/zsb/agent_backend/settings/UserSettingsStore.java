package org.aiagent.zsb.agent_backend.settings;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 账号设置一个账号一行：`app_user_settings(user_id, payload jsonb)`。
 *
 * <p>设置项本来就是一个整体（主题、提示音、快捷键、侧栏、昵称、头像），
 * 一个人就一行、一次读写，不会因为用户变多把行数按「键数」翻倍。
 * 接口形状没变：GET 回一个对象，PUT 整体覆盖。
 */
@Component
public class UserSettingsStore {

    private static final Logger log = LoggerFactory.getLogger(UserSettingsStore.class);

    private final JdbcTemplate jdbc;
    private final JsonMapper mapper = JsonMapper.builder().build();

    public UserSettingsStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void init() {
        try {
            jdbc.execute("""
                    create table if not exists app_user_settings (
                      user_id bigint primary key,
                      payload jsonb not null default '{}'::jsonb,
                      updated_at timestamptz not null default now()
                    )
                    """);
        } catch (Exception e) {
            log.warn("账号设置表创建失败：{}", e.getMessage());
        }
    }

    /** 这个账号还没有设置行就返回 null，前端据此决定要不要写一次默认值 */
    public JsonNode load(long userId) {
        var rows = jdbc.query("select payload::text from app_user_settings where user_id = ?",
                (rs, i) -> rs.getString(1), userId);
        if (rows.isEmpty()) return null;
        try {
            JsonNode node = mapper.readTree(rows.get(0));
            return node != null && node.isObject() ? node : null;
        } catch (Exception e) {
            log.warn("账号 {} 的设置解析失败：{}", userId, e.getMessage());
            return null;
        }
    }

    /** 整体覆盖：一行 upsert，多余键自然消失。昵称/头像归 app_user，这里不重复存 */
    public void save(long userId, JsonNode payload) {
        String json = "{}";
        if (payload != null && payload.isObject()) {
            ObjectNode out = mapper.createObjectNode();
            for (var field : payload.properties()) {
                String key = field.getKey();
                // 昵称与头像以 app_user 为准，设置里不再留副本
                if ("profileName".equals(key) || "avatar".equals(key)) continue;
                out.set(key, field.getValue());
            }
            json = out.toString();
        }
        jdbc.update("""
                insert into app_user_settings (user_id, payload, updated_at)
                values (?, ?::jsonb, now())
                on conflict (user_id) do update
                   set payload = excluded.payload,
                       updated_at = now()
                """, userId, json);
    }

    public boolean delete(long userId) {
        return jdbc.update("delete from app_user_settings where user_id = ?", userId) > 0;
    }
}
