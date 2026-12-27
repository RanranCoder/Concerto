# ---- 构建阶段：Maven 打包 ----
FROM maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320 AS build
WORKDIR /app/pams-backend
COPY pams-backend/pom.xml .
RUN mvn -q -B dependency:go-offline
COPY contracts/proto /app/contracts/proto
COPY pams-ai/concerto_ai/local_runtime.py pams-ai/concerto_ai/knowledge_core.py pams-ai/concerto_ai/inference_policy.py /app/pams-ai/concerto_ai/
COPY pams-backend/src ./src
RUN mvn -q -B package -DskipTests

# ---- 运行阶段：JRE 21 ----
FROM eclipse-temurin:21-jre@sha256:6685f53f44eb3e4878625c6995e05384066e9d400df2eb18fcc7888740492ec7 AS word-runtime
RUN apt-get update \
    && apt-get install -y --no-install-recommends python3 curl libreoffice-writer poppler-utils fonts-noto-cjk util-linux \
    && rm -rf /var/lib/apt/lists/*
COPY --chmod=755 pams-backend/word-check.sh /usr/local/bin/concerto-word-check
ENV TZ=Asia/Shanghai \
    PAMS_AGENT_WORD_RENDERER=/usr/bin/soffice \
    PAMS_AGENT_WORD_PDF_TEXT=/usr/bin/pdftotext \
    PAMS_AGENT_WORD_RUNNER=/usr/local/bin/concerto-word-check

FROM word-runtime AS runtime
WORKDIR /app
COPY --from=build /app/pams-backend/target/*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "app.jar"]
