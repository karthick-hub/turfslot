# ---- build stage: full JDK + Maven, thrown away afterwards ----
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
# Download dependencies in their own layer: only re-runs when pom.xml changes
RUN chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q package -DskipTests

# ---- run stage: small JRE image, no build tools, non-root user ----
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 1001 turfslot
WORKDIR /app
COPY --from=build /src/target/turfslot-*.jar app.jar
USER turfslot
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
