package org.aiagent.zsb.agent_backend.web;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.aiagent.zsb.agent_backend.auth.JwtAuthFilter;
import org.aiagent.zsb.agent_backend.history.HistoryDtos.SessionDto;
import org.aiagent.zsb.agent_backend.history.HistoryStore;
import org.aiagent.zsb.agent_backend.score.NoticePdfService;
import org.aiagent.zsb.agent_backend.user.UserAccount;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 历史对话接口：全部按当前登录人隔离，读写的都是自己账号下的会话。
 * 只存正文与结构化载荷（成绩表、分析结果），不存任何凭据。
 */
@RestController
@RequestMapping("/api/history")
public class HistoryController {

    private final HistoryStore store;
    private final NoticePdfService noticePdf;

    public HistoryController(HistoryStore store, NoticePdfService noticePdf) {
        this.store = store;
        this.noticePdf = noticePdf;
    }

    @GetMapping("/sessions")
    public List<SessionDto> sessions(HttpServletRequest request) {
        return store.list(current(request).getId());
    }

    @PutMapping("/sessions/{id}")
    public Map<String, Object> save(HttpServletRequest request,
                                    @PathVariable String id,
                                    @RequestBody SessionDto body) {
        if (body == null || body.messages() != null && body.messages().size() > 400) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "会话内容不合法");
        }
        SessionDto normalized = new SessionDto(
                id, body.title(), body.createdAt(), System.currentTimeMillis(), body.messages());
        if (!store.save(current(request).getId(), normalized)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "无权写入该会话");
        }
        return Map.of("ok", true);
    }

    /**
     * 删除会话；顺手清掉只被这条会话用到的一分一档缓存。
     *
     * <p>卡片里的图/PDF 是按「省-年」缓存在 {@code upload/score-rank/} 下的，删聊天不清就等于
     * 硬盘只增不减。所以先记下这条会话引用过哪几份，删完再看还有没有别的会话在用，
     * 没人用才真删文件（别的账号的卡片不能跟着坏）。
     */
    @DeleteMapping("/sessions/{id}")
    public Map<String, Object> delete(HttpServletRequest request, @PathVariable String id) {
        long userId = current(request).getId();
        Set<String> keys = store.rankKeys(userId, id);
        if (!store.delete(userId, id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "会话不存在");
        }
        for (String key : keys) {
            if (store.countRankRefs(key) == 0) noticePdf.purge(key);
        }
        return Map.of("ok", true);
    }

    private UserAccount current(HttpServletRequest request) {
        Object user = request.getAttribute(JwtAuthFilter.ATTR_USER);
        if (user instanceof UserAccount account) return account;
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
    }
}
