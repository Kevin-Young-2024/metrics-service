FROM eclipse-temurin:17-jre

WORKDIR /app
COPY target/metrics-service-0.1.0.jar app.jar

# 数据落在 /app/data，compose 里挂出来，容器重建不丢
RUN mkdir -p /app/data
VOLUME ["/app/data"]

EXPOSE 8080
ENTRYPOINT ["java", "-Dfile.encoding=UTF-8", "-jar", "/app/app.jar"]
