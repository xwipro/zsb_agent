package org.aiagent.zsb.agent_backend.user;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * 邮箱是忘记密码的唯一入口，必须一账号一份：
 * 忽略大小写建唯一索引，空值不参与。
 */
@Component
public class UserEmailIndex {

    private static final Logger log = LoggerFactory.getLogger(UserEmailIndex.class);

    private final JdbcTemplate jdbc;

    public UserEmailIndex(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void init() {
        try {
            jdbc.execute("""
                    create unique index if not exists uk_app_user_email
                      on app_user (lower(email))
                      where email is not null
                    """);
        } catch (Exception e) {
            log.warn("邮箱唯一索引创建失败：{}", e.getMessage());
        }
    }
}
