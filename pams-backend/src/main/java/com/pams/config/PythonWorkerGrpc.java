package com.pams.config;

import com.pams.common.BizException;
import com.pams.contracts.agent.v1.AgentWorkerServiceGrpc;
import com.pams.contracts.indexing.v1.IndexWorkerServiceGrpc;
import io.grpc.*;
import io.grpc.stub.StreamObserver;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.AccessDeniedException;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import java.util.function.Supplier;

@Slf4j
@Configuration(proxyBeanMethods = false)
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnProperty(name = "pams.worker.grpc.enabled", havingValue = "true")
public class PythonWorkerGrpc {
    private static final Metadata.Key<String> AUTHORIZATION =
            Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    @Bean(initMethod = "start", destroyMethod = "shutdownNow")
    Server workerGrpcServer(ObjectProvider<AgentWorkerServiceGrpc.AgentWorkerServiceImplBase> agent,
                            ObjectProvider<IndexWorkerServiceGrpc.IndexWorkerServiceImplBase> index,
                            @Value("${pams.worker.grpc.port}") int port,
                            @Value("${pams.agent.python.tls-cert}") File cert,
                            @Value("${pams.agent.python.tls-key}") File key,
                            @Value("${pams.worker.grpc.agent-token}") String agentToken,
                            @Value("${pams.worker.grpc.index-token}") String indexToken,
                            @Value("${pams.agent.python.token}") String httpToken,
                            @Value("${pams.compute.grpc.token}") String computeToken) throws Exception {
        var agentService = agent.getIfAvailable();
        var indexService = index.getIfAvailable();
        if (port <= 0 || port > 65535 || (agentService == null && indexService == null)) {
            throw new IllegalArgumentException("Configure a dedicated gRPC port and enable a worker service");
        }
        var builder = Grpc.newServerBuilderForPort(port, TlsServerCredentials.create(cert, key))
                .maxInboundMessageSize(8 * 1024 * 1024);
        if (agentService != null) builder.addService(authenticated(agentService, agentToken, indexToken, httpToken, computeToken));
        if (indexService != null) builder.addService(authenticated(indexService, indexToken, agentToken, httpToken, computeToken));
        return builder.build();
    }

    private static ServerServiceDefinition authenticated(BindableService service, String token, String other,
                                                          String httpToken, String computeToken) {
        if (!token.matches("[A-Za-z0-9_=-]{32,}") || token.equals(other)
                || token.equals(httpToken) || token.equals(computeToken)) {
            throw new IllegalArgumentException("Configure independent service tokens for Worker gRPC");
        }
        byte[] expected = ("Bearer " + token).getBytes(StandardCharsets.US_ASCII);
        return ServerInterceptors.intercept(service, new ServerInterceptor() {
            @Override
            public <I, O> ServerCall.Listener<I> interceptCall(ServerCall<I, O> call, Metadata headers,
                                                               ServerCallHandler<I, O> next) {
                var header = headers.get(AUTHORIZATION);
                if (header == null || !MessageDigest.isEqual(expected, header.getBytes(StandardCharsets.US_ASCII))) {
                    call.close(Status.UNAUTHENTICATED, new Metadata());
                    return new ServerCall.Listener<>() {};
                }
                return next.startCall(call, headers);
            }
        });
    }

    public static UUID uuid(String value) {
        UUID id = UUID.fromString(value);
        if (!id.toString().equals(value)) throw new IllegalArgumentException("Expected a canonical UUID");
        return id;
    }

    public static <T> void reply(StreamObserver<T> observer, Supplier<T> work) {
        T response;
        try {
            response = work.get();
        } catch (BizException ex) {
            Status status = switch (ex.getCode()) {
                case 400, 422 -> Status.INVALID_ARGUMENT;
                case 403 -> Status.PERMISSION_DENIED;
                case 404, 409 -> Status.FAILED_PRECONDITION;
                default -> Status.INTERNAL;
            };
            observer.onError(status.asRuntimeException());
            return;
        } catch (IllegalArgumentException ex) {
            observer.onError(Status.INVALID_ARGUMENT.asRuntimeException());
            return;
        } catch (AccessDeniedException ex) {
            observer.onError(Status.PERMISSION_DENIED.asRuntimeException());
            return;
        } catch (RuntimeException ex) {
            log.warn("Worker gRPC callback failed type={}", ex.getClass().getSimpleName());
            observer.onError(Status.INTERNAL.asRuntimeException());
            return;
        }
        observer.onNext(response);
        observer.onCompleted();
    }
}
