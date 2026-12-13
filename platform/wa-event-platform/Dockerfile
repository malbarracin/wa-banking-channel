# Build context: repositorio raíz (shared/contracts/events + platform/wa-event-platform)
# docker build -f platform/wa-event-platform/Dockerfile .
FROM eclipse-temurin:21-jdk-alpine AS builder
WORKDIR /build

COPY platform/wa-event-platform/mvnw platform/wa-event-platform/pom.xml ./platform/wa-event-platform/
COPY platform/wa-event-platform/.mvn ./platform/wa-event-platform/.mvn
COPY shared/contracts/events ./shared/contracts/events

WORKDIR /build/platform/wa-event-platform
# Normalizar CRLF del checkout en Windows para el shebang del wrapper
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B -q dependency:go-offline

COPY platform/wa-event-platform/src ./src
RUN ./mvnw -B -q package -DskipTests && \
    java -Djarmode=layertools -jar target/*.jar extract

# Runtime: solo JRE, sin privilegios
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S app && adduser -S app -G app
USER app
WORKDIR /app

COPY --from=builder /build/platform/wa-event-platform/dependencies/ ./
COPY --from=builder /build/platform/wa-event-platform/spring-boot-loader/ ./
COPY --from=builder /build/platform/wa-event-platform/snapshot-dependencies/ ./
COPY --from=builder /build/platform/wa-event-platform/application/ ./

ENV JAVA_OPTS="-XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -XX:+ExitOnOutOfMemoryError -XX:+UseG1GC"

EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=3s --start-period=60s --retries=3 \
    CMD wget -qO- http://localhost:8080/actuator/health || exit 1

ENTRYPOINT ["sh", "-c", "java $JAVA_OPTS org.springframework.boot.loader.launch.JarLauncher"]
