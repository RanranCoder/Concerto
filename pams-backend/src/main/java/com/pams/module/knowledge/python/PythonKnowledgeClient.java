package com.pams.module.knowledge.python;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pams.config.PythonComputeTransport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.agent.kb.python.enabled", havingValue = "true")
public class PythonKnowledgeClient {
    private final PythonComputeTransport transport;
    private final Set<Long> organizations;

    public PythonKnowledgeClient(@Value("${pams.agent.kb.python.url:}") URI base,
                                 @Value("${pams.agent.kb.python.token:}") String token,
                                 @Value("${pams.agent.kb.python.ca:}") String ca,
                                 @Value("${pams.agent.kb.python.orgs:}") String organizations) throws Exception {
        transport = new PythonComputeTransport(base, token, ca, "/internal/knowledge/v1/", 256_000);
        this.organizations = Arrays.stream(organizations.split(",")).map(String::strip)
                .filter(org -> !org.isEmpty()).map(Long::parseLong).collect(Collectors.toUnmodifiableSet());
    }

    public boolean enabledFor(Long org) {
        return org != null && organizations.contains(org);
    }

    public Terms terms(String query) {
        var result = transport.compute("terms", new Query(query), new TypeReference<Terms>() {});
        return result != null && validTerms(result.tokens(), query) && validTerms(result.phrases(), query) ? result : null;
    }

    public List<Integer> rank(List<Candidate> candidates, int limit) {
        return transport.compute("rank", new Ranking(candidates, limit), new TypeReference<>() {});
    }

    public List<Integer> citations(List<Integer> markers, int count) {
        return transport.compute("citations", new Markers(markers, count), new TypeReference<>() {});
    }

    public List<List<Integer>> chunks(List<String> sections) {
        return transport.compute("chunks", new Sections(sections), new TypeReference<>() {});
    }

    private boolean validTerms(List<String> terms, String query) {
        return terms != null && terms.size() <= 12
                && terms.stream().allMatch(term -> term != null && !term.isBlank() && query.contains(term));
    }

    public record Terms(List<String> tokens, List<String> phrases) {}
    public record Candidate(int group, double score, double weight, boolean title_only) {}
    private record Query(String query) {}
    private record Ranking(List<Candidate> candidates, int limit) {}
    private record Markers(List<Integer> markers, int count) {}
    private record Sections(List<String> sections) {}
}
