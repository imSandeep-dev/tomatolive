FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY settings.xml .
COPY pom.xml .
COPY src ./src
RUN for i in 1 2 3; do mvn -s settings.xml -q -B -DskipTests package && exit 0; echo "retry $i"; sleep 20; done; exit 1

FROM eclipse-temurin:21-jre
COPY --from=build /app/target/*.jar /app.jar
ENTRYPOINT ["java","-XX:MaxRAMPercentage=65","-XX:+UseSerialGC","-Xss512k","-jar","/app.jar"]