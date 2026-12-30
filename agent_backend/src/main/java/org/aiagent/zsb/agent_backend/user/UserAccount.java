package org.aiagent.zsb.agent_backend.user;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.Setter;

/** 登录账号。一份密码只存 Argon2 哈希，明文不入库。 */
@Getter
@Setter
@Entity
@Table(name = "app_user")
public class UserAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String username;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(name = "display_name", length = 64)
    private String displayName;

    /** 头像地址，形如 /upload/u1-1798550000000.jpg；没设就是 null */
    @Column(length = 255)
    private String avatar;

    @Column(length = 128)
    private String email;

    @Column(nullable = false, length = 16)
    private String role = "USER";

    @Column(nullable = false, length = 16)
    private String status = "ACTIVE";

    /** 改密后自增，旧 token 立即失效 */
    @Column(name = "token_version", nullable = false)
    private int tokenVersion = 0;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();
}
