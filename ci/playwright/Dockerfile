FROM node:24-bookworm-slim@sha256:8e12e31d005d7c14673383bdc64449a483168ec397230792c493fce5c28013e8 AS node
FROM eclipse-temurin:27-jdk-resolute@sha256:3fffb48f2995d5dd7f4f338c3bee4e324c19f6ed6cfdc824a83165ca41dac97c

COPY --from=node /usr/local/bin/node /usr/local/bin/node
COPY --from=node /usr/local/lib/node_modules /usr/local/lib/node_modules
RUN ln -s ../lib/node_modules/npm/bin/npm-cli.js /usr/local/bin/npm \
    && ln -s ../lib/node_modules/npm/bin/npx-cli.js /usr/local/bin/npx

# Supplied from the Java dependency in build.gradle by the image workflow.
ARG PLAYWRIGHT_VERSION
ENV ZALAVA_CI_PLAYWRIGHT_VERSION=${PLAYWRIGHT_VERSION} \
    PLAYWRIGHT_BROWSERS_PATH=/ms-playwright \
    PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1
RUN test -n "$PLAYWRIGHT_VERSION" \
    && apt-get update \
    && apt-get install -y --no-install-recommends git unzip python3 \
    && npx --yes "playwright@${PLAYWRIGHT_VERSION}" install --with-deps --only-shell chromium \
    && chmod -R a+rX /ms-playwright \
    && rm -rf /root/.npm /var/lib/apt/lists/*
