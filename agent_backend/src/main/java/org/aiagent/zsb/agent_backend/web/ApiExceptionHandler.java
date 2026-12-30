package org.aiagent.zsb.agent_backend.web;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<?> badRequest(IllegalArgumentException e) {
        return ResponseEntity.badRequest().body(Map.of("code", 400, "message", String.valueOf(e.getMessage())));
    }

    /** 403 / 409 这类由业务层直接抛的状态异常，原样带回状态码和提示，不吞成 500 */
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<?> statusError(ResponseStatusException e) {
        int status = e.getStatusCode().value();
        String message = e.getReason() == null ? "请求不合法" : e.getReason();
        return ResponseEntity.status(status).body(Map.of("code", status, "message", message));
    }

    /** 访问不存在的路径（含已经删掉的老接口）回干净的 404，不刷一屏栈、不暴露内部结构 */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<?> notFound(NoResourceFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(Map.of("code", 404, "message", "接口不存在"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> serverError(Exception e) {
        log.error("接口异常", e);
        return ResponseEntity.internalServerError()
                .body(Map.of("code", 500, "message", "服务异常，请稍后再试"));
    }
}
