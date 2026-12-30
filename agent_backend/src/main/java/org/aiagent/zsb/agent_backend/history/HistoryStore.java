package org.aiagent.zsb.agent_backend.history;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.aiagent.zsb.agent_backend.history.HistoryDtos.MessageDto;
import org.aiagent.zsb.agent_backend.history.HistoryDtos.SessionDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import jakarta.annotation.PostConstruct;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 历史对话存库：一个账号的会话与消息都在 PostgreSQL 里，换设备登录也能看到。
 *
 * <p><b>一个会话一行</b>：消息整体放在 {@code messages} 这个 jsonb 数组里，
 * 前端一轮回答结束才提交一次（流式吐字期间防抖收敛，不逐字写），
 * 所以不会出现「发一条插一行」把表撑爆、seq 错乱的问题。
 *
 * <p>归属校验放在 SQL 的 {@code where app_chat_session.user_id = excluded.user_id}，
 * 不是本人的会话写不进去，也删不掉。
 */
@Component
public class HistoryStore {

    private static final Logger log = LoggerFactory.getLogger(HistoryStore.class);

    /** 单个会话最多存多少条消息，和前端、接口层保持一致 */
    private static final int MAX_MESSAGES = 400;
    /** 单条正文上限，避免一条消息把一行撑成几 MB */
    private static final int MAX_TEXT = 20000;

    /** 从消息文本里抠出缓存键：/upload/score-rank/SC-2026/... 或 /upload/score-rank/SC-2026.pdf */
    private static final Pattern RANK_KEY = Pattern.compile("/upload/score-rank/([A-Za-z]+-\\d{4})");

    private final JdbcTemplate jdbc;
    /** 只做 jsonb 的读写，用工程里的 Jackson 3，自己建一个实例即可 */
    private final JsonMapper mapper = JsonMapper.builder().build();

    public HistoryStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    void init() {
        try {
            jdbc.execute("""
                    create table if not exists app_chat_session (
                      id varchar(48) primary key,
                      user_id bigint not null,
                      title varchar(160) not null default '新的院校分析',
                      messages jsonb not null default '[]'::jsonb,
                      created_at timestamptz not null default now(),
                      updated_at timestamptz not null default now()
                    )
                    """);
            // 老库升级：补上 messages 列（原来消息在 app_chat_message 里）
            jdbc.execute("""
                    alter table app_chat_session
                      add column if not exists messages jsonb not null default '[]'::jsonb
                    """);
            jdbc.execute("""
                    create index if not exists idx_chat_session_user
                      on app_chat_session (user_id, updated_at desc)
                    """);
        } catch (Exception e) {
            log.warn("历史对话表创建失败：{}", e.getMessage());
        }
    }

    /** 侧栏用：按最近更新排序，消息一起带回去（一次请求就能渲染整页） */
    public List<SessionDto> list(long userId) {
        return jdbc.query("""
                select id, title, messages::text as messages, created_at, updated_at
                  from app_chat_session
                 where user_id = ?
                 order by updated_at desc
                 limit 100
                """, (rs, i) -> new SessionDto(
                        rs.getString("id"),
                        rs.getString("title"),
                        rs.getTimestamp("created_at").getTime(),
                        rs.getTimestamp("updated_at").getTime(),
                        parse(rs.getString("messages"))), userId);
    }

    /**
     * 整体保存一个会话：一条 upsert 写完，消息数组覆盖原来的。
     * 不是本人的会话直接返回 false（路由层转 403）。
     */
    @Transactional
    public boolean save(long userId, SessionDto body) {
        if (body == null || body.id() == null || body.id().isBlank()) return false;

        long now = System.currentTimeMillis();
        long created = body.createdAt() == null ? now : body.createdAt();
        long updated = body.updatedAt() == null ? now : body.updatedAt();

        Integer written = jdbc.query("""
                insert into app_chat_session (id, user_id, title, messages, created_at, updated_at)
                values (?, ?, ?, ?::jsonb, to_timestamp(? / 1000.0), to_timestamp(? / 1000.0))
                on conflict (id) do update
                   set title = excluded.title,
                       messages = excluded.messages,
                       updated_at = excluded.updated_at
                 where app_chat_session.user_id = excluded.user_id
                returning 1
                """, rs -> rs.next() ? 1 : 0,
                body.id(), userId, title(body.title()), serialize(body.messages()), created, updated);
        return written != null && written > 0;
    }

    /** 只能删自己的会话；返回是否真的删掉 */
    public boolean delete(long userId, String id) {
        return jdbc.update("delete from app_chat_session where id = ? and user_id = ?", id, userId) > 0;
    }

    /**
     * 这个会话里引用到的一分一档缓存键（`SC-2026` 这种）。
     *
     * <p>卡片里的图和 PDF 都落在 {@code upload/score-rank/<键>.*} 下，是按「省-年」共享的缓存，
     * 删会话时得知道它用过哪几份，才好判断能不能清。
     */
    public Set<String> rankKeys(long userId, String id) {
        String raw = jdbc.query("select messages::text from app_chat_session where id = ? and user_id = ?",
                rs -> rs.next() ? rs.getString(1) : null, id, userId);
        Set<String> keys = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) return keys;
        Matcher m = RANK_KEY.matcher(raw);
        while (m.find()) keys.add(m.group(1));
        return keys;
    }

    /** 还有多少个会话在引用这个缓存键；0 说明文件可以删了（跨账号也算，别人的卡片不能跟着坏） */
    public long countRankRefs(String key) {
        Long n = jdbc.queryForObject(
                "select count(*) from app_chat_session where messages::text like ?",
                Long.class, "%/upload/score-rank/" + key + "%");
        return n == null ? 0 : n;
    }

    /** 消息数组 → jsonb：只留合法角色、压掉超长正文、最多 400 条 */
    private String serialize(List<MessageDto> messages) {
        ArrayNode arr = mapper.createArrayNode();
        if (messages != null) {
            for (MessageDto m : messages) {
                if (arr.size() >= MAX_MESSAGES) break;
                if (m == null || m.id() == null || m.id().isBlank()) continue;
                if (!"user".equals(m.role()) && !"assistant".equals(m.role())) continue;
                if ((m.text() == null || m.text().isEmpty()) && m.form() == null && m.analysis() == null
                        && m.rank() == null) continue;
                ObjectNode node = mapper.createObjectNode();
                node.put("id", m.id());
                node.put("role", m.role());
                node.put("time", m.time() == null ? System.currentTimeMillis() : m.time());
                if (m.text() != null) node.put("text", trim(m.text()));
                if (m.form() != null) node.set("form", m.form());
                if (m.analysis() != null) node.set("analysis", m.analysis());
                if (m.rank() != null) node.set("rank", m.rank());
                arr.add(node);
            }
        }
        return arr.toString();
    }

    /** jsonb → 消息数组；脏数据跳过，不让整页读不出来 */
    private List<MessageDto> parse(String raw) {
        List<MessageDto> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) return out;
        try {
            JsonNode node = mapper.readTree(raw);
            if (!node.isArray()) return out;
            for (JsonNode item : node) {
                String id = item.path("id").asString("");
                String role = item.path("role").asString("");
                if (id.isBlank() || (!"user".equals(role) && !"assistant".equals(role))) continue;
                String text = item.hasNonNull("text") ? item.get("text").asString() : null;
                JsonNode form = item.get("form");
                JsonNode analysis = item.get("analysis");
                JsonNode rank = item.get("rank");
                long time = item.hasNonNull("time") ? item.get("time").asLong() : 0L;
                out.add(new MessageDto(id, role, time, text, form, analysis, rank));
            }
        } catch (Exception e) {
            log.warn("会话消息解析失败，按空处理：{}", e.getMessage());
        }
        return out;
    }

    private String title(String raw) {
        String t = raw == null || raw.isBlank() ? "新的院校分析" : raw.trim();
        return t.length() > 160 ? t.substring(0, 160) : t;
    }

    private String trim(String raw) {
        return raw.length() > MAX_TEXT ? raw.substring(0, MAX_TEXT) : raw;
    }
}
