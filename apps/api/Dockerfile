# check=skip=SecretsUsedInArgOrEnv
# (The only "secret" is the dummy database password of the AOT training run below.)
#
# The API's image: a jlink runtime on distroless, with a Java AOT cache, for linux/amd64.
# Build:  docker buildx build --platform linux/amd64 --build-arg GIT_COMMIT=abc1234 -t timeledger-api .
# The measurements behind these choices are in docs/project-notes.md (phase A1b).

# --- The Maven Wrapper's download (the Maven zip) ------------------------------------------------
# Empty here: mvnw downloads Maven itself. CI passes its cached copy instead
# (--build-context mvnw-dists=~/.m2/wrapper/dists), because a fresh runner's BuildKit cache is
# empty and repo.maven.apache.org sometimes fails or answers 429.
FROM scratch AS mvnw-dists

# --- The Maven repository (the dependencies and plugins) -----------------------------------------
# Empty here too: Maven downloads them. CI passes the repository its backend job saved
# (--build-context maven-repo=~/.m2/repository), for the same reason as above (A9).
FROM scratch AS maven-repo

# --- Build: compile and package (the tests run in CI's backend job, not here) -------------------
FROM eclipse-temurin:25.0.5.1_2-jdk-noble@sha256:4b8048a40721206a8880e8cd3a6a699fb3d94be4afb5c8ff587bbd8b303149a1 AS build
WORKDIR /build
# mvnw needs unzip: without it, it downloads the .tar.gz, and the .zip's checksum fails.
RUN apt-get update \
 && apt-get install -y --no-install-recommends unzip \
 && rm -rf /var/lib/apt/lists/*
COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 \
    --mount=type=bind,from=mvnw-dists,target=/mvnw-dists \
    --mount=type=bind,from=maven-repo,target=/maven-repo \
    mkdir -p /root/.m2/wrapper/dists /root/.m2/repository \
 && cp -a --update=none /mvnw-dists/. /root/.m2/wrapper/dists/ \
 && cp -a --update=none /maven-repo/. /root/.m2/repository/ \
 && ./mvnw --batch-mode --quiet dependency:go-offline
COPY src/ src/
# There is no .git folder in the build context: the commit comes as a build argument and becomes
# git.properties, which /api/version reads.
ARG GIT_COMMIT=""
RUN if [ -n "$GIT_COMMIT" ]; then \
      printf 'git.commit.id.abbrev=%s\n' "$GIT_COMMIT" > src/main/resources/git.properties; \
    fi
# The jar is extracted (app.jar + lib/): the AOT cache does not work with a nested "fat" jar.
RUN --mount=type=cache,target=/root/.m2 ./mvnw --batch-mode --quiet -DskipTests package \
 && java -Djarmode=tools -jar target/timeledger-api-*[0-9].jar \
      extract --destination /extracted --application-filename app.jar

# --- A small Java runtime with only the modules the app uses ------------------------------------
# The list comes from jdeps; the smoke test (TLS to PostgreSQL included) proves it is enough.
# No jdk.localedata: the API formats with Locale.ROOT only (see apps/api/README.md).
FROM eclipse-temurin:25.0.5.1_2-jdk-noble@sha256:4b8048a40721206a8880e8cd3a6a699fb3d94be4afb5c8ff587bbd8b303149a1 AS jre
RUN jlink \
      --add-modules java.base,java.compiler,java.desktop,java.instrument,java.naming,java.net.http,java.prefs,java.rmi,java.scripting,java.security.jgss,java.sql,jdk.jfr,jdk.management,jdk.unsupported \
      --strip-debug --no-man-pages --no-header-files \
      --output /jre

# --- The runtime: distroless (glibc, CA certificates, no shell, no package manager) -------------
FROM gcr.io/distroless/base-debian13:nonroot@sha256:90ec1ffea069bc956aefca8e868eaf22db7126950e25fc63913c07a5c518ec75 AS app
COPY --from=jre /jre /opt/java/openjdk
WORKDIR /app
COPY --from=build /extracted/ /app/
# Every JVM option lives here, in one place, so that the AOT training run below and the real run
# use exactly the same ones. The AOT cache is valid only with the same garbage collector:
# - SerialGC is set explicitly. Without it, the JVM picks G1 on the build machine (many CPUs) and
#   SerialGC in a pod with less than 2 CPUs, and the cache would be ignored with only a warning.
# - Replacing JDK_JAVA_OPTIONS with another GC makes the cache unusable: the app still starts,
#   but about twice as slowly.
# - JVM warnings go to stderr, so stdout carries only the app's JSON log lines.
ENV JDK_JAVA_OPTIONS="-XX:+UseSerialGC -XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -Djava.io.tmpdir=/tmp -Duser.home=/tmp -Xlog:disable -Xlog:all=warning:stderr"

# --- AOT training run: start the app once, without a database, and record what it loads ---------
FROM app AS aot
ENV TIMELEDGER_DB_HOST=training.invalid \
    TIMELEDGER_DB_NAME=training \
    TIMELEDGER_DB_USER=training \
    TIMELEDGER_DB_PASSWORD=training \
    TIMELEDGER_AUTH_ISSUER=https://training.invalid/realms/training \
    TIMELEDGER_AUTH_JWKS_URI=https://training.invalid/certs \
    TIMELEDGER_AUTH_CLIENT_ID=training
RUN ["/opt/java/openjdk/bin/java", "-XX:AOTCacheOutput=/app/app.aot", "-Dspring.context.exit=onRefresh", "-jar", "/app/app.jar"]

# --- The final image -----------------------------------------------------------------------------
FROM app
ARG GIT_COMMIT=""
LABEL org.opencontainers.image.title="timeledger-api" \
      org.opencontainers.image.source="https://github.com/SziNo/timeledger" \
      org.opencontainers.image.licenses="MIT" \
      org.opencontainers.image.revision="${GIT_COMMIT}"
COPY --from=aot /app/app.aot /app/app.aot
USER 10001:10001
EXPOSE 8080 8081
# Exec form: java is PID 1 and gets SIGTERM directly (graceful shutdown).
ENTRYPOINT ["/opt/java/openjdk/bin/java", "-XX:AOTCache=/app/app.aot", "-jar", "/app/app.jar"]
CMD ["api"]
