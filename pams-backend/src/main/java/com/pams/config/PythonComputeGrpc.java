package com.pams.config;

import com.google.protobuf.MessageLite;
import com.pams.contracts.knowledge.v1.KnowledgeComputeServiceGrpc;
import com.pams.contracts.scheduling.v1.SchedulingServiceGrpc;
import io.grpc.CallCredentials;
import io.grpc.CallOptions;
import io.grpc.Grpc;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.SecurityLevel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.TlsChannelCredentials;
import io.grpc.stub.ClientCalls;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.compute.grpc.enabled", havingValue = "true")
public class PythonComputeGrpc {
    private static final int MAX_REQUEST_BYTES = 8 * 1024 * 1024;
    private static final long DEADLINE_MILLIS = 2000;

    private final ManagedChannel channel;
    private final CallCredentials identity;

    public PythonComputeGrpc(@Value("${pams.compute.grpc.url}") URI endpoint,
                             @Value("${pams.compute.grpc.token}") String token,
                             @Value("${pams.compute.grpc.ca}") String ca) throws IOException {
        var tls = tls(endpoint, token, ca);
        var serviceConfig = Map.<String, Object>of("methodConfig", List.of(Map.of(
                "name", List.of(Map.of("service", SchedulingServiceGrpc.SERVICE_NAME),
                        Map.of("service", KnowledgeComputeServiceGrpc.SERVICE_NAME)),
                "retryPolicy", Map.of("maxAttempts", 2.0, "initialBackoff", "0.050s", "maxBackoff", "0.050s",
                        "backoffMultiplier", 1.0, "retryableStatusCodes", List.of("UNAVAILABLE")))));
        channel = Grpc.newChannelBuilderForAddress(endpoint.getHost(), endpoint.getPort(), tls)
                .disableServiceConfigLookUp().defaultServiceConfig(serviceConfig).enableRetry()
                .maxRetryAttempts(2).maxInboundMessageSize(4_000_000).build();
        identity = bearer(token);
    }

    static io.grpc.ChannelCredentials tls(URI endpoint, String token, String ca) throws IOException {
        if (!"https".equals(endpoint.getScheme()) || endpoint.getHost() == null
                || endpoint.getPort() < 1 || endpoint.getPort() > 65535 || !endpoint.getPath().isEmpty()
                || endpoint.getUserInfo() != null || endpoint.getQuery() != null || endpoint.getFragment() != null
                || !token.matches("[A-Za-z0-9_=-]{32,}")) {
            throw new IllegalArgumentException("Configure a dedicated TLS gRPC endpoint and token");
        }
        return TlsChannelCredentials.newBuilder().trustManager(Path.of(ca).toFile()).build();
    }

    static CallCredentials bearer(String token) {
        return new CallCredentials() {
            @Override
            public void applyRequestMetadata(RequestInfo request, Executor executor, MetadataApplier applier) {
                if (request.getSecurityLevel() != SecurityLevel.PRIVACY_AND_INTEGRITY) {
                    applier.fail(Status.UNAUTHENTICATED);
                    return;
                }
                var headers = new Metadata();
                headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + token);
                applier.apply(headers);
            }
        };
    }

    public <I extends MessageLite, O> O compute(MethodDescriptor<I, O> method, I request, int maxResponse) {
        if (request.getSerializedSize() > MAX_REQUEST_BYTES) {
            log.warn("Python gRPC compute request too large operation={}", method.getFullMethodName());
            return null;
        }
        try {
            return ClientCalls.blockingUnaryCall(channel, method, CallOptions.DEFAULT.withCallCredentials(identity)
                    .withDeadlineAfter(DEADLINE_MILLIS, TimeUnit.MILLISECONDS).withMaxInboundMessageSize(maxResponse),
                    request);
        } catch (StatusRuntimeException ex) {
            log.warn("Python gRPC compute failed operation={} status={}", method.getFullMethodName(),
                    ex.getStatus().getCode());
            return null;
        }
    }

    @PreDestroy
    public void close() {
        channel.shutdownNow();
    }
}
