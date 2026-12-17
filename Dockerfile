FROM eclipse-temurin:17-jdk

WORKDIR /app
COPY src ./src
RUN find src -name '*.java' > sources.txt \
    && javac -encoding UTF-8 -d out @sources.txt

ENV PORT=10000
EXPOSE 10000
CMD ["java", "-cp", "out", "com.kozel.server.Main"]
