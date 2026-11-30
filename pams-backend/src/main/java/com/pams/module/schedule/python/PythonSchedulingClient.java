package com.pams.module.schedule.python;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.pams.common.OrgContext;
import com.pams.config.PythonComputeTransport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.net.URI;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Component
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.scheduling.python.enabled", havingValue = "true")
public class PythonSchedulingClient {
    private static final ObjectMapper JSON = new ObjectMapper();

    private final PythonComputeTransport transport;
    private final Set<Long> organizations;

    public PythonSchedulingClient(@Value("${pams.scheduling.python.url:}") URI base,
                                  @Value("${pams.scheduling.python.token:}") String token,
                                  @Value("${pams.scheduling.python.ca:}") String ca,
                                  @Value("${pams.scheduling.python.orgs:}") String orgs) throws Exception {
        transport = new PythonComputeTransport(base, token, ca, "/internal/scheduling/v1/", 4_000_000);
        organizations = Arrays.stream(orgs.split(",")).map(String::strip).filter(org -> !org.isEmpty())
                .map(Long::parseLong).collect(Collectors.toUnmodifiableSet());
    }

    public boolean enabled() {
        return organizations.contains(OrgContext.getOrDefault());
    }

    public AvailabilityResult availability(Availability input) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return null;
        return transport.compute("availability", input, new TypeReference<>() {});
    }

    public PlanningResult activity(Planning input) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return null;
        return transport.compute("activity", input, new TypeReference<>() {});
    }

    public static String version(Object input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(input)));
        } catch (java.security.NoSuchAlgorithmException | com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException("Cannot version scheduling inputs", ex);
        }
    }

    public record Availability(int schema_version, String input_version, int max_week, List<List<Integer>> busy) {}
    public record AvailabilityResult(int schema_version, String input_version, List<List<Integer>> free) {}
    public record Candidate(int person, boolean bound, String weeks) {}
    public record Slot(String day, long start, long end, List<Candidate> candidates) {}
    public record Shift(String day, Long start, Long end, boolean blocks_slot, List<Integer> busy) {}
    public record Planning(int schema_version, String input_version, String semester_start, int people_limit,
                           List<Slot> slots, List<Shift> shifts) {}
    public record Selection(List<Integer> picked, List<Integer> unbound, List<Integer> conflicting, boolean blocked,
                            int missing, List<String> reasons) {}
    public record PlanningResult(int schema_version, String input_version, List<Selection> slots) {}
}
