package com.observability.ingest;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * R126-06 负控制配套：profile {@code r126-blocked-runner} 激活时，监听
 * {@link ApplicationReadyEvent} 并打印标记行。
 *
 * <p>ApplicationReadyEvent 在**全部 ApplicationRunner 完成之后**发布——该标记行因此是
 * 「所有 Runner 已完成」的可靠日志信号（Boot 3.x 的 Started 行先于 Runner 打印，
 * 不能当屏障用；readiness 的 ACCEPTING_TRAFFIC 随 Web 服务器启动设置，同样不等 Runner）。
 */
@Component
@Profile("r126-blocked-runner")
public class ApplicationReadyMarkerListener implements ApplicationListener<ApplicationReadyEvent> {

    static final String READY_MARKER = "[R126] application-ready-event (all runners completed)";

    @Override
    public void onApplicationEvent(ApplicationReadyEvent event) {
        System.out.println(READY_MARKER);
    }
}
