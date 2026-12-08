package com.pams.module.agent.python;

import com.pams.common.OrgContext;
import com.pams.module.agent.python.PythonJobContract.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

@RestController
@RequestMapping(PythonWorkerTransport.ROUTE)
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.agent.python.enabled", havingValue = "true")
class PythonWorkerController {
    private final PythonAgentJobs jobs;

    PythonWorkerController(PythonAgentJobs jobs) {
        this.jobs = jobs;
    }

    @GetMapping("health")
    Map<String, Integer> health() {
        return Map.of("schema_version", 1);
    }

    @PostMapping("jobs/{id}/claim")
    ResponseEntity<Lease> claim(@PathVariable UUID id, @RequestBody Delivery delivery) {
        Lease lease = jobs.claim(id, delivery);
        return lease == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(lease);
    }

    @PostMapping("jobs/{id}/renew")
    ResponseEntity<Void> renew(@PathVariable UUID id, @RequestBody LeaseProof proof) {
        return outcome(jobs.renew(id, proof));
    }

    @PostMapping("jobs/{id}/progress")
    ResponseEntity<Void> progress(@PathVariable UUID id, @RequestBody LeaseProof proof) {
        return outcome(jobs.progress(id, proof));
    }

    @PostMapping("jobs/{id}/credential")
    ResponseEntity<Void> credential(@PathVariable UUID id, @RequestBody LeaseProof proof) {
        jobs.checkRuleLease(id, proof);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("jobs/{id}/complete")
    ResponseEntity<Void> complete(@PathVariable UUID id, @RequestBody Completion result) {
        return inOrganization(result.lease(), () -> outcome(jobs.complete(id, result)));
    }

    @PostMapping("jobs/{id}/model-turn")
    ResponseEntity<ModelTurn> modelTurn(@PathVariable UUID id, @RequestBody ModelInput input) {
        return inOrganization(input.lease(), () -> {
            var turn = jobs.modelTurn(id, input);
            return turn == null ? ResponseEntity.status(409).build()
                    : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(turn);
        });
    }

    @PostMapping("jobs/{id}/model-tool")
    ResponseEntity<ToolOutput> modelTool(@PathVariable UUID id, @RequestBody ToolCall call) {
        return inOrganization(call.lease(), () -> result(jobs.modelTool(id, call)));
    }

    private static <T> ResponseEntity<T> inOrganization(LeaseProof lease, Supplier<ResponseEntity<T>> operation) {
        if (lease == null || lease.org_id() <= 0) return ResponseEntity.badRequest().build();
        OrgContext.set(lease.org_id());
        try {
            return operation.get();
        } finally {
            OrgContext.clear();
        }
    }

    private static <T> ResponseEntity<T> result(T value) {
        return value == null ? ResponseEntity.status(409).build() : ResponseEntity.ok(value);
    }

    private ResponseEntity<Void> outcome(boolean accepted) {
        return ResponseEntity.status(accepted ? 204 : 409).build();
    }
}
