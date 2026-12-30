package org.aiagent.zsb.agent_backend;

import org.aiagent.zsb.agent_backend.config.DotenvLoader;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class AgentBackendApplication {

    public static void main(String[] args) {
        // 模型参数写在 .env 里，必须在 Spring 解析配置之前灌进系统属性
        DotenvLoader.load();
        SpringApplication.run(AgentBackendApplication.class, args);
    }
}
