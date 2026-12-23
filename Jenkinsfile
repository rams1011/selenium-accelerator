// UI tests on a Selenium Grid in Docker.
//
// Agent needs: Docker with Compose v2, JDK 21 and Maven 3.9 (configured below under "tools").
// Plugins used: Pipeline, JUnit, Allure Jenkins Plugin, Timestamper.
// Secrets: create a "Secret text" credential with id "ui-app-password" and uncomment the line
// in "environment" to pass it to the tests as UI_APP_PASSWORD.

def browserList() {
    return params.BROWSER == 'all' ? ['chrome', 'firefox', 'edge'] : [params.BROWSER]
}

def suiteList() {
    return params.SUITE == 'both' ? ['testng', 'bdd'] : [params.SUITE]
}

pipeline {
    agent any

    tools {
        // Names as configured in Manage Jenkins -> Tools
        jdk 'jdk21'
        maven 'maven3'
    }

    options {
        timeout(time: 90, unit: 'MINUTES')
        timestamps()
        buildDiscarder(logRotator(numToKeepStr: '30'))
        disableConcurrentBuilds()
    }

    triggers {
        cron('H 2 * * 1-5')     // nightly on weekdays
    }

    parameters {
        choice(name: 'SUITE', choices: ['both', 'testng', 'bdd'], description: 'Which suite to run')
        choice(name: 'BROWSER', choices: ['chrome', 'firefox', 'edge', 'all'], description: 'Browser(s); "all" runs them one after another')
        string(name: 'TEST_ENV', defaultValue: '', description: 'Config environment (config/<name>.properties), empty = default')
        string(name: 'TAGS', defaultValue: '', description: 'Cucumber tag expression, e.g. @smoke and not @wip')
        string(name: 'THREADS', defaultValue: '4', description: 'Parallel browsers')
    }

    environment {
        UI_GRID_URL  = 'http://localhost:4444'
        UI_HEADLESS  = 'false'
        UI_ENV       = "${params.TEST_ENV}"
        COMPOSE_FILE = 'docker/docker-compose.grid.yml'
        // UI_APP_PASSWORD = credentials('ui-app-password')
    }

    stages {
        stage('Prepare') {
            steps {
                sh 'mvn -B -q clean test-compile -Pbdd'
            }
        }

        stage('Start Selenium Grid') {
            steps {
                sh "docker compose up -d --wait selenium-hub ${browserList().join(' ')}"
            }
        }

        stage('Tests') {
            steps {
                script {
                    for (String browser : browserList()) {
                        for (String suite : suiteList()) {
                            stage("${suite} / ${browser}") {
                                withEnv(["UI_BROWSER=${browser}", "SUITE=${suite}", "TAGS=${params.TAGS}", "THREADS=${params.THREADS}"]) {
                                    // Test failures do not stop the build here; the junit step marks it UNSTABLE.
                                    sh '''
                                        set -e
                                        args="-B test -pl accelerator-tests -am -Dthreads=${THREADS} -Dmaven.test.failure.ignore=true"
                                        if [ "$SUITE" = "bdd" ]; then
                                          if [ -n "$TAGS" ]; then
                                            mvn $args -Pbdd "-Dcucumber.filter.tags=$TAGS"
                                          else
                                            mvn $args -Pbdd
                                          fi
                                        else
                                          mvn $args
                                        fi
                                        mkdir -p "accelerator-tests/target/reports/${SUITE}-${UI_BROWSER}"
                                        cp -r accelerator-tests/target/surefire-reports/. "accelerator-tests/target/reports/${SUITE}-${UI_BROWSER}/" || true
                                        if [ -f accelerator-tests/target/cucumber-report.html ]; then
                                          cp accelerator-tests/target/cucumber-report.html "accelerator-tests/target/reports/${SUITE}-${UI_BROWSER}/"
                                        fi
                                    '''
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    post {
        always {
            sh 'docker compose logs --no-color > accelerator-tests/target/grid.log 2>&1 || true'
            junit allowEmptyResults: true, testResults: 'accelerator-tests/target/reports/**/TEST-*.xml'
            allure includeProperties: false, results: [[path: 'accelerator-tests/target/allure-results']]
            archiveArtifacts allowEmptyArchive: true,
                    artifacts: 'accelerator-tests/target/reports/**/cucumber-report.html, accelerator-tests/target/logs/**, accelerator-tests/target/grid.log'
            sh 'docker compose down || true'
        }
    }
}
