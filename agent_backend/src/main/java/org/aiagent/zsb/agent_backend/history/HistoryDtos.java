package org.aiagent.zsb.agent_backend.history;

import java.util.List;
import tools.jackson.databind.JsonNode;

/** 历史对话的传输结构，字段与前端 Session / ChatMessage 一一对应 */
public final class HistoryDtos {

    private HistoryDtos() {}

    /** form / analysis / rank 是结构化载荷，原样存 jsonb，不拆列 */
    public record MessageDto(
            String id,
            String role,
            Long time,
            String text,
            JsonNode form,
            JsonNode analysis,
            JsonNode rank) {}

    public record SessionDto(
            String id,
            String title,
            Long createdAt,
            Long updatedAt,
            List<MessageDto> messages) {}
}
