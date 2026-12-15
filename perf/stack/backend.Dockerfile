# syntax=docker/dockerfile:1
# Ảnh backend cho stack đo thi360-perf, không phải cấu hình triển khai. Build từ gốc repo.
ARG BASE_REGISTRY=mirror.gcr.io/library/
FROM ${BASE_REGISTRY}maven:3.10.2-eclipse-temurin-21-noble AS build
WORKDIR /build
COPY backend/pom.xml ./
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -ntp dependency:go-offline
COPY backend/src ./src
RUN --mount=type=cache,target=/root/.m2 mvn -q -B -ntp -DskipTests package \
 && cp target/*.jar /build/app.jar

# Bản JRE đầy đủ module (có jdk.httpserver cho cổng số đo THI360_METRICS_PORT).
FROM ${BASE_REGISTRY}eclipse-temurin:21.0.13.1_2-jre-noble
WORKDIR /app
COPY --from=build /build/app.jar app.jar
EXPOSE 8080 9464
ENTRYPOINT ["java", "-jar", "app.jar"]
