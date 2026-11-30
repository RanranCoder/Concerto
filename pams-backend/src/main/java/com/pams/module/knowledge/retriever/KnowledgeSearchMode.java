package com.pams.module.knowledge.retriever;

import org.springframework.stereotype.Component;

/** 记录 PostgreSQL 检索索引的就绪状态与 LIKE 降级原因。 */
@Component
public class KnowledgeSearchMode {

    /** 全文索引是否可用；不可用时检索降级为 LIKE */
    private volatile boolean fulltextAvailable = false;

    /** 说明：为什么降级、当时发生了什么 —— 排查时这句话比布尔值有用得多 */
    private volatile String note = "未初始化";

    public boolean fulltextAvailable() { return fulltextAvailable; }

    public String note() { return note; }

    public void markTrigram(String note) {
        this.fulltextAvailable = true;
        this.note = note;
    }

    public void markDegraded(String note) {
        this.fulltextAvailable = false;
        this.note = note;
    }

    /** 供健康检查/统计展示 */
    public String mode() { return fulltextAvailable ? "postgresql-trigram" : "like-fallback"; }
}
