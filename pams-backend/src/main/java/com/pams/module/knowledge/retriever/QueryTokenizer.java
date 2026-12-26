package com.pams.module.knowledge.retriever;

import com.pams.module.knowledge.python.LocalKnowledge;
import com.pams.module.knowledge.python.PythonKnowledgeClient;
import org.springframework.stereotype.Component;

import java.util.List;

/** 直接调用检索仓库时，使用与远程计算服务相同的检索词。 */
@Component
public class QueryTokenizer {
    public static final int MAX_TOKENS = 12;

    PythonKnowledgeClient.Terms terms(String query) {
        if (query == null || query.isBlank()) return new PythonKnowledgeClient.Terms(List.of(), List.of());
        try (var local = new LocalKnowledge()) {
            return local.terms(query);
        }
    }

    public List<String> tokenize(String query) {
        return terms(query).tokens();
    }
}
