package com.pams.module.knowledge.python;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.module.agent.python.LocalPython;

import java.util.List;
import java.util.Map;

/** One lazy local interpreter per retrieval or index batch, never shared between requests. */
public final class LocalKnowledge implements AutoCloseable {
    private static final ObjectMapper JSON = new ObjectMapper();
    private LocalPython runtime;

    private <T> T compute(Map<String, ?> request, TypeReference<T> type) {
        if (runtime == null) runtime = LocalPython.knowledge();
        return JSON.convertValue(runtime.exchange(request), type);
    }

    public PythonKnowledgeClient.Terms terms(String query) {
        var result = compute(Map.of("operation", "terms", "query", query),
                new TypeReference<PythonKnowledgeClient.Terms>() {});
        if (!PythonKnowledgeClient.validTerms(result.tokens(), query)
                || !PythonKnowledgeClient.validTerms(result.phrases(), query))
            throw new IllegalStateException("本机检索词无效");
        return result;
    }

    public List<Integer> rank(List<PythonKnowledgeClient.Candidate> candidates, int limit) {
        return compute(Map.of("operation", "rank", "candidates", candidates, "limit", limit), new TypeReference<>() {});
    }

    public List<Integer> citations(List<Integer> markers, int count) {
        return compute(Map.of("operation", "citations", "markers", markers, "count", count), new TypeReference<>() {});
    }

    public List<List<Integer>> chunks(List<String> sections) {
        // Only punctuation and code-point positions are needed. Keep document text inside Java.
        var shapes = sections.stream().map(text -> text.replaceAll("[^。！？；!?;\n]", ".")).toList();
        return compute(Map.of("operation", "chunks", "sections", shapes), new TypeReference<>() {});
    }

    @Override public void close() {
        if (runtime != null) runtime.close();
    }
}
