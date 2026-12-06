# Releasing the accelerator

Test projects depend on a released version (`1.2.0`), never on a `-SNAPSHOT`, so a change to the accelerator
reaches them only when they choose to upgrade.

## Versions

- **Patch** (`1.2.1`): bug fixes only. Safe for every project.
- **Minor** (`1.3.0`): new features. Existing tests keep working.
- **Major** (`2.0.0`): a test project may have to change (renamed step, removed method, different default).
  List every required change under "Upgrade notes" in `CHANGELOG.md`.

`pom.xml` on `main` always carries the next version with `-SNAPSHOT` (for example `1.3.0-SNAPSHOT`).

## One-time setup

1. Choose the Maven repository: Nexus, Artifactory, Azure Artifacts or GitHub Packages.
2. In the GitHub repository settings, set the variable `RELEASE_REPO_URL`, and the secrets `REPO_USERNAME` and
   `REPO_PASSWORD` (for GitHub Packages, the workflow's own token is used when they are not set).
3. Test projects add the repository to their `pom.xml` or `settings.xml`, and credentials to `settings.xml`:
   ```xml
   <repositories>
     <repository>
       <id>accelerator-releases</id>
       <url>https://repo.example.com/repository/maven-releases/</url>
     </repository>
   </repositories>
   ```

## Making a release

1. Make sure `main` is green (the "Framework checks" workflow).
2. In `CHANGELOG.md`, rename `[Unreleased]` to `[1.3.0] - 2027-01-15` and start a new empty `[Unreleased]`.
3. Commit, then tag and push:
   ```
   git tag v1.3.0
   git push origin v1.3.0
   ```
4. The "Release" workflow sets the version from the tag, runs the framework checks and quality gates, publishes the
   jar, sources and Javadoc, and creates a GitHub release with the changelog section as notes.
5. Move `main` to the next snapshot: `mvn versions:set -DnewVersion=1.4.0-SNAPSHOT -DgenerateBackupPoms=false`.

Without GitHub Actions, the same release from a machine with the credentials in `settings.xml`:
```
mvn versions:set -DnewVersion=1.3.0 -DgenerateBackupPoms=false
mvn deploy -Pframework,quality,release -Dheadless=true -Drelease.repo.url=https://repo.example.com/repository/maven-releases/
```

## Before every release

- `mvn verify -Pframework,quality -Dheadless=true` passes from the root: unit tests in every module, browser tests on the local site, SpotBugs. The release publishes accelerator-model, -core, -bdd, -discovery and -cli (with its `-all` jar); accelerator-tests is not published.
- `mvn verify -Psecurity` reports no unsuppressed vulnerability with CVSS 7 or more (also run weekly in CI).
- Selenium in `pom.xml` and the Grid image tag in `docker/docker-compose.grid.yml` are the same version.
- The user guide (`docs/user-guide.html`) describes anything new.

## Keeping dependencies current

Dependabot opens weekly pull requests for patch and minor updates of Maven dependencies, GitHub Actions and Docker
images. Selenium, browser drivers and Grid images should be updated at least monthly: browsers update every four
weeks, and an old Selenium version stops supporting the current browser's DevTools version. Major upgrades (Cucumber
8, Allure 3, Apache POI 6) are done deliberately in a planned major or minor release.
