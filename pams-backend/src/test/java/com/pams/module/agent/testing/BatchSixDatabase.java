package com.pams.module.agent.testing;
import com.pams.support.S5Database;
import org.springframework.test.context.DynamicPropertyRegistry;

/** Refuse a non-disposable schema before Spring creates its datasource. */
public final class BatchSixDatabase {
    private BatchSixDatabase(){}
    public static void configure(DynamicPropertyRegistry registry){
        if(!"true".equals(System.getenv("PAMS_S5_BATCH6")))return;
        String url = S5Database.requireBatchSixUrl(System.getenv("PAMS_S5_DB_URL"));
        S5Database.register(registry, url);
    }
}
