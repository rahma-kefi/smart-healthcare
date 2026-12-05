# --- Étape 1 : compilation Maven (Java 17) ---
FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /src
COPY . .
RUN mvn -q -pl rest-service -am package -DskipTests
# --- Étape 2 : image d'exécution légère ---
FROM eclipse-temurin:17-jre
COPY --from=build /src/rest-service/target/rest-service-1.0.0.jar /app.jar
EXPOSE 8082
# --add-opens : requis par JAX-WS sous Java 17 (inoffensif pour les autres modules)
ENTRYPOINT ["java","--add-opens","java.base/java.lang=ALL-UNNAMED","-jar","/app.jar"]
