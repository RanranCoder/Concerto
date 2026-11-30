package com.pams.module.knowledge.python;

import com.fasterxml.jackson.core.type.TypeReference;
import com.pams.config.PythonComputeGrpc;
import com.pams.config.PythonComputeTransport;
import com.pams.contracts.knowledge.v1.ChunkSectionsRequest;
import com.pams.contracts.knowledge.v1.ExtractTermsRequest;
import com.pams.contracts.knowledge.v1.KnowledgeComputeServiceGrpc;
import com.pams.contracts.knowledge.v1.RankCandidatesRequest;
import com.pams.contracts.knowledge.v1.RankingCandidate;
import com.pams.contracts.knowledge.v1.SelectCitationsRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.agent.kb.python.enabled", havingValue = "true")
public class PythonKnowledgeClient {
    private static final int MAX_RESPONSE = 256_000;

    private final PythonComputeTransport transport;
    private final PythonComputeGrpc grpc;
    private final Set<Long> organizations;

    public PythonKnowledgeClient(@Value("${pams.agent.kb.python.url:}") URI base,
                                 @Value("${pams.agent.kb.python.token:}") String token,
                                 @Value("${pams.agent.kb.python.ca:}") String ca,
                                 @Value("${pams.agent.kb.python.orgs:}") String organizations,
                                 Optional<PythonComputeGrpc> grpc) throws Exception {
        this.grpc = grpc.orElse(null);
        transport = this.grpc == null
                ? new PythonComputeTransport(base, token, ca, "/internal/knowledge/v1/", MAX_RESPONSE) : null;
        this.organizations = Arrays.stream(organizations.split(",")).map(String::strip)
                .filter(org -> !org.isEmpty()).map(Long::parseLong).collect(Collectors.toUnmodifiableSet());
    }

    public boolean enabledFor(Long org) {
        return org != null && organizations.contains(org);
    }

    public Terms terms(String query) {
        Terms result;
        if (grpc == null) {
            result = transport.compute("terms", new Query(query), new TypeReference<>() {});
        } else {
            var request = ExtractTermsRequest.newBuilder().setQuery(query).build();
            var response = grpc.compute(KnowledgeComputeServiceGrpc.getExtractTermsMethod(), request, MAX_RESPONSE);
            result = response == null ? null : new Terms(response.getTokensList(), response.getPhrasesList());
        }
        return result != null && validTerms(result.tokens(), query) && validTerms(result.phrases(), query) ? result : null;
    }

    public List<Integer> rank(List<Candidate> candidates, int limit) {
        if (grpc == null) return transport.compute("rank", new Ranking(candidates, limit), new TypeReference<>() {});
        var request = RankCandidatesRequest.newBuilder().setLimit(limit).addAllCandidates(candidates.stream()
                .map(candidate -> RankingCandidate.newBuilder().setGroup(candidate.group()).setScore(candidate.score())
                        .setWeight(candidate.weight()).setTitleOnly(candidate.title_only()).build()).toList()).build();
        var result = grpc.compute(KnowledgeComputeServiceGrpc.getRankCandidatesMethod(), request, MAX_RESPONSE);
        return result == null ? null : result.getPositionsList();
    }

    public List<Integer> citations(List<Integer> markers, int count) {
        if (grpc == null) return transport.compute("citations", new Markers(markers, count), new TypeReference<>() {});
        var request = SelectCitationsRequest.newBuilder().addAllMarkers(markers).setCount(count).build();
        var result = grpc.compute(KnowledgeComputeServiceGrpc.getSelectCitationsMethod(), request, MAX_RESPONSE);
        return result == null ? null : result.getMarkersList();
    }

    public List<List<Integer>> chunks(List<String> sections) {
        if (grpc == null) return transport.compute("chunks", new Sections(sections), new TypeReference<>() {});
        var request = ChunkSectionsRequest.newBuilder().addAllSections(sections).build();
        var result = grpc.compute(KnowledgeComputeServiceGrpc.getChunkSectionsMethod(), request, MAX_RESPONSE);
        return result == null ? null : result.getWindowsList().stream()
                .map(window -> List.of(window.getSection(), window.getStart(), window.getEnd())).toList();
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
