<#
.SYNOPSIS
  Scans a web page and writes an object-repository YAML file for the Cucumber steps.

.EXAMPLE
  .\generate-page.ps1 --url /login --name Login
.EXAMPLE
  .\generate-page.ps1 --url /checkout --name Checkout --interactive
.EXAMPLE
  .\generate-page.ps1 --url https://myapp.test/orders --name Orders --scope "#main" -Denv=qa
.EXAMPLE
  .\generate-page.ps1 --help
#>
# Not 'Stop': in Windows PowerShell 5.1 that turns the generator's own error messages (stderr) into a script crash.
$ErrorActionPreference = 'Continue'
Push-Location $PSScriptRoot
try {
    # Compile once and cache the dependency classpath; both are skipped quickly when nothing changed.
    # test-compile + test scope: the project's config/default.properties (base.url ...) lives in test resources.
    # --code, --validate and --heal only read page files: they need no compiled tests, so a test that uses
    # methods --code is about to write does not stop it.
    $goal = if ($args | Where-Object { $_ -in '--code', '--validate', '--heal', 'codegen', 'validate', 'heal', 'migrate', 'help', 'version' }) { 'process-test-resources' } else { 'test-compile' }
    mvn -q -B $goal dependency:build-classpath "-Dmdep.outputFile=target/classpath.txt" "-Dmdep.includeScope=test"
    if ($LASTEXITCODE -ne 0) { throw "Maven build failed" }

    # Works unchanged in the accelerator and in any project that depends on it.
    $classpath = "target/test-classes;target/classes;" + (Get-Content target/classpath.txt -Raw).Trim()
    # jdk.net.unixdomain.tmpdir: avoids a JDK-on-Windows socket error when TEMP has an unusual path.
    & java "-Djdk.net.unixdomain.tmpdir=$PSScriptRoot\target" -cp $classpath com.accelerator.cli.Main @args
    exit $LASTEXITCODE
}
finally {
    Pop-Location
}
