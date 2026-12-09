FROM maven:3.9-eclipse-temurin-17 AS build
WORKDIR /build
COPY pom.xml .
COPY src ./src
RUN mvn --batch-mode --no-transfer-progress -DskipTests package

FROM eclipse-temurin:17-jre-jammy
WORKDIR /app
COPY --from=build /build/target/campusai-backend-*.jar campusai.jar
COPY deploy/supabase-ca.crt ./supabase-ca.crt
ENV CAMPUSAI_ADDRESS=0.0.0.0 CAMPUSAI_PUBLIC_DEMO=true
USER 10001:10001
ENTRYPOINT ["java", "-XX:+UseSerialGC", "-XX:MaxRAMPercentage=55", "-jar", "/app/campusai.jar"]
