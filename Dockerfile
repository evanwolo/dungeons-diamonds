# syntax=docker/dockerfile:1

FROM maven:3.10.0-eclipse-temurin-27 AS build
WORKDIR /workspace

COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src
RUN mvn -B -DskipTests package

FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN apk --no-cache upgrade \
    && addgroup -S appgroup \
    && adduser -S appuser -G appgroup
COPY --from=build /workspace/target/*.jar /app/app.jar

USER appuser
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
