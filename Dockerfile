FROM eclipse-temurin:21-jdk AS build
WORKDIR /build
COPY src ./src
RUN javac -encoding UTF-8 -d out src/Pulse.java
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/out ./out
COPY web ./web
RUN mkdir /app/data && chown 10001:10001 /app/data
USER 10001:10001
ENV BIND=0.0.0.0 PORT=8091 DEMO=false
EXPOSE 8091
ENTRYPOINT ["java","-Xmx256m","-cp","out","Pulse"]
