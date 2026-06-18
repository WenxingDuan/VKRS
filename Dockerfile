FROM eclipse-temurin:21-jre

WORKDIR /app

ENV VKRS_SERVER_PORT=8080
ENV VKRS_DATA_DIR=/data
ENV VKRS_LIBRARY_ROOT=/music

COPY server/build/libs/*.jar /app/vkrs.jar

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/vkrs.jar"]
