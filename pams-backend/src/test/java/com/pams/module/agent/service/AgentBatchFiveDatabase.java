package com.pams.module.agent.service;
import com.pams.support.S5Database;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Optional rerun of the same business tests against an explicitly configured isolated PostgreSQL. */
final class AgentBatchFiveDatabase {
    private AgentBatchFiveDatabase(){}
    static void configure(DynamicPropertyRegistry registry){
        if(!"true".equals(System.getenv("PAMS_S5_BATCH5")))return;
        String url = S5Database.requireUrl(System.getenv("PAMS_S5_DB_URL"));
        S5Database.register(registry, url);
    }
}
