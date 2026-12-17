# syntax=docker/dockerfile:1.6@sha256:ac85f380a63b13dfcefa89046420e1781752bab202122f8f50032edf31be0021
FROM maven:3-eclipse-temurin-17@sha256:0d328fa6843bb26b60cf44d69833f241ffe96218fb29fa19df7a6603863eaae7 AS builder

WORKDIR /src
COPY --link pom.xml .

WORKDIR /src/test-coverage
COPY --link ./test-coverage/pom.xml .

WORKDIR /src/apps
COPY --link ./apps/pom.xml .

WORKDIR /src/apps/institution-send-mail-scheduler
COPY --link ./apps/institution-send-mail-scheduler/pom.xml .
COPY ./apps/institution-send-mail-scheduler/src/main/ ./src/main/

RUN echo "<settings>\n" \
         "<servers>\n" \
         "<server>\n" \
         "<id>\${repositoryId}</id>\n" \
         "<username>\${repoLogin}</username>\n" \
         "<password>\${repoPwd}</password>\n" \
         "</server>\n" \
         "</servers>\n" \
         "</settings>\n" > settings.xml

ARG REPO_SELFCARE

RUN --mount=type=cache,target=/root/.m2/repository --mount=type=secret,id=repo_username --mount=type=secret,id=repo_password mvn --global-settings settings.xml --projects :institution-send-mail-scheduler -DrepositoryId=${REPO_SELFCARE} -DrepoLogin="$(cat /run/secrets/repo_username)" -DrepoPwd="$(cat /run/secrets/repo_password)" --also-make clean package -DskipTests

FROM eclipse-temurin:17@sha256:d838da85ec7aa8fd72b613e30b5f7629d8f5ac70a4264d45735a8a2ed9af447c AS runtime

ENV LANG='en_US.UTF-8' LANGUAGE='en_US:en'
ENV JAVA_OPTIONS="-Dquarkus.http.host=0.0.0.0 -Djava.util.logging.manager=org.jboss.logmanager.LogManager"

WORKDIR /app

COPY --from=builder /src/apps/institution-send-mail-scheduler/target/quarkus-app/lib/ ./lib/
COPY --from=builder /src/apps/institution-send-mail-scheduler/target/quarkus-app/*.jar ./
COPY --from=builder /src/apps/institution-send-mail-scheduler/target/quarkus-app/app/ ./app/
COPY --from=builder /src/apps/institution-send-mail-scheduler/target/quarkus-app/quarkus/ ./quarkus/

ADD https://github.com/microsoft/ApplicationInsights-Java/releases/download/3.7.8/applicationinsights-agent-3.7.8.jar ./applicationinsights-agent.jar
RUN chmod 755 ./applicationinsights-agent.jar

EXPOSE 8080
USER 1001

ENTRYPOINT ["bash", "-c", "java $JAVA_OPTIONS -jar /app/quarkus-run.jar"]
