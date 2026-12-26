package com.pams.module.agent.orchestration;

import com.pams.module.agent.python.LocalPython;
import com.pams.common.BizException;
import com.pams.contracts.agent.v1.CollabDecision;
import com.pams.contracts.agent.v1.CollabSnapshot;

import java.util.*;

/** Check the remote proposal against the locked, server-owned graph before starting any attempt. */
final class PythonDispatch {
    private PythonDispatch() {}

    static CollabDecision local(CollabSnapshot sent) {
        var nodes = sent.getNodesList().stream().map(node -> Map.of(
                "id", node.getId(), "key", node.getKey(), "revision", node.getRevision(),
                "attempt", node.getAttempt(), "status", node.getStatus(), "expert", node.getExpert(),
                "dependencies", node.getDependenciesList(), "action_id", node.getActionId(),
                "has_output", node.getHasOutput())).toList();
        try (var runtime = new LocalPython()) {
            var result = runtime.exchange(Map.of("nodes", nodes, "run_id", sent.getRunId(),
                    "capacity", sent.getCapacity(), "lease", true));
            var reply = CollabDecision.newBuilder().setRunId(sent.getRunId())
                    .setVersion(sent.getVersion()).setLease(sent.getLease());
            for (var entry : result.required("batch")) {
                var dispatch = reply.addBatchBuilder().setId(entry.required("id").asLong());
                entry.required("inputs").forEach(input -> dispatch.addInputs(input.asLong()));
            }
            result.required("findings").forEach(id -> reply.addFindings(id.asLong()));
            return reply.build();
        }
    }

    static void validate(CollabSnapshot sent, CollabDecision reply) {
        require(reply.getRunId() == sent.getRunId() && reply.getVersion() == sent.getVersion()
                && reply.getLease().equals(sent.getLease()) && reply.getBatchCount() <= sent.getCapacity());
        var outputs = new HashSet<Long>();
        var ancestors = new HashMap<Integer, Set<Long>>();
        var successful = new HashSet<Long>();
        var ready = new HashMap<Long, Set<Long>>();
        for (var node : sent.getNodesList()) {
            if (node.getHasOutput()) outputs.add(node.getId());
            var inputs = new HashSet<Long>();
            for (int key : node.getDependenciesList()) {
                require(ancestors.containsKey(key));
                inputs.addAll(ancestors.get(key));
            }
            if ("SUCCESS".equals(node.getStatus())) successful.add(node.getId());
            if ("QUEUED".equals(node.getStatus()) && node.getActionId() == 0 && successful.containsAll(inputs))
                ready.put(node.getId(), Set.copyOf(inputs));
            inputs.add(node.getId());
            ancestors.put(node.getKey(), inputs);
        }
        require(outputs.size() == reply.getFindingsCount() && outputs.equals(new HashSet<>(reply.getFindingsList())));
        require(ready.isEmpty() == (reply.getBatchCount() == 0));
        for (var dispatch : reply.getBatchList()) {
            var inputs = ready.remove(dispatch.getId());
            require(inputs != null && inputs.size() == dispatch.getInputsCount()
                    && inputs.equals(new HashSet<>(dispatch.getInputsList())));
        }
    }

    private static void require(boolean valid) {
        if (!valid) throw new BizException(409, "协作调度结果与任务快照不一致");
    }
}
