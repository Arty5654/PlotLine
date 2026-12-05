# ---- Build stage ----
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml .
COPY src ./src
RUN mvn -q -DskipTests package

# ---- Runtime stage ----
# just the Java runtime (no compiler or JDK tools), and the server runs as an ordinary user, not root
FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin plotline
WORKDIR /app
COPY --from=build /workspace/target/backend-*.jar /app/app.jar
USER plotline
EXPOSE 8080
ENTRYPOINT ["java","-jar","/app/app.jar"]
