package com.observability.ingest;

import java.time.Duration;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * R126-06 负控制专用：在 Mbank 迁移 Runner（HIGHEST_PRECEDENCE + 10，最早执行）完成**之后**、
 * 后继启动任务阶段注入一个阻塞 45 秒的 Runner。
 *
 * <p>仅当 profile {@code r126-blocked-runner} 激活时装配——只被生命周期门的负控制用例使用，
 * 不进入默认上下文。期间 Tomcat 已起：health 200 + TCP 可达（旧合成门的误绿窗口真实存在），
 * 而 readiness 必须仍是 OUT_OF_SERVICE（未 READY）——真门据此与旧门区分。
 */
@Component
@Profile("r126-blocked-runner")
@Order(100)
public class BlockedRunnerTestComponent implements ApplicationRunner {

    @Override
    public void run(ApplicationArguments args) throws Exception {
        Thread.sleep(Duration.ofSeconds(45).toMillis());
    }
}
