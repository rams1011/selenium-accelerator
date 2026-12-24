<#
.SYNOPSIS
  Runs the accelerator's own tests: all of them in three processes at once, or a quick selection.

.DESCRIPTION
  Builds once (with SpotBugs), then runs testng-part-1.xml to testng-part-3.xml, each from its own copy of the project
  in target\checks, so you can go on editing. Together they are testng-framework.xml. The exit code is 0 when every
  test passed. Other arguments go to Maven.

.EXAMPLE
  .\run-checks.ps1 -Quick
  Every unit test and a few browser tests, without SpotBugs: for while you work.
.EXAMPLE
  .\run-checks.ps1 -o
  Everything, with Maven offline: before a merge.
#>
param([switch]$Quick)
$MavenArgs = $args   # no [Parameter]: with it PowerShell would take -o for one of its own
$ErrorActionPreference = 'Continue'
$root = $PSScriptRoot
$checks = Join-Path $root 'target\checks'
$clock = [Diagnostics.Stopwatch]::StartNew()
function Get-Minutes($watch) { '{0:n1} min' -f $watch.Elapsed.TotalMinutes }

# Chrome closes faster when its profile isn't in a crowded temp folder; this one is deleted at the end
function Use-Temp([string]$name) {
    $dir = Join-Path $checks "tmp$name"
    New-Item -ItemType Directory -Force $dir | Out-Null
    $env:TEMP = $dir
    $env:TMP = $dir
}

$temp = $env:TEMP, $env:TMP
$parts = @()
Push-Location $root
try {
    if (Test-Path $checks) { Remove-Item -Recurse -Force $checks -ErrorAction SilentlyContinue }
    if ($Quick) {
        Use-Temp 'q'
        mvn -B -pl accelerator-tests -am verify -Pframework '-Dheadless=true' '-Dspotbugs.skip=true' '-Dsuite=testng-quick.xml' @MavenArgs
        $code = $LASTEXITCODE
        Write-Host "Quick checks: $(if ($code) { 'FAILED' } else { 'passed' }) in $(Get-Minutes $clock)"
        exit $code
    }

    New-Item -ItemType Directory -Force $checks | Out-Null
    Write-Host 'Building, with SpotBugs ...'
    mvn -B verify '-Pframework,quality' -DskipTests @MavenArgs *> "$checks\build.log"
    if ($LASTEXITCODE) {
        Get-Content "$checks\build.log" | Select-String 'ERROR' | Select-Object -First 20 | ForEach-Object Line
        Write-Host "The build FAILED: see $checks\build.log"
        exit 1
    }
    Write-Host "Built in $(Get-Minutes $clock). Running three parts ..."

    foreach ($n in 1..3) {
        $copy = Join-Path $checks "$n"
        robocopy $root $copy /E /XD "$root\target" "$root\.git" "$root\.idea" allure-results surefire-reports crawl-shots downloads /NFL /NDL /NJH /NJS /NP /R:1 /W:1 | Out-Null
        Use-Temp $n
        $mvn = "mvn -B -pl accelerator-tests -am verify -Pframework -Dheadless=true -Dspotbugs.skip=true -Dthreads=1 -Dsuite=testng-part-$n.xml $MavenArgs"
        $p = Start-Process cmd.exe -ArgumentList "/d /c `"$mvn > `"$checks\part-$n.log`" 2>&1`"" -WorkingDirectory $copy -WindowStyle Hidden -PassThru
        $null = $p.Handle   # keeps the exit code readable
        $parts += [pscustomobject]@{ Number = $n; Process = $p; Log = "$checks\part-$n.log"; Done = $false }
    }

    $failed = $false
    while ($parts | Where-Object { -not $_.Done }) {
        Start-Sleep -Seconds 2
        foreach ($p in $parts | Where-Object { -not $_.Done -and $_.Process.HasExited }) {
            $p.Done = $true
            # the last total is this module's; a part that ends without one didn't get as far as the tests
            $total = Select-String -Path $p.Log -Pattern 'Tests run: \d+.*TestSuite' | Select-Object -Last 1
            $text = if ($total) { $total.Matches[0].Value -replace ', Time.*$', '' } else { 'no tests were run' }
            $bad = $p.Process.ExitCode -ne 0 -or -not $total
            if ($bad) { $failed = $true }
            Write-Host "Part $($p.Number) $(if ($bad) { 'FAILED' } else { 'passed' }) after $(Get-Minutes $clock): $text"
            if ($bad) {
                Select-String -Path $p.Log -Pattern '^\[ERROR\]   \S' | Select-Object -First 20 | ForEach-Object { Write-Host "  $($_.Line)" }
                Write-Host "  Log: $($p.Log)"
            }
        }
    }
    Write-Host "All checks: $(if ($failed) { 'FAILED' } else { 'passed' }) in $(Get-Minutes $clock)"
    exit [int]$failed
}
finally {
    # Ctrl+C: the parts still running, with their browsers
    foreach ($p in $parts | Where-Object { -not $_.Process.HasExited }) { taskkill /T /F /PID $p.Process.Id 2>&1 | Out-Null }
    $env:TEMP, $env:TMP = $temp
    Get-ChildItem $checks -Directory -Filter 'tmp*' -ErrorAction SilentlyContinue | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
    Pop-Location
}
