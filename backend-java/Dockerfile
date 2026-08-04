FROM eclipse-temurin:21-jdk

WORKDIR /app

# Maven deps in their own layer so a source-only change doesn't force a
# full dependency re-download on every build.
COPY mvnw pom.xml ./
COPY .mvn .mvn
# mvnw is authored on Windows, which doesn't track the executable bit, so
# the copied file lands here non-executable and the build would fail with
# "Permission denied".
RUN chmod +x mvnw
RUN ./mvnw -q dependency:go-offline

COPY src src
RUN ./mvnw -q package -DskipTests

# Playwright needs both the Chromium binary (for the URL-ingestion SPA
# fallback) and its OS-level shared libraries (libnss3, libatk, etc.) -
# install-deps handles the latter, install handles the former. This uses
# the same dependency jars Maven already resolved via a classpath file,
# since the packaged Spring Boot jar's nested BOOT-INF/lib layout isn't
# directly usable with `java -cp`.
RUN ./mvnw -q dependency:build-classpath -Dmdep.outputFile=/tmp/cp.txt && \
    java -cp "target/classes:$(cat /tmp/cp.txt)" com.microsoft.playwright.CLI install-deps chromium && \
    java -cp "target/classes:$(cat /tmp/cp.txt)" com.microsoft.playwright.CLI install chromium

# Playwright.create() otherwise downloads *every* browser it supports on
# first run - Firefox and WebKit included - even though only Chromium is
# ever launched. Observed locally as a ~50s startup and several hundred MB
# of downloads. Chromium is already installed above, so opt out.
ENV PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1

EXPOSE 8080

CMD ["java", "-jar", "target/backend-0.0.1-SNAPSHOT.jar"]
