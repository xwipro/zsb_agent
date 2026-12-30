package org.aiagent.zsb.agent_backend.user;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/**
 * 昵称与头像：都写进 `app_user`，换设备登录照样带出来。
 *
 * <p>头像文件落在 `app.upload-dir`（默认后端工作目录下的 `upload/`），
 * 由 WebConfig 映射成 `/upload/**` 静态资源；数据库只存相对路径。
 * 头像不做一张表，一个人一份，跟着账号走，换头像就直接覆盖旧文件。
 */
@Service
public class ProfileService {

    private static final Logger log = LoggerFactory.getLogger(ProfileService.class);

    /** 只收这几种，前端也已经裁成 128×128 JPEG 再传 */
    private static final Set<String> ALLOWED = Set.of("image/jpeg", "image/png", "image/webp");
    private static final long MAX_BYTES = 2L * 1024 * 1024;
    private static final String URL_PREFIX = "/upload/";

    private final UserAccountRepository users;
    private final Path uploadDir;

    public ProfileService(UserAccountRepository users,
                          @Value("${app.upload-dir:./upload}") String uploadDir) {
        this.users = users;
        this.uploadDir = Paths.get(uploadDir).toAbsolutePath().normalize();
    }

    /** 昵称：1-16 个字，去掉首尾空白后存库；返回存库后的值 */
    @Transactional
    public String updateDisplayName(long userId, String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty() || name.length() > 16) {
            throw new IllegalArgumentException("昵称要 1-16 个字");
        }
        UserAccount user = users.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("账号不存在"));
        user.setDisplayName(name);
        users.save(user);
        return name;
    }

    /**
     * 头像：校验类型与大小 → 落盘 → 更新 app_user.avatar → 删掉这个账号的旧文件。
     * 返回可以直接给 {@code <img src>} 用的相对地址。
     */
    @Transactional
    public String updateAvatar(long userId, MultipartFile file) throws IOException {
        if (file == null || file.isEmpty()) throw new IllegalArgumentException("请选择一张图片");
        String type = file.getContentType() == null ? "" : file.getContentType().toLowerCase(Locale.ROOT);
        if (!ALLOWED.contains(type)) throw new IllegalArgumentException("头像只支持 JPG / PNG / WebP");
        if (file.getSize() > MAX_BYTES) throw new IllegalArgumentException("头像不能超过 2MB");

        String ext = switch (type) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            default -> ".jpg";
        };

        UserAccount user = users.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("账号不存在"));
        String old = user.getAvatar();

        Files.createDirectories(uploadDir);
        String name = "u" + userId + "-" + System.currentTimeMillis() + ext;
        Path target = uploadDir.resolve(name).normalize();
        if (!target.startsWith(uploadDir)) throw new IllegalArgumentException("文件名不合法");
        try (InputStream in = file.getInputStream()) {
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }

        user.setAvatar(URL_PREFIX + name);
        users.save(user);
        deleteOld(old);
        log.info("账号 {} 换头像：{}", userId, URL_PREFIX + name);
        return user.getAvatar();
    }

    /** 只删 upload 目录里的旧头像，别的一律不碰 */
    private void deleteOld(String url) {
        if (url == null || !url.startsWith(URL_PREFIX)) return;
        try {
            Path old = uploadDir.resolve(url.substring(URL_PREFIX.length())).normalize();
            if (old.startsWith(uploadDir)) Files.deleteIfExists(old);
        } catch (IOException e) {
            log.warn("旧头像删除失败：{}", e.getMessage());
        }
    }
}
