# ---- Build stage: compile and package the application ----
# Dependabot should pin and update the eclipse-temurin 21 image digests.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /app
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q package -DskipTests

# ---- Run stage: a small image with only the JRE and the jar ----
FROM eclipse-temurin:21-jre
WORKDIR /app
# pg_dump for optional scheduled backups; increases the runtime image size.
RUN apt-get update && apt-get install -y --no-install-recommends postgresql-client && rm -rf /var/lib/apt/lists/*
RUN useradd --system --create-home depotly && mkdir -p /app/uploads && chown depotly /app/uploads
COPY --from=build /app/target/*.jar app.jar
USER depotly
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-XX:+ExitOnOutOfMemoryError", "-jar", "/app/app.jar"]
