# Test-runner image: JDK 21 + Maven with dependencies cached in an image layer.
# Built by docker-compose.grid.yml (profile "tests"); browsers come from the Grid nodes, not this image.
FROM maven:3.10.0-eclipse-temurin-27

WORKDIR /work

# Dependencies first, so this layer stays cached until pom.xml changes (both profiles = both Allure adapters).
COPY pom.xml .
RUN mvn -B -q dependency:go-offline -Ptestng && mvn -B -q dependency:go-offline -Pbdd

COPY testng.xml testng-bdd.xml ./
COPY src ./src
# Compiles, and makes surefire download its TestNG provider now (it is resolved lazily on first test run).
RUN mvn -B -q test -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false \
 && mvn -B -q test -Pbdd -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false

CMD ["mvn", "-B", "test"]
