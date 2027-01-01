FROM eclipse-temurin:17-jdk-alpine AS build
WORKDIR /src
COPY gradlew build.gradle settings.gradle ./
COPY gradle ./gradle
RUN ./gradlew --no-daemon --version > /dev/null
COPY src ./src
RUN ./gradlew --no-daemon -q jar

FROM eclipse-temurin:17-jre-alpine
RUN apk add --no-cache ffmpeg
COPY --from=build /src/build/libs/sagetv-iptv-encoder.jar /app/sagetv-iptv-encoder.jar
COPY docker/entrypoint.sh /app/entrypoint.sh
RUN chmod +x /app/entrypoint.sh && mkdir -p /var/tv /state
ENV PORTS=9010,9011 HTTP_PORT=9080 BIND=0.0.0.0 RECORDING_DIR=/var/tv STATE_DIR=/state \
    M3U= XMLTV= URL_TEMPLATE= MAPPINGS= FIRST_CHANNEL=1 MAX_HEIGHT=1080 AUDIO=copy REFRESH_HOURS=6 USER_AGENT=
EXPOSE 9010 9011 9080
VOLUME ["/var/tv", "/state"]
ENTRYPOINT ["/app/entrypoint.sh"]
