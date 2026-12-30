package org.aiagent.zsb.agent_backend.config;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * 启动早期把项目根目录的 .env 读进系统属性，这样模型参数只写在 .env 里就够了。
 * 真实环境变量优先：已有同名系统属性或环境变量时不覆盖。
 */
public final class DotenvLoader {

    private DotenvLoader() {}

    public static void load() {
        Path base = Paths.get("").toAbsolutePath();
        List<Path> candidates = List.of(
                base.resolve(".env"),
                base.getParent() == null ? base.resolve(".env") : base.getParent().resolve(".env"));
        for (Path file : candidates) {
            if (Files.isRegularFile(file)) {
                read(file);
                return;
            }
        }
    }

    private static void read(Path file) {
        try {
            int loaded = 0;
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String text = line.trim();
                if (text.isEmpty() || text.startsWith("#") || !text.contains("=")) continue;
                int split = text.indexOf('=');
                String key = text.substring(0, split).trim();
                String value = text.substring(split + 1).trim();
                if (value.length() > 1 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1);
                }
                if (key.isEmpty()) continue;
                if (System.getProperty(key) != null || System.getenv(key) != null) continue;
                System.setProperty(key, value);
                loaded++;
            }
            System.out.println("[dotenv] 已从 " + file + " 载入 " + loaded + " 项配置");
        } catch (IOException ignored) {
            // 读不到就当没配置，仍然可以用 application.yaml 里的默认值
        }
    }
}
