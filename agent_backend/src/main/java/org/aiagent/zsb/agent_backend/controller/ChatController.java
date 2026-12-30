package org.aiagent.zsb.agent_backend.controller;

import java.util.Map;
import org.aiagent.zsb.agent_backend.aiservice.ConsultantService;
import org.aiagent.zsb.agent_backend.aiservice.TitleService;
import org.aiagent.zsb.agent_backend.research.WebResearchService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;

/** 问答接口：/chat 一次性返回，/chat/stream 逐字流式返回。 */
@RestController
@RequestMapping("/api")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final ConsultantService consultantService;
    private final WebResearchService research;
    private final TitleService titles;

    public ChatController(ConsultantService consultantService, WebResearchService research, TitleService titles) {
        this.consultantService = consultantService;
        this.research = research;
        this.titles = titles;
    }

    public record ChatRequest(
            String sessionId, String message, String province, String city, Double lat, Double lng) {}

    public record TitleRequest(String message, String province) {}

    /** 会话标题：把第一句话总结成短语，前端拿它替换「新的院校分析」 */
    @PostMapping("/chat/title")
    public Map<String, Object> title(@RequestBody TitleRequest request) {
        if (request.message() == null || request.message().isBlank()) {
            throw new IllegalArgumentException("消息不能为空");
        }
        return Map.of("title", titles.summarise(request.message().trim(), request.province()));
    }

    /** 流式：SSE，每帧一个 JSON {"d":"片段"}，结束帧 {"done":true} */
    @PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@RequestBody ChatRequest request) {
        String message = normalize(request);
        String sessionId = session(request);
        String context = buildContext(request, message);

        SseEmitter emitter = new SseEmitter(180_000L);
        Flux<String> flux = consultantService.reply(sessionId, context, buildLocation(request), message);

        // 浏览器 / 中间代理会攒够一定字节才把响应交给前端，先塞一小段注释把缓冲冲开，
        // 否则首字要等 4–11 秒才出现（实测）。只留一行，别塞上千个字符污染流。
        try {
            emitter.send(SseEmitter.event().comment("open"));
        } catch (Exception ignore) {
            // 连接已断，交给 onError
        }

        Disposable subscription = flux.subscribe(
                chunk -> {
                    if (chunk == null || chunk.isEmpty()) return;
                    try {
                        emitter.send(SseEmitter.event().data(Map.of("d", chunk), MediaType.APPLICATION_JSON));
                    } catch (Exception ignore) {
                        // 前端断开，后续 onError/onComplete 会收尾
                    }
                },
                error -> {
                    log.warn("流式回答中断：{}", error.getMessage());
                    try {
                        emitter.send(SseEmitter.event().data(
                                Map.of("d", "\n（模型暂时没响应，稍后再问一次）"), MediaType.APPLICATION_JSON));
                        emitter.send(SseEmitter.event().data(Map.of("done", true), MediaType.APPLICATION_JSON));
                    } catch (Exception ignore) {
                        // ignore
                    }
                    emitter.complete();
                },
                () -> {
                    try {
                        emitter.send(SseEmitter.event().data(Map.of("done", true), MediaType.APPLICATION_JSON));
                    } catch (Exception ignore) {
                        // ignore
                    }
                    emitter.complete();
                });

        emitter.onCompletion(subscription::dispose);
        emitter.onTimeout(() -> {
            subscription.dispose();
            emitter.complete();
        });
        emitter.onError(e -> subscription.dispose());
        return emitter;
    }

    private String normalize(ChatRequest request) {
        if (request.message() == null || request.message().isBlank()) {
            throw new IllegalArgumentException("消息不能为空");
        }
        String message = request.message().trim();
        // 问答链路只读：既没有写库工具，也不接受超长输入往记忆里灌东西
        if (message.length() > 2000) {
            throw new IllegalArgumentException("消息太长，请精简到 2000 字以内");
        }
        return message;
    }

    private String session(ChatRequest request) {
        return request.sessionId() == null || request.sessionId().isBlank()
                ? "anonymous" : request.sessionId();
    }

    /** 判断要不要联网：时效类问题才查，闲聊不占时间 */
    private String buildContext(ChatRequest request, String message) {
        if (!WebResearchService.needsFresh(message)) return "";
        try {
            return research.contextFor(message, request.province(), request.city());
        } catch (Exception e) {
            log.warn("联网资料构建失败：{}", e.getMessage());
            return "";
        }
    }

    /** 把前端定位结果写进系统提示：有省份就不再反问省份，缺省份才让模型问一句 */
    private String buildLocation(ChatRequest request) {
        String province = request.province() == null ? "" : request.province().trim();
        String city = request.city() == null ? "" : request.city().trim();
        if (province.isEmpty()) {
            return "未知。前端既没拿到定位也没给默认省份，用户没说报考省份时问一句。";
        }
        if (city.isEmpty()) {
            return "考生所在地：" + province + "（没有市州，说明浏览器定位未授权，按该省作为默认报考省份）。";
        }
        return "考生所在地：" + province + city + "（由浏览器定位得到）。";
    }
}
