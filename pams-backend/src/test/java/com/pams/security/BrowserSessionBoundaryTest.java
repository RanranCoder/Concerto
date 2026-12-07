package com.pams.security;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "PAMS_CORS_ORIGINS=https://allowed.example",
        "PAMS_TRUST_PROXY_HEADERS=true",
        "PAMS_COOKIE_SECURE=false"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class BrowserSessionBoundaryTest {
    @Autowired MockMvc mvc;

    @Test
    void protectedPreflightRequiresExactOriginBeforeAuthentication() throws Exception {
        mvc.perform(options("/api/auth/me")
                        .header(HttpHeaders.ORIGIN, "https://allowed.example")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                        .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, HttpHeaders.AUTHORIZATION))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "https://allowed.example"));
        for (String origin : new String[]{"https://other.allowed.example", "http://allowed.example", "null"}) {
            mvc.perform(options("/api/auth/me")
                            .header(HttpHeaders.ORIGIN, origin)
                            .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET"))
                    .andExpect(status().isForbidden())
                    .andExpect(header().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        }
    }

    @Test
    void trustedIngressPreservesSameOriginHttpsAndSecureCookies() throws Exception {
        mvc.perform(post("http://app.example:8443/api/auth/login")
                        .header(HttpHeaders.ORIGIN, "https://app.example:8443")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "app.example:8443")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"zhuren\",\"password\":\"123456\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE,
                        allOf(containsString("; Secure"), containsString("HttpOnly"), containsString("SameSite=Lax"))));
        mvc.perform(post("http://app.example:8443/api/auth/logout")
                        .header(HttpHeaders.ORIGIN, "https://app.example:8443")
                        .header("X-Forwarded-Proto", "https")
                        .header("X-Forwarded-Host", "app.example:8443"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE,
                        allOf(containsString("; Secure"), containsString("Max-Age=0"))));
    }

    @Test
    void trustedIngressSeparatesClientAddressesOnTheSameProxy() throws Exception {
        for (int i = 0; i < 5; i++) {
            loginFrom("192.0.2.40", "incorrect").andExpect(jsonPath("$.code").value(1001));
        }
        loginFrom("192.0.2.40", "123456").andExpect(jsonPath("$.code").value(1003));
        loginFrom("192.0.2.41", "123456").andExpect(status().isOk());
    }

    private ResultActions loginFrom(String clientIp, String password) throws Exception {
        return mvc.perform(post("/api/auth/login")
                .header("X-Forwarded-For", clientIp + ", 127.0.0.1")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"username":"zhuren","password":"%s"}
                        """.formatted(password)));
    }

    @Test
    void sockJsAcceptsTheSameOriginsAsRest() throws Exception {
        mvc.perform(get("/ws/info").header(HttpHeaders.ORIGIN, "https://allowed.example"))
                .andExpect(status().isOk());
        mvc.perform(get("/ws/info").header(HttpHeaders.ORIGIN, "https://other.allowed.example"))
                .andExpect(status().isForbidden());
    }
}
