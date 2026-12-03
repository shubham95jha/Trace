<#
  Creates Trace's release signing key. Run once, from the repo folder:

      & .\scripts\create-release-key.ps1

  What it does:
    1. Asks YOU for a password (typed hidden; never shown, logged or put on a command line).
    2. Runs Java's keytool to create %USERPROFILE%\.android\trace-release.jks
       (RSA 4096-bit, valid ~27 years, owner name just "CN=Trace").
    3. Appends the key's location and password to %USERPROFILE%\.gradle\gradle.properties
       (outside the repo) so release builds can sign without asking every time.

  Afterwards, back up BOTH the .jks file and the password (e.g. in a password manager).
  Lose either one and the installed app can never be updated again without
  uninstalling it, which deletes its notes.
#>

$ErrorActionPreference = 'Stop'

$keyFile     = Join-Path $env:USERPROFILE '.android\trace-release.jks'
$gradleDir   = Join-Path $env:USERPROFILE '.gradle'
$gradleProps = Join-Path $gradleDir 'gradle.properties'

# Never overwrite: a second key would lock you out of the app signed with the first.
if (Test-Path $keyFile) {
    Write-Host "A key already exists at $keyFile. Not touching it." -ForegroundColor Yellow
    exit 1
}
if ((Test-Path $gradleProps) -and (Select-String -Path $gradleProps -Pattern '^trace\.release\.' -Quiet)) {
    Write-Host "$gradleProps already has trace.release.* entries. Not touching it." -ForegroundColor Yellow
    exit 1
}

# keytool comes with the JDK; on this PC it isn't on PATH.
$keytool = (Get-Command keytool.exe -ErrorAction SilentlyContinue).Source
if (-not $keytool -and $env:JAVA_HOME) { $keytool = Join-Path $env:JAVA_HOME 'bin\keytool.exe' }
if (-not $keytool -or -not (Test-Path $keytool)) { $keytool = 'C:\Program Files\Java\jdk-17\bin\keytool.exe' }
if (-not (Test-Path $keytool)) {
    Write-Host 'keytool.exe not found. Is a JDK installed?' -ForegroundColor Red
    exit 1
}

function Read-Password([string]$prompt) {
    $secure = Read-Host -Prompt $prompt -AsSecureString
    $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secure)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($bstr) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
}

$pw = Read-Password 'Choose a password for the Trace signing key (at least 6 characters)'
if ($pw.Length -lt 6) {
    Write-Host 'Too short: keytool needs at least 6 characters. Nothing was created.' -ForegroundColor Red
    exit 1
}
# -cne = case-sensitive compare (plain -ne in PowerShell ignores case).
if ($pw -cne (Read-Password 'Type it again')) {
    Write-Host 'The two passwords differ. Nothing was created.' -ForegroundColor Red
    exit 1
}

# Give the password to keytool through an environment variable of this process only.
$env:TRACE_KEY_PASSWORD = $pw
try {
    & $keytool -genkeypair -keystore $keyFile -storetype PKCS12 -alias trace `
        -keyalg RSA -keysize 4096 -validity 10000 -dname 'CN=Trace' `
        -storepass:env TRACE_KEY_PASSWORD -keypass:env TRACE_KEY_PASSWORD
    if ($LASTEXITCODE -ne 0) { throw "keytool failed (exit code $LASTEXITCODE)." }
}
finally {
    Remove-Item Env:TRACE_KEY_PASSWORD -ErrorAction SilentlyContinue
}

# .properties files treat backslash as an escape and are read as Latin-1, and a
# leading space would be dropped. Escape those so any password survives exactly.
$chars = $pw.ToCharArray()
$escaped = -join (0..($chars.Length - 1) | ForEach-Object {
    $c = $chars[$_]
    if ($c -eq [char]'\') { '\\' }
    elseif ($_ -eq 0 -and $c -eq [char]' ') { '\ ' }
    elseif ([int]$c -gt 126 -or [int]$c -lt 32) { '\u{0:x4}' -f [int]$c }
    else { [string]$c }
})

if (-not (Test-Path $gradleDir)) { New-Item -ItemType Directory -Path $gradleDir | Out-Null }
$lines = @(
    '',
    '# Trace release signing key (written by scripts/create-release-key.ps1)',
    ('trace.release.storeFile=' + ($keyFile -replace '\\', '/')),
    ('trace.release.storePassword=' + $escaped)
)
Add-Content -Path $gradleProps -Value $lines -Encoding ASCII

Write-Host ''
Write-Host "Created $keyFile" -ForegroundColor Green
Write-Host "Saved its location and password in $gradleProps"
Write-Host 'Now back up BOTH the .jks file and the password somewhere safe (e.g. a password manager).' -ForegroundColor Yellow
