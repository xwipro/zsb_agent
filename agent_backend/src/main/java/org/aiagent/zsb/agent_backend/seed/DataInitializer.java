package org.aiagent.zsb.agent_backend.seed;

import java.time.Instant;
import org.aiagent.zsb.agent_backend.auth.ClientHashPasswordEncoder;
import org.aiagent.zsb.agent_backend.auth.PasswordHasher;
import org.aiagent.zsb.agent_backend.school.Province;
import org.aiagent.zsb.agent_backend.school.ProvinceRepository;
import org.aiagent.zsb.agent_backend.user.UserAccount;
import org.aiagent.zsb.agent_backend.user.UserAccountRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 只维护两样东西：一个可登录的管理员账号、一个省份。
 * 院校 / 专业 / 录取分属于业务数据，由迁移脚本与管理员接口写入，启动时不再灌。
 */
@Component
public class DataInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DataInitializer.class);

    private final ProvinceRepository provinces;
    private final UserAccountRepository users;
    private final PasswordEncoder passwordEncoder;
    private final PasswordHasher passwordHasher;
    private final String seedUsername;
    private final String seedPassword;
    private final String seedDisplayName;

    public DataInitializer(
            ProvinceRepository provinces,
            UserAccountRepository users,
            PasswordEncoder passwordEncoder,
            PasswordHasher passwordHasher,
            @Value("${app.auth.seed-username:admin}") String seedUsername,
            @Value("${app.auth.seed-password:}") String seedPassword,
            @Value("${app.auth.seed-display-name:管理员}") String seedDisplayName) {
        this.provinces = provinces;
        this.users = users;
        this.passwordEncoder = passwordEncoder;
        this.passwordHasher = passwordHasher;
        this.seedUsername = seedUsername;
        this.seedPassword = seedPassword;
        this.seedDisplayName = seedDisplayName;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        seedAccount();
        migrateLegacyHashes();
        seedSichuan();
    }

    private void seedAccount() {
        UserAccount exist = users.findByUsername(seedUsername).orElse(null);
        if (exist != null) {
            if (exist.getRole() == null || exist.getRole().isBlank() || "USER".equals(exist.getRole())) {
                exist.setRole("ADMIN");
                users.save(exist);
                log.info("已将初始账号 {} 设为管理员", seedUsername);
            }
            return;
        }
        UserAccount user = new UserAccount();
        user.setUsername(seedUsername);
        user.setPasswordHash(passwordEncoder.encode(passwordHasher.clientHash(seedUsername, seedPassword)));
        user.setDisplayName(seedDisplayName);
        user.setRole("ADMIN");
        user.setCreatedAt(Instant.now());
        user.setUpdatedAt(Instant.now());
        users.save(user);
        log.info("已创建管理员账号 {}（密码见配置 app.auth.seed-password）", seedUsername);
    }

    /**
     * 把老格式（直接对明文做 Argon2）的密码哈希升级成「前端散列 + Argon2」。
     *
     * <p>老哈希无法反推明文，只能用已知的种子密码验证：验证通过就重建；
     * 用户自己改过的密码验证不过，会在日志里点出来，让他走找回密码重设一次。
     */
    private void migrateLegacyHashes() {
        Argon2PasswordEncoder argon2 = Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
        for (UserAccount user : users.findAll()) {
            String stored = user.getPasswordHash();
            if (stored == null || stored.startsWith(ClientHashPasswordEncoder.PREFIX)) continue;

            if (argon2.matches(seedPassword, stored)) {
                user.setPasswordHash(passwordEncoder.encode(passwordHasher.clientHash(user.getUsername(), seedPassword)));
                user.setUpdatedAt(Instant.now());
                users.save(user);
                log.info("账号 {} 的密码哈希已升级为 sha256 + argon2 方案", user.getUsername());
            } else {
                log.warn("账号 {} 的密码哈希是旧格式且非默认密码，登录会失败，需要用找回密码重设一次", user.getUsername());
            }
        }
    }

    private void seedSichuan() {
        if (provinces.findByName("四川省").isPresent()) return;
        Province sc = new Province();
        sc.setName("四川省");
        sc.setShortName("四川");
        sc.setSortOrder(1);
        provinces.save(sc);
        log.info("已创建省份 四川省");
    }
}
