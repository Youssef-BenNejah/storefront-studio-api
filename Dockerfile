# Stage 1 - Build
FROM maven:3.9.9-eclipse-temurin-21-alpine AS build
WORKDIR /app
COPY pom.xml .
RUN mvn dependency:go-offline -B
COPY src ./src
RUN mvn package -DskipTests -B

# Stage 2 - Runtime
FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S appgroup && adduser -S appuser -G appgroup
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
# uploaded images: the volume mounted here must belong to the user the app runs as
RUN mkdir -p data/media && chown -R appuser:appgroup data
USER appuser
EXPOSE ${APP_PORT}
ENTRYPOINT ["java", "-jar", "app.jar"]
