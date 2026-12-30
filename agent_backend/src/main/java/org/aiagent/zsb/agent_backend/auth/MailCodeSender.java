package org.aiagent.zsb.agent_backend.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.stereotype.Component;

/**
 * 忘记密码验证码的投递。
 *
 * <p>配了 SMTP（app.mail.host）就真发邮件；没配就只写日志，验证码由接口回显给测试页面。
 * 两条路的验证码、有效期、限流完全一致，换配置不影响逻辑。
 */
@Component
public class MailCodeSender {

    private static final Logger log = LoggerFactory.getLogger(MailCodeSender.class);

    private final JavaMailSenderImpl sender;
    private final String from;
    private final boolean enabled;

    public MailCodeSender(
            @Value("${app.mail.host:}") String host,
            @Value("${app.mail.port:465}") int port,
            @Value("${app.mail.username:}") String username,
            @Value("${app.mail.password:}") String password,
            @Value("${app.mail.from:}") String from,
            @Value("${app.mail.ssl:true}") boolean ssl) {
        String cleanHost = host == null ? "" : host.trim();
        this.enabled = !cleanHost.isBlank();
        this.from = (from == null || from.isBlank()) ? username : from.trim();
        if (!this.enabled) {
            this.sender = null;
            return;
        }
        JavaMailSenderImpl impl = new JavaMailSenderImpl();
        impl.setHost(cleanHost);
        impl.setPort(port);
        impl.setUsername(username);
        impl.setPassword(password);
        impl.setDefaultEncoding("UTF-8");
        impl.getJavaMailProperties().put("mail.smtp.auth", String.valueOf(username != null && !username.isBlank()));
        impl.getJavaMailProperties().put("mail.smtp.ssl.enable", String.valueOf(ssl));
        impl.getJavaMailProperties().put("mail.smtp.connectiontimeout", "8000");
        impl.getJavaMailProperties().put("mail.smtp.timeout", "8000");
        this.sender = impl;
        log.info("忘记密码邮件已启用：{}:{}", cleanHost, port);
    }

    public boolean enabled() {
        return enabled;
    }

    /** 发不出去只记日志，不把内部异常抛给调用方 */
    public boolean sendCode(String to, String code, long ttlSeconds) {
        if (!enabled || sender == null) {
            log.info("未配置 SMTP，验证码只写日志：{} → {}", to, code);
            return false;
        }
        try {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(to);
            message.setSubject("升本智选 · 重置密码验证码");
            message.setText("你的重置密码验证码是 " + code + "，"
                    + Math.max(1, ttlSeconds / 60) + " 分钟内有效（" + ttlSeconds + " 秒）。\n"
                    + "如果不是你本人操作，忽略这封邮件即可，密码不会被改动。");
            sender.send(message);
            log.info("重置密码验证码已发送到 {}", mask(to));
            return true;
        } catch (Exception e) {
            log.warn("验证码邮件发送失败（{}）：{}", mask(to), e.getMessage());
            return false;
        }
    }

    private String mask(String email) {
        if (email == null) return "";
        int at = email.indexOf('@');
        if (at <= 2) return "***" + (at > 0 ? email.substring(at) : "");
        return email.substring(0, 2) + "***" + email.substring(at);
    }
}
