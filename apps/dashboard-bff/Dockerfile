FROM maven:3-eclipse-temurin-17@sha256:0d328fa6843bb26b60cf44d69833f241ffe96218fb29fa19df7a6603863eaae7 AS builder

WORKDIR /src
COPY --link ./pom.xml .

WORKDIR /src/libs
COPY --link ./libs/ .

WORKDIR /src/test-coverage
COPY --link ./test-coverage/pom.xml .

WORKDIR /src/apps
COPY --link ./apps/pom.xml .

WORKDIR /src/apps/dashboard-bff
COPY --link ./apps/dashboard-bff/pom.xml .
COPY ./apps/dashboard-bff/src/main/ ./src/main/
COPY ./apps/dashboard-bff/docs/ ./docs/

WORKDIR /src

RUN echo "<settings>\n" \
         "<servers>\n" \
         "<server>\n" \
         "<id>\${repositoryOnboarding}</id>\n" \
         "<username>\${repoLogin}</username>\n" \
         "<password>\${repoPwd}</password>\n" \
         "</server>\n" \
         "</servers>\n" \
         "</settings>\n" > settings.xml

ARG REPO_SELFCARE

RUN --mount=type=cache,target=/root/.m2/repository --mount=type=secret,id=repo_username --mount=type=secret,id=repo_password mvn --global-settings settings.xml -DrepositoryOnboarding=${REPO_SELFCARE} -DrepoLogin="$(cat /run/secrets/repo_username)" -DrepoPwd="$(cat /run/secrets/repo_password)" clean package -DskipTests

FROM eclipse-temurin:17@sha256:d838da85ec7aa8fd72b613e30b5f7629d8f5ac70a4264d45735a8a2ed9af447c AS runtime

ENV LANG='en_US.UTF-8' LANGUAGE='en_US:en'

WORKDIR /app

COPY --from=builder /src/apps/dashboard-bff/target/*.jar ./app.jar

ADD https://github.com/microsoft/ApplicationInsights-Java/releases/download/3.7.8/applicationinsights-agent-3.7.8.jar ./applicationinsights-agent.jar
RUN chmod 755 ./applicationinsights-agent.jar

EXPOSE 8080
USER 1001

ENTRYPOINT ["java", "-jar", "app.jar"]
