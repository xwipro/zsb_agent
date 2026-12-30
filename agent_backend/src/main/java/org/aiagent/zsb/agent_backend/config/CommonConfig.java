package org.aiagent.zsb.agent_backend.config;

import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.ChatMemoryProvider;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import dev.langchain4j.model.chat.ChatModel;
import dev.langchain4j.model.openai.OpenAiChatModel;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class CommonConfig {

    /** 同一个会话 id 复用同一份记忆，否则每轮都会丢上下文 */
    private final Map<Object, ChatMemory> memories = new ConcurrentHashMap<>();

    @Bean
    public ChatMemory chatMemory() {
        return MessageWindowChatMemory.builder()
                .maxMessages(20)
                .build();
    }

    @Bean
    public ChatMemoryProvider chatMemoryProvider() {
        return new ChatMemoryProvider() {
            @Override
            public ChatMemory get(Object memoryId) {
                return memories.computeIfAbsent(memoryId, id -> MessageWindowChatMemory.builder()
                        .id(id)
                        .maxMessages(20)
                        .build());
            }
        };
    }

    /**
     * 分档专用的模型实例：GLM-5.3-Flash 是「始终思考」的模型，默认档位一次分析要吐 1 万多个
     * 思考 token（实测 188 秒，直接撞 90 秒超时）。这里把思考强度压到 low（实测 12 秒、260 思考 token），
     * 并不重试、单次 60 秒封顶，超时立刻回退规则分档，不让人干等。
     */
    @Bean("analysisChatModel")
    public ChatModel analysisChatModel(
            @Value("${langchain4j.open-ai.chat-model.base-url:https://open.bigmodel.cn/api/paas/v4}") String baseUrl,
            @Value("${API_KEY:}") String apiKey,
            @Value("${MODEL_NAME:GLM-5.3-Flash}") String modelName) {
        return OpenAiChatModel.builder()
                .baseUrl(baseUrl)
                .apiKey(apiKey)
                .modelName(modelName)
                .temperature(0.2)
                .reasoningEffort("low")
                .timeout(Duration.ofSeconds(60))
                .maxRetries(0)
                .build();
    }
}
