FROM maven:3-eclipse-temurin-17@sha256:6ca4f2d4c7a8affa4a7cdec526dd2aa5d433ddd63f8ed3337a543408136b174e AS builder

WORKDIR /src

COPY --link ./apps/onboarding-bff/pom.xml ./apps/onboarding-bff/pom.xml
COPY --link ./apps/onboarding-bff/connector-api ./apps/onboarding-bff/connector-api
COPY --link ./apps/onboarding-bff/connector ./apps/onboarding-bff/connector
COPY --link ./apps/onboarding-bff/core ./apps/onboarding-bff/core
COPY --link ./apps/onboarding-bff/web ./apps/onboarding-bff/web
COPY --link ./apps/onboarding-bff/app ./apps/onboarding-bff/app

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

# Credentials come from BuildKit secrets so they do not invalidate this layer's cache
RUN --mount=type=secret,id=repo_username --mount=type=secret,id=repo_password \
    --mount=type=cache,target=/root/.m2/repository \
    mvn --global-settings settings.xml -f apps/onboarding-bff/pom.xml -pl app -am \
    -DrepositoryId=${REPO_SELFCARE} -DrepoLogin="$(cat /run/secrets/repo_username)" -DrepoPwd="$(cat /run/secrets/repo_password)" \
    clean package -DskipTests

FROM openjdk:17-jdk@sha256:528707081fdb9562eb819128a9f85ae7fe000e2fbaeaf9f87662e7b3f38cb7d8 AS runtime

ENV LANG='en_US.UTF-8' LANGUAGE='en_US:en'

WORKDIR /app

COPY --from=builder /src/apps/onboarding-bff/target/*.jar ./app.jar

ADD https://github.com/microsoft/ApplicationInsights-Java/releases/download/3.7.8/applicationinsights-agent-3.7.8.jar ./applicationinsights-agent.jar
RUN chmod 755 ./applicationinsights-agent.jar

EXPOSE 8080
USER 1001

ENTRYPOINT ["java", "-jar", "app.jar"]
