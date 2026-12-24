FROM node:22-alpine AS auth
WORKDIR /bundle
RUN npm install --no-audit --no-fund @neon/neon-js esbuild@0.25.12
COPY ui/auth.js .
RUN ./node_modules/.bin/esbuild auth.js --bundle --minify --platform=browser --outfile=account-auth.js
FROM debian:bookworm-slim AS driver
RUN apt-get update && apt-get install -y --no-install-recommends libpostgresql-jdbc-java libgoogle-gson-java
FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
COPY src ./src
COPY ui/AuthPortal.java src/
COPY --from=driver /usr/share/java/gson.jar ./gson.jar
RUN javac -cp gson.jar -encoding UTF-8 -d out src/Pulse.java src/Portal.java src/PortalStore.java src/AuthPortal.java
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/out ./out
COPY web ./web
COPY --from=build /build/gson.jar ./gson.jar
COPY --from=auth /bundle/account-auth.js ./web/
COPY --from=driver /usr/share/java/postgresql.jar ./pg.jar
RUN mkdir /app/data && chown 10001:10001 /app/data
USER 10001:10001
ENV BIND=0.0.0.0 PORT=8091 DEMO=false
EXPOSE 8091
ENTRYPOINT ["java","-Xmx256m","-cp","out:pg.jar:gson.jar","AuthPortal"]
