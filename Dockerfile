FROM eclipse-temurin:17-jdk

WORKDIR /app
COPY src ./src
COPY lib ./lib
RUN find src -name '*.java' > sources.txt \
    && javac -encoding UTF-8 -cp lib/json-20240303.jar -d out @sources.txt

ENV PORT=10000
EXPOSE 10000
CMD ["java", "-Xmx256m", "-cp", "out:lib/json-20240303.jar", "com.kozel.server.Main"]
