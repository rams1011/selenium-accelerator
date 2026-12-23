# Test-runner image: JDK 17 + Maven with the accelerator built and dependencies cached in image layers.
# Built by docker-compose.grid.yml (profile "tests"); browsers come from the Grid nodes, not this image.
FROM maven:3.10.2-eclipse-temurin-27

WORKDIR /work

# The module POMs first, so the dependency layer stays cached until a pom.xml changes.
COPY pom.xml .
COPY accelerator-model/pom.xml accelerator-model/
COPY accelerator-core/pom.xml accelerator-core/
COPY accelerator-bdd/pom.xml accelerator-bdd/
COPY accelerator-discovery/pom.xml accelerator-discovery/
COPY accelerator-cli/pom.xml accelerator-cli/
COPY accelerator-tests/pom.xml accelerator-tests/
COPY spotbugs-exclude.xml dependency-check-suppressions.xml ./

COPY accelerator-model/src accelerator-model/src
COPY accelerator-core/src accelerator-core/src
COPY accelerator-bdd/src accelerator-bdd/src
COPY accelerator-discovery/src accelerator-discovery/src
COPY accelerator-cli/src accelerator-cli/src
COPY accelerator-tests accelerator-tests
# Builds the modules, and makes surefire download its TestNG provider now (it is resolved lazily on first test run).
RUN mvn -B -q install -DskipTests \
 && mvn -B -q test -pl accelerator-tests -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false \
 && mvn -B -q test -pl accelerator-tests -Pbdd -Dtest=NoSuchTest -Dsurefire.failIfNoSpecifiedTests=false

CMD ["mvn", "-B", "test", "-pl", "accelerator-tests"]
