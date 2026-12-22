# Build: docker build -t craftphone-backend ./backend
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY . .
RUN ./gradlew bootJar --no-daemon -q

FROM eclipse-temurin:21-jre
RUN useradd --system --uid 10001 craftphone
WORKDIR /app
COPY --from=build /src/build/libs/craftphone-backend.jar app.jar
USER craftphone
EXPOSE 8080
# No curl/wget needed: bash's /dev/tcp makes the one HTTP request.
HEALTHCHECK --interval=30s --timeout=5s CMD ["bash", "-c", "exec 3<>/dev/tcp/127.0.0.1/8080 && printf 'GET /actuator/health/readiness HTTP/1.0\\r\\nHost: localhost\\r\\n\\r\\n' >&3 && grep -q '\"status\":\"UP\"' <&3"]
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
