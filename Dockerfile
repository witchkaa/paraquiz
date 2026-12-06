# syntax=docker/dockerfile:1
# One image: the Spring Boot server (Java 25) serving the built web app, the API and /ws (NFR-7).
#   docker build -t paraquiz .        docker run -p 3000:3000 -v paraquiz-data:/data paraquiz

# ---- 1. web client ---------------------------------------------------------------------------------------------------
FROM node:26-alpine AS web
WORKDIR /app
COPY package.json package-lock.json tsconfig.base.json ./
COPY packages/shared/package.json packages/shared/
COPY apps/web/package.json apps/web/
RUN npm ci --no-audit --no-fund
COPY packages/shared packages/shared
COPY apps/web apps/web
RUN npm run build -w @paraquiz/web

# ---- 2. server jar (with the web build inside, see server/build.gradle.kts processResources) --------------------------
FROM eclipse-temurin:25-jdk AS server
WORKDIR /src
COPY gradlew settings.gradle.kts ./
COPY gradle gradle
COPY server/build.gradle.kts server/
# dependencies in their own layer: source changes do not re-download them
RUN ./gradlew -p server dependencies --no-daemon -q > /dev/null
COPY contract contract
COPY server/src server/src
COPY --from=web /app/apps/web/dist apps/web/dist
RUN ./gradlew -p server bootJar -x test --no-daemon

# ---- 3. runtime ------------------------------------------------------------------------------------------------------
FROM eclipse-temurin:25-jre-alpine
RUN addgroup -S paraquiz && adduser -S -G paraquiz paraquiz \
    && mkdir -p /data/quizzes && chown -R paraquiz:paraquiz /data
ENV PORT=3000 DATA_DIR=/data/quizzes
WORKDIR /app
COPY --from=server /src/server/build/libs/paraquiz-server.jar app.jar
USER paraquiz
VOLUME ["/data"]
EXPOSE 3000
HEALTHCHECK --interval=10s --timeout=3s --start-period=40s --retries=3 \
    CMD wget -qO- http://127.0.0.1:3000/api/health || exit 1
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
