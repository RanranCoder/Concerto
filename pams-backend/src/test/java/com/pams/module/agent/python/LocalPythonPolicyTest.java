package com.pams.module.agent.python;

import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalPythonPolicyTest {
    @Test void concurrentRequestsKeepTheirOwnInputs() throws Exception {
        try (var pool = Executors.newFixedThreadPool(6)) {
            var tasks = IntStream.range(0, 36).mapToObj(i -> pool.submit(() -> {
                String goal = "请求 " + i + "\n中文😀";
                var result = LocalPython.decide("tasks", Map.of("goal", goal, "steps", List.of("核对"),
                        "context", "", "amended", false));
                assertThat(result.get(0).asText()).isEqualTo("用户目标：" + goal + "\n本步骤：核对");
                return true;
            })).toList();
            for (var task : tasks) assertThat(task.get()).isTrue();
        }
    }

    @Test void failedExchangeCannotPoisonNextRequest() {
        assertThatThrownBy(() -> LocalPython.decide("invalid", Map.of())).isInstanceOf(IllegalStateException.class);
        assertThat(LocalPython.decide("planning", Map.of("attempts", 2)).path("action").asText()).isEqualTo("stop");
    }
}
