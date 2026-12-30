package org.aiagent.zsb.agent_backend.aiservice;

import dev.langchain4j.model.chat.ChatModel;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * 会话标题生成：把用户第一句话压成一句短语标题，侧栏与顶栏用它替换默认的「新的院校分析」。
 *
 * <p>模型慢或不可用时退回规则标题（截取问题主体），不让标题功能拖住对话。
 */
@Service
public class TitleService {

    private static final Logger log = LoggerFactory.getLogger(TitleService.class);

    private static final String PROMPT = """
            你是会话标题生成器。把用户这句话概括成 6 到 10 个字的中文名词短语，说明这次谈的是什么专升本问题。
            规则：不要照抄用户的句子，不要疑问句，不要引号、句号、「标题：」前缀或任何解释。
            示例：
            用户：西南科技大学在哪里 → 西南科技大学位置
            用户：我是软件技术专业的可以报考这个学校吗 → 软件技术专业可报院校
            用户：专升本什么时候报名和考试 → 报名与考试时间
            用户：毕业证和普通本科一样吗 → 毕业证性质
            看不出主题就输出「专升本咨询」。
            用户：%s
            """;

    private final ChatModel chatModel;

    public TitleService(@org.springframework.beans.factory.annotation.Qualifier("openAiChatModel") ChatModel chatModel) {
        this.chatModel = chatModel;
    }

    /** province 只用于兜底标题，可以为 null */
    public String summarise(String message, String province) {
        String fallback = fallback(message, province);
        try {
            String raw = CompletableFuture
                    .supplyAsync(() -> chatModel.chat(PROMPT.formatted(message)))
                    .orTimeout(15, TimeUnit.SECONDS)
                    .join();
            String clean = clean(raw);
            return clean.isBlank() ? fallback : clean;
        } catch (Exception e) {
            log.warn("标题生成失败，用规则标题：{}", e.getMessage());
            return fallback;
        }
    }

    /** 去掉模型可能加的前缀、引号、标点与多余换行，并限长 */
    private String clean(String raw) {
        if (raw == null) return "";
        String t = raw.strip().replaceAll("^[\"'「『《]+|[\"'」』》]+$", "");
        t = t.replaceAll("^(标题|会话标题)[:：\\s]*", "");
        t = t.split("\n")[0].replaceAll("[。！!？?，,、；;：:\\s]+$", "").strip();
        if (t.length() > 18) t = t.substring(0, 18);
        return t;
    }

    private String fallback(String message, String province) {
        String m = message.replaceAll("\\s+", "");
        m = m.replaceAll("^(请问|问一下|我想知道|想问一下|想问|帮忙看一下|帮我看看|我想问)", "");
        m = m.replaceAll("[？?！!。，,、；;：:~～]+", "");
        m = m.replaceAll("(在哪里|在哪儿|在哪|怎么样|如何|是多少|有多少)$", "");
        m = m.replaceAll("(吗|呢|啊|吧|呀|么|的)$", "");
        if (m.length() > 12) m = m.substring(0, 12);
        if (!m.isBlank()) return m;
        String loc = province == null ? "" : province.replace("省", "");
        return loc.isBlank() ? "专升本咨询" : loc + "专升本咨询";
    }
}
