package com.pams.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Duration;

@Slf4j
public class PythonComputeTransport {
    private final URI base;
    private final String token;
    private final HttpClient http;
    private final int maxResponse;
    private final ObjectMapper json = new ObjectMapper();

    public PythonComputeTransport(URI base, String token, String ca, String route, int maxResponse) throws Exception {
        if (!"https".equals(base.getScheme()) || base.getHost() == null
                || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
                || !route.equals(base.getPath()) || !token.matches("[A-Za-z0-9_=-]{32,}")) {
            throw new IllegalArgumentException("Configure the dedicated HTTPS computation endpoint and token");
        }
        this.base = base;
        this.token = token;
        this.maxResponse = maxResponse;
        var trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        try (var input = Files.newInputStream(Path.of(ca))) {
            int index = 0;
            for (var cert : CertificateFactory.getInstance("X.509").generateCertificates(input)) {
                trust.setCertificateEntry("knowledge-" + index++, cert);
            }
            if (index == 0) throw new IllegalArgumentException("Knowledge computation CA bundle is empty");
        }
        var managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        var ssl = SSLContext.getInstance("TLS");
        ssl.init(null, managers.getTrustManagers(), null);
        http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).sslContext(ssl).build();
    }

    public <T> T compute(String path, Object request, TypeReference<T> response) {
        try {
            var message = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(2))
                    .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(request))).build();
            var result = http.send(message, HttpResponse.BodyHandlers.ofByteArray());
            if (result.statusCode() == 200 && result.body().length <= maxResponse) {
                return json.readValue(result.body(), response);
            }
            log.warn("Python compute failed operation={} status={}", path, result.statusCode());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (java.io.IOException ex) {
            log.warn("Python compute unavailable operation={} error={}", path, ex.getClass().getSimpleName());
        }
        return null;
    }

}
