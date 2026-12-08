# syntax=docker/dockerfile:1.7
#
# Multi-stage build: compile with Maven, then copy Spring Boot's layered output onto a
# slim JRE image. Dependencies change less often than code, so they sit in a lower, cached layer.
# Tests are not run here; CI runs the full test suite before building the image.

# The official Maven image is used instead of ./mvnw: on Linux the wrapper downloads a .tar.gz
# and checks it against the .zip checksum pinned in maven-wrapper.properties, which fails.
FROM maven:3.10.0-eclipse-temurin-27 AS build
WORKDIR /workspace
COPY pom.xml ./
RUN --mount=type=cache,target=/root/.m2 mvn -B -q dependency:go-offline
COPY src/ src/
RUN --mount=type=cache,target=/root/.m2 mvn -B -q package -DskipTests \
 && java -Djarmode=tools -jar target/ordermanagement.jar extract --layers --launcher --destination target/extracted

FROM eclipse-temurin:21-jre
LABEL org.opencontainers.image.title="ordermanagement" \
      org.opencontainers.image.description="Order and checkout service for the ecommerce platform" \
      org.opencontainers.image.source="https://github.com/Harsha2000-Developer/ordermanagement"
RUN groupadd --system --gid 10001 app && useradd --system --uid 10001 --gid app --no-create-home app
WORKDIR /app
COPY --from=build --chown=app:app /workspace/target/extracted/dependencies/ ./
COPY --from=build --chown=app:app /workspace/target/extracted/spring-boot-loader/ ./
COPY --from=build --chown=app:app /workspace/target/extracted/snapshot-dependencies/ ./
COPY --from=build --chown=app:app /workspace/target/extracted/application/ ./
USER 10001
ENV PORT=8080 \
    MANAGEMENT_PORT=8081 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.security.egd=file:/dev/./urandom"
EXPOSE 8080 8081
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
