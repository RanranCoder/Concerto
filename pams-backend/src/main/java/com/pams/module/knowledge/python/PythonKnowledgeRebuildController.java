package com.pams.module.knowledge.python;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/internal/agent-python/knowledge/v1")
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.agent.kb.python.enabled", havingValue = "true")
class PythonKnowledgeRebuildController {
    private final PythonKnowledgeRebuild rebuild;

    PythonKnowledgeRebuildController(PythonKnowledgeRebuild rebuild) {
        this.rebuild = rebuild;
    }

    @GetMapping("/health")
    Map<String, Integer> health() {
        return Map.of("schema_version", 1);
    }

    @PostMapping("/jobs/{id}/claim")
    PythonKnowledgeRebuild.Claim claim(@PathVariable UUID id, @RequestBody PythonKnowledgeRebuild.Delivery delivery) {
        return rebuild.claim(id, delivery);
    }

    @PostMapping("/jobs/{id}/next")
    ResponseEntity<PythonKnowledgeRebuild.Page> next(@PathVariable UUID id,
                                                     @RequestBody PythonKnowledgeRebuild.Proof proof) {
        var page = rebuild.next(id, proof);
        return page == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(page);
    }

    @PostMapping("/jobs/{id}/stage")
    ResponseEntity<Void> stage(@PathVariable UUID id, @RequestBody PythonKnowledgeRebuild.Stage stage) {
        rebuild.stage(id, stage);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/jobs/{id}/complete")
    Map<String, Boolean> complete(@PathVariable UUID id, @RequestBody PythonKnowledgeRebuild.Proof proof) {
        return Map.of("activated", rebuild.complete(id, proof));
    }
}
