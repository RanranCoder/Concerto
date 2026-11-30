package com.pams.module.agent.python;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.http11.Http11NioProtocol;
import org.apache.tomcat.util.net.SSLHostConfig;
import org.apache.tomcat.util.net.SSLHostConfigCertificate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.Ordered;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;

@Configuration(proxyBeanMethods = false)
@Profile("postgresql & !postgresql-candidate")
@ConditionalOnExpression("${pams.agent.python.enabled:false} || ${pams.agent.kb.python.enabled:false}")
class PythonWorkerTransport {
    static final String ROUTE = "/internal/agent-python/";

    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> pythonWorkerConnector(
            @Value("${pams.agent.python.tls-port:8444}") int port,
            @Value("${pams.agent.python.tls-cert:}") String cert,
            @Value("${pams.agent.python.tls-key:}") String key) {
        if (port <= 0 || !Files.isReadable(Path.of(cert)) || !Files.isRegularFile(Path.of(cert))
                || !Files.isReadable(Path.of(key)) || !Files.isRegularFile(Path.of(key))) {
            throw new IllegalStateException("Python worker transport requires a dedicated TLS port and certificate/key files");
        }
        return factory -> {
            var connector = new Connector(Http11NioProtocol.class.getName());
            connector.setPort(port);
            connector.setScheme("https");
            connector.setSecure(true);
            var protocol = (Http11NioProtocol) connector.getProtocolHandler();
            protocol.setSSLEnabled(true);
            var tls = new SSLHostConfig();
            tls.setProtocols("TLSv1.2+TLSv1.3");
            var certificate = new SSLHostConfigCertificate(tls, SSLHostConfigCertificate.Type.UNDEFINED);
            certificate.setCertificateFile(Path.of(cert).toAbsolutePath().toString());
            certificate.setCertificateKeyFile(Path.of(key).toAbsolutePath().toString());
            tls.addCertificate(certificate);
            protocol.addSslHostConfig(tls);
            factory.addAdditionalConnectors(connector);
        };
    }

    @Bean
    FilterRegistrationBean<OncePerRequestFilter> pythonWorkerAuthentication(
            @Value("${pams.agent.python.tls-port:8444}") int port,
            @Value("${pams.agent.python.token:}") String token) {
        if (token.length() < 32 || !token.matches("[A-Za-z0-9_=-]+"))
            throw new IllegalStateException("Configure an independent Python worker service token");
        byte[] expected = ("Bearer " + token).getBytes(StandardCharsets.UTF_8);
        var registration = new FilterRegistrationBean<OncePerRequestFilter>(new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                boolean workerPath = request.getRequestURI().startsWith(ROUTE);
                boolean workerPort = request.getLocalPort() == port && request.isSecure();
                if (workerPath != workerPort) {
                    response.setStatus(404);
                    return;
                }
                if (workerPort) {
                    String header = request.getHeader("Authorization");
                    if (header == null || !MessageDigest.isEqual(expected, header.getBytes(StandardCharsets.UTF_8))) {
                        response.setStatus(401);
                        return;
                    }
                    response.setHeader("Cache-Control", "no-store");
                }
                chain.doFilter(request, response);
            }
        });
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }
}
