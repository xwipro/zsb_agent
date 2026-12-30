package org.aiagent.zsb.agent_backend.aiservice;

import dev.langchain4j.service.MemoryId;
import dev.langchain4j.service.SystemMessage;
import dev.langchain4j.service.UserMessage;
import dev.langchain4j.service.V;
import dev.langchain4j.service.spring.AiService;
import dev.langchain4j.service.spring.AiServiceWiringMode;
import reactor.core.publisher.Flux;

@AiService(
        wiringMode = AiServiceWiringMode.EXPLICIT,
        chatModel = "openAiChatModel",
        streamingChatModel = "openAiStreamingChatModel",
        chatMemoryProvider = "chatMemoryProvider",
        tools = "chatDataTools")
public interface ConsultantService {

    /**
     * 流式问答。context 是本轮按需联网检索到的官方资料（非时效问题传空字符串），
     * location 是前端定位/默认得到的考生所在地，已给定时模型不许再反问省份。
     * 院校、专业、录取分这类事实由 chatDataTools 查库，模型只负责整合与判断。
     */
    @SystemMessage(fromResource = "/system_prompt.txt")
    Flux<String> reply(
            @MemoryId String chatId,
            @V("context") String context,
            @V("location") String location,
            @UserMessage String message);
}
