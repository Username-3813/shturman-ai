# syntax=docker/dockerfile:1.7

# ============================================================================
# Stage 1 — build with Maven on Eclipse Temurin JDK 21
# ============================================================================
FROM maven:3.9-eclipse-temurin-21 AS builder

WORKDIR /build

# 1. Кешируем зависимости — слой пересобирается только при изменении pom.xml
COPY pom.xml .
RUN mvn -B -q dependency:go-offline

# 2. Копируем исходники и собираем fat-jar (пропускаем тесты для скорости)
COPY src ./src
RUN mvn -B -q clean package -DskipTests

# 3. Достаём имя fat-jar в ARG, чтобы второй стейдж не зависел от версии
RUN cp target/*.jar /build/app.jar

# ============================================================================
# Stage 2 — минимальный runtime на JRE 21
# ============================================================================
FROM eclipse-temurin:21-jre-jammy

# tini — корректная обработка сигналов (SIGTERM для graceful shutdown Spring)
RUN apt-get update \
    && apt-get install -y --no-install-recommends tini curl \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app

# Копируем собранный fat-jar
COPY --from=builder /build/app.jar app.jar

# Каталог для PDF-экспортов (примонтируется volume в docker-compose)
RUN mkdir -p /app/exports && chown 1000:1000 /app /app/exports

USER 1000:1000

# HTTP
EXPOSE 8080

# Активный профиль задаётся через SPRING_PROFILES_ACTIVE (default = prod)
ENV SPRING_PROFILES_ACTIVE=prod \
    JAVA_OPTS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"

ENTRYPOINT ["tini", "--", "sh", "-c", "exec java $JAVA_OPTS -Djdk.httpclient.redirects.retrylimit=1 -Djdk.httpclient.disableRetryConnect=true -Djdk.httpclient.enableAllMethodRetry=false -jar app.jar"]
