package com.pams.module.knowledge.python;

import com.pams.contracts.indexing.v1.*;
import io.grpc.stub.StreamObserver;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.List;

import static com.pams.config.PythonWorkerGrpc.reply;
import static com.pams.config.PythonWorkerGrpc.uuid;

@Component
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = {"pams.worker.grpc.enabled", "pams.agent.kb.python.enabled"}, havingValue = "true")
class IndexWorkerGrpc extends IndexWorkerServiceGrpc.IndexWorkerServiceImplBase {
    private final PythonKnowledgeRebuild rebuild;

    IndexWorkerGrpc(PythonKnowledgeRebuild rebuild) {
        this.rebuild = rebuild;
    }

    @Override
    public void claimJob(ClaimJobRequest request, StreamObserver<ClaimJobResponse> observer) {
        reply(observer, () -> {
            var id = uuid(request.getJobId());
            long version = request.getDispatchVersion();
            if (version < 1 || version > Integer.MAX_VALUE || request.getOrgId() < 1
                    || request.getDispatchSchemaVersion() != 1)
                throw new IllegalArgumentException("Invalid index job delivery");
            var claim = rebuild.claim(id, new PythonKnowledgeRebuild.Delivery(id, uuid(request.getEventId()),
                    request.getOrgId(), (int) version, request.getDispatchSchemaVersion()));
            return ClaimJobResponse.newBuilder().setLease(IndexLease.newBuilder()
                    .setJobId(id.toString()).setLeaseToken(claim.lease_token().toString())).build();
        });
    }

    @Override
    public void nextDocument(NextDocumentRequest request, StreamObserver<NextDocumentResponse> observer) {
        reply(observer, () -> {
            var lease = request.getLease();
            var page = rebuild.next(uuid(lease.getJobId()), proof(lease));
            return page == null ? NextDocumentResponse.getDefaultInstance() : NextDocumentResponse.newBuilder()
                    .setDocument(DocumentSections.newBuilder().setPosition(page.position()).addAllSections(page.sections())).build();
        });
    }

    @Override
    public void stageDocument(StageDocumentRequest request, StreamObserver<StageDocumentResponse> observer) {
        reply(observer, () -> {
            var lease = request.getLease();
            if (request.getPosition() < 0) throw new IllegalArgumentException("Invalid document position");
            var windows = request.getWindowsList().stream()
                    .map(window -> List.of(window.getSection(), window.getStart(), window.getEnd())).toList();
            rebuild.stage(uuid(lease.getJobId()),
                    new PythonKnowledgeRebuild.Stage(proof(lease).lease_token(), request.getPosition(), windows));
            return StageDocumentResponse.getDefaultInstance();
        });
    }

    @Override
    public void completeJob(CompleteJobRequest request, StreamObserver<CompleteJobResponse> observer) {
        reply(observer, () -> {
            var lease = request.getLease();
            return CompleteJobResponse.newBuilder().setActivated(rebuild.complete(uuid(lease.getJobId()), proof(lease))).build();
        });
    }

    @Override
    public void failJob(FailJobRequest request, StreamObserver<FailJobResponse> observer) {
        reply(observer, () -> {
            var lease = request.getLease();
            boolean retryable = switch (request.getReason()) {
                case INDEX_FAILURE_REASON_COMPUTATION_FAILED -> true;
                case INDEX_FAILURE_REASON_INPUT_REJECTED -> false;
                default -> throw new IllegalArgumentException("Invalid index failure reason");
            };
            rebuild.fail(uuid(lease.getJobId()), proof(lease), retryable);
            return FailJobResponse.getDefaultInstance();
        });
    }

    private static PythonKnowledgeRebuild.Proof proof(IndexLease lease) {
        return new PythonKnowledgeRebuild.Proof(uuid(lease.getLeaseToken()));
    }
}
