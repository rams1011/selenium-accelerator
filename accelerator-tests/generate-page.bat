@echo off
rem Scans a web page and writes an object-repository YAML file for the Cucumber steps.
rem The cmd.exe twin of generate-page.ps1: same arguments, same behaviour.
rem
rem   generate-page.bat --url /login --name Login
rem   generate-page.bat --url /checkout --name Checkout --interactive
rem   generate-page.bat --watch --url /
rem   generate-page.bat --help
rem
rem Put arguments with & | ^ < > in double quotes, as always in cmd: --url "/search?q=a&page=2"
rem During --watch finish with q + Enter; Ctrl+C also writes the report, then cmd asks "Terminate batch job".
setlocal
pushd "%~dp0"

rem --code, --validate and --heal only read page files: they need no compiled tests, so a test that uses
rem methods --code is about to write does not stop it. A loop over shift, not for: a * or ? in an argument stays.
set "GOAL=test-compile"
call :goal %*

rem Compile once and cache the dependency classpath; both are skipped quickly when nothing changed.
rem test-compile + test scope: the project's config/default.properties (base.url ...) lives in test resources.
rem Forward slashes: the classpath goes into a Java argfile, where a backslash is an escape character.
call mvn -q -B %GOAL% dependency:build-classpath "-Dmdep.outputFile=target/classpath.txt" "-Dmdep.includeScope=test" "-Dmdep.fileSeparator=/"
if errorlevel 1 (
  echo Maven build failed 1>&2
  popd
  exit /b 1
)
if not exist "target\classpath.txt" (
  echo target\classpath.txt was not written: run "mvn test-compile" to see why 1>&2
  popd
  exit /b 1
)

rem The classpath is longer than a cmd line may be (8191 characters), so java reads it from an argfile.
rem Quoted, for a Maven repository under a folder with a space in its name.
> "target\generator.args" (
  echo -cp
  <nul set /p =""target/test-classes;target/classes;"
  type "target\classpath.txt"
  <nul set /p ="""
)

rem jdk.net.unixdomain.tmpdir: avoids a JDK-on-Windows socket error when TEMP has an unusual path.
java "-Djdk.net.unixdomain.tmpdir=%~dp0target" @target\generator.args com.accelerator.cli.Main %*
set "RC=%ERRORLEVEL%"
popd
exit /b %RC%

:goal
if "%~1"=="" exit /b 0
if /i "%~1"=="--code" set "GOAL=process-test-resources"
if /i "%~1"=="--validate" set "GOAL=process-test-resources"
if /i "%~1"=="--heal" set "GOAL=process-test-resources"
if /i "%~1"=="codegen" set "GOAL=process-test-resources"
if /i "%~1"=="validate" set "GOAL=process-test-resources"
if /i "%~1"=="heal" set "GOAL=process-test-resources"
if /i "%~1"=="migrate" set "GOAL=process-test-resources"
shift
goto goal