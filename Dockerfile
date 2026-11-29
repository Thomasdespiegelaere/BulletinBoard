# =============================================================================
# Stage 1: Build-fase (JDK) - compileert alle Java-bronbestanden naar /app/out
# =============================================================================
FROM eclipse-temurin:21-jdk AS builder

WORKDIR /app

COPY src ./src

RUN mkdir -p out && javac -d out $(find src -name "*.java")

# =============================================================================
# Stage 2: Runtime-fase (JRE) - kleiner image zonder compiler of .java-code
# =============================================================================
FROM eclipse-temurin:21-jre

WORKDIR /app

COPY --from=builder /app/out ./out
